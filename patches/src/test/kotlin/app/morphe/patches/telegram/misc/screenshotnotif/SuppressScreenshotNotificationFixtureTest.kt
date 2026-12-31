/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.morphe.patches.telegram.misc.screenshotnotif

import app.morphe.ExtensionDex
import app.morphe.FixtureDex
import app.morphe.Fixtures
import app.morphe.PatchContexts
import app.morphe.patches.telegram.misc.extension.PatchLogCapture
import app.morphe.patches.telegram.misc.extension.SETTINGS_STATUS
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.builder.BuilderOffsetInstruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import app.morphe.util.names.origName
import app.morphe.util.names.origRef
import app.morphe.util.names.origString
import app.morphe.util.names.tgMutableClassDefBy

private const val SCREENSHOT_REQUEST = "Lorg/telegram/tgnet/TLRPC\$TL_messages_sendScreenshotNotification;"
private const val SCREENSHOT_SECRET = "Lorg/telegram/tgnet/TLRPC\$TL_decryptedMessageActionScreenshotMessages;"
private const val SUPPRESS_HOOK = "Lapp/hushtelegram/extension/telegram/misc/ScreenshotNotification;->suppress(I)Z"

class SuppressScreenshotNotificationFixtureTest {
    @Test
    fun `the screenshot notification guard hooks every declared build`() {
        for (build in Fixtures.declaredBuilds()) {
            val hosts = FixtureDex.classesWhere(build, { true }) { m ->
                m.implementation?.instructions?.toList()?.any {
                    it.opcode == Opcode.NEW_INSTANCE &&
                        (it as? ReferenceInstruction)?.reference?.origString() in setOf(SCREENSHOT_REQUEST, SCREENSHOT_SECRET)
                } == true
            }.map(ImmutableClassDef::of)
            val context = PatchContexts.of(ExtensionDex.classes() + hosts)
            suppressScreenshotNotificationPatch.execute(context)
            // The second switch's row comes from the same patch, whether or not Telegram's notice is found.
            for (flag in listOf("suppressScreenshotNotification", "secureWindows")) {
                val status = context.tgMutableClassDefBy(SETTINGS_STATUS).methods
                    .single { it.origName == flag }
                    .implementation!!.instructions.toList()
                assertEquals("${build.name}: $flag set", 1, (status[0] as NarrowLiteralInstruction).narrowLiteral)
                assertEquals(Opcode.RETURN, status[1].opcode)
            }
            val hooked = hosts.flatMap { host ->
                context.tgMutableClassDefBy(host.type).methods.flatMap { method ->
                    method.implementation?.instructions?.toList()?.filter { it.origRef() == SUPPRESS_HOOK }.orEmpty()
                }
            }
            assertTrue("${build.name}: at least one suppress hook landed", hooked.isNotEmpty())
        }
    }

    @Test
    fun `both notices are held where Telegram retries them, and the guards' skip is kept`() {
        for (build in Fixtures.declaredBuilds()) {
            val hosts = FixtureDex.classesWhere(build, { true }) { m ->
                m.implementation?.instructions?.toList()?.any {
                    it.opcode == Opcode.NEW_INSTANCE && (it as? ReferenceInstruction)?.reference?.origString() == SCREENSHOT_REQUEST
                } == true
            }.map(ImmutableClassDef::of)
            val context = PatchContexts.of(ExtensionDex.classes() + hosts)
            suppressScreenshotNotificationPatch.execute(context)
            val retry = hosts.flatMap { context.tgMutableClassDefBy(it.type).methods }
                .single { m -> m.implementation?.instructions?.any { it.origRef() == SUPPRESS_HOOK } == true }
            val body = retry.implementation!!.instructions.toList()
            fun newInstance(type: String) = body.indices.single {
                body[it].opcode == Opcode.NEW_INSTANCE && (body[it] as ReferenceInstruction).reference.origString() == type
            }
            fun target(at: Int) = (body[at] as BuilderOffsetInstruction).target.location.index
            val branches = body.indices.filter { body[it] is BuilderOffsetInstruction }
            val hooks = body.indices.filter { body[it].origRef() == SUPPRESS_HOOK }
            assertEquals("${build.name}: one hook per notice", 2, hooks.size)
            for (h in hooks) {
                assertEquals("${build.name}: the hook's answer", listOf(Opcode.CONST_4, Opcode.MOVE_RESULT, Opcode.IF_NEZ),
                    listOf(body[h - 1].opcode, body[h + 1].opcode, body[h + 2].opcode))
                val guard = h - 2
                assertTrue("${build.name}: a guard runs into the hook", body[guard].opcode in setOf(Opcode.IF_EQZ, Opcode.IF_NEZ, Opcode.IF_EQ, Opcode.IF_NE))
                assertEquals("${build.name}: suppressed goes where the guard sends a failed check", target(guard), target(h + 2))
                assertTrue("${build.name}: nothing jumps past the hook", branches.none { target(it) == h + 3 || target(it) == h - 1 })
            }
            val (secret, regular) = hooks
            assertEquals("${build.name}: the cloud notice is held as it's made", newInstance(SCREENSHOT_REQUEST), regular + 3)
            assertEquals("${build.name}: the secret chat guard is the ready chat check", "Lorg/telegram/tgnet/TLRPC\$TL_encryptedChat;",
                (body[secret - 3] as ReferenceInstruction).reference.origString())
            val made = newInstance(SCREENSHOT_SECRET)
            assertTrue("${build.name}: a retried secret notice parts from a new one after the hook",
                (secret + 3 until made).any { body[it].opcode == Opcode.IF_EQZ && target(it) == made })
            val action = (secret downTo 0).first {
                body[it].opcode == Opcode.INSTANCE_OF && (body[it] as ReferenceInstruction).reference.origString().contains("decryptedMessageAction")
            }
            assertEquals("${build.name}: the hook is in the secret screenshot branch only", SCREENSHOT_SECRET,
                (body[action] as ReferenceInstruction).reference.origString())
        }
    }
}
