/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.morphe.patches.telegram.misc.folders

import app.morphe.ExtensionDex
import app.morphe.FixtureDex
import app.morphe.Fixtures
import app.morphe.KeptClasses
import app.morphe.PatchContexts
import app.morphe.hostsOf
import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.telegram.misc.extension.localRegisterCount
import app.morphe.patches.telegram.misc.localcontrols.controlBody
import app.morphe.patches.telegram.misc.localcontrols.controlRef
import app.morphe.patches.telegram.misc.localcontrols.controlString
import app.morphe.util.ControlFlow
import app.morphe.util.namedRegisters
import app.morphe.util.names.addInstructionsWithLabels
import app.morphe.util.names.origName
import app.morphe.util.names.origRef
import app.morphe.util.names.origReturnType
import app.morphe.util.names.origString
import app.morphe.util.names.tgMutableClassDefBy
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Lock picked chats' gate at the start of the chat screen, on every pinned build. */
class ChatLockFixtureTest {
    private fun context(build: File, without: String? = null) =
        PatchContexts.of((ExtensionDex.classes() + menuHosts(build)).distinctBy { it.type }.filter { it.type != without })

    /** The chat screen's onFragmentCreate in [context]. */
    private fun create(context: app.morphe.patcher.patch.BytecodePatchContext, build: File) =
        context.tgMutableClassDefBy(CHAT_SCREENS.getValue(flavor(build))).methods.single { it.opensChatForTest() }

    private fun Method.stock() = controlBody().filter { it.opcode != Opcode.NOP }
        .map { listOf(it.opcode, it.namedRegisters(), it.origRef()) }

    @Test fun `the chat screen asks the lock first and a no keeps it from showing`() {
        for (build in Fixtures.declaredBuilds()) {
            val name = build.name
            val context = context(build)
            val plan = context.resolveChatLock()
            assertNull("$name: ${plan.missing}", plan.missing)
            val refs = plan.refs!!
            assertEquals("$name: BaseFragment keeps its name", BASE_FRAGMENT, refs.base)
            assertEquals("$name: getLastFragment()", "$LAUNCH_ACTIVITY->${LAST_FRAGMENT.getValue(flavor(build))}()$BASE_FRAGMENT", refs.last)

            val create = create(context, build)
            val before = create.stock()
            context.writeChatLockStubs(refs)
            plan.apply()

            val after = create.controlBody().filter { it.opcode != Opcode.NOP }
            assertEquals("$name: five instructions", before.size + 5, after.size)
            assertEquals(listOf(Opcode.INVOKE_STATIC_RANGE, Opcode.MOVE_RESULT, Opcode.IF_NEZ, Opcode.CONST_4, Opcode.RETURN),
                after.take(5).map { it.opcode })
            assertEquals(CHAT_LOCK_OPENS, after[0].controlRef())
            assertEquals("$name: the screen itself", listOf(create.localRegisterCount()), after[0].namedRegisters())
            assertEquals(listOf(0), after[1].namedRegisters())
            assertEquals(listOf(0), after[2].namedRegisters())
            assertEquals(listOf(0), after[4].namedRegisters())
            assertEquals("$name: a yes runs the stock screen", listOf(3, 5), ControlFlow.of(create).normal[2].sorted())
            assertEquals("$name: the stock screen after", before, after.drop(5).map { listOf(it.opcode, it.namedRegisters(), it.origRef()) })

            val stubs = context.tgMutableClassDefBy(CHAT_LOCK)
            fun refs(method: String) = stubs.methods.single { it.origName == method }.implementation!!.instructions
                .filterIsInstance<ReferenceInstruction>().map { it.reference.origString() }
            assertEquals("$name: arguments", listOf(BASE_FRAGMENT, "$BASE_FRAGMENT->getArguments()Landroid/os/Bundle;"), refs("arguments"))
            assertEquals("$name: account", listOf(BASE_FRAGMENT, "$BASE_FRAGMENT->getCurrentAccount()I"), refs("account"))
            assertEquals("$name: shown over the screen in front", listOf(refs.last, BASE_FRAGMENT, "$BASE_FRAGMENT->presentFragment($BASE_FRAGMENT)Z"), refs("present"))
            assertEquals("$name: close", listOf(BASE_FRAGMENT, "$BASE_FRAGMENT->removeSelfFromStack()V"), refs("close"))
            assertEquals("$name: Telegram's fingerprint switch", listOf(FINGERPRINT_LOCK), refs("fingerprintOn"))
        }
    }

    @Test fun `a chat screen the gate can't take is left as it is`() {
        for (build in Fixtures.declaredBuilds()) {
            val name = build.name
            val looped = context(build)
            val create = create(looped, build)
            create.addInstructionsWithLabels(1, "goto :hush_back", ExternalLabel("hush_back", create.getInstruction(0)))
            val before = create.stock()
            val plan = looped.resolveChatLock()
            assertEquals("$name: jump", "something jumps back to the start of the chat screen", plan.missing)
            plan.apply()
            assertEquals("$name: nothing edited", before, create.stock())

            val noMain = context(build, without = LAUNCH_ACTIVITY)
            val stock = create(noMain, build).stock()
            val missing = noMain.resolveChatLock()
            assertEquals("$name: main screen", "Telegram's main screen is missing", missing.missing)
            missing.apply()
            assertEquals("$name: nothing edited", stock, create(noMain, build).stock())
        }
    }
}

private const val BASE_FRAGMENT = "Lorg/telegram/ui/ActionBar/e;"

/** Each pinned build's chat screen (ChatActivity) and LaunchActivity's getLastFragment(), from the dex. */
private val CHAT_SCREENS = mapOf("web" to "Lvr1;", "play" to "Lvr1;", "plus" to "Ll62;")
private val LAST_FRAGMENT = mapOf("web" to "P", "play" to "O", "plus" to "W")

private fun flavor(build: File) = when {
    build.name.startsWith("plus-") -> "plus"
    build.name.startsWith("telegram-play-") -> "play"
    else -> "web"
}

private fun Method.opensChatForTest() = origName == "onFragmentCreate" && parameterTypes.isEmpty() && origReturnType == "Z" &&
    controlBody().mapNotNull { it.controlString() }.toSet().containsAll(CHAT_SCREEN_KEYS)

private val CHAT_SCREEN_HOSTS = KeptClasses<String, ClassDef>()

/** The chat screen, with its parents up to BaseFragment, and LaunchActivity, which the chat lock's stubs reach. */
internal fun chatScreenHosts(build: File): List<ClassDef> = CHAT_SCREEN_HOSTS.hostsOf(build.path) {
    val screens = FixtureDex.classesWhere(build, { true }) { it.opensChatForTest() }
    val found = screens.toMutableList()
    var parent = screens.singleOrNull()?.superclass
    while (parent != null && parent.startsWith("Lorg/telegram/")) {
        val cls = FixtureDex.classes(build, setOf(parent))[parent] ?: break
        found += cls
        parent = cls.superclass
    }
    found + FixtureDex.classes(build, setOf(LAUNCH_ACTIVITY)).values
}
