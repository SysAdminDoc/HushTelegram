/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.morphe.patches.telegram.misc.paste

import app.morphe.ExtensionDex
import app.morphe.FixtureDex
import app.morphe.Fixtures
import app.morphe.KeptClasses
import app.morphe.PatchContexts
import app.morphe.PlusPending
import app.morphe.hostsOf
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.telegram.misc.extension.SETTINGS_STATUS
import app.morphe.patches.telegram.misc.localcontrols.controlBody
import app.morphe.patches.telegram.misc.localcontrols.controlRef
import app.morphe.util.namedRegisters
import app.morphe.util.names.origName
import app.morphe.util.names.tgMutableClassDefBy
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private val ACCOUNTS = KeptClasses<String, ClassDef>()
private const val CONFIG = "Lorg/telegram/messenger/UserConfig;"
private const val CONTROLLER = "Lorg/telegram/messenger/MessagesController;"
private const val HTML_TEXT = "Landroid/content/ClipData\$Item;->getHtmlText()Ljava/lang/String;"

/** The message box's one read of the clipboard's HTML, and that nothing past it changes. */
@PlusPending
class FormattedPasteFixtureTest {
    private fun kind(opcode: Opcode) = if (opcode == Opcode.GOTO_16 || opcode == Opcode.GOTO_32) Opcode.GOTO else opcode
    private fun Instruction.shape() = listOf(kind(opcode), namedRegisters(), controlRef())
    private fun Method.code() = controlBody().filter { it.opcode != Opcode.NOP }.map { it.shape() }

    private fun context(build: File, without: Set<String> = emptySet()): BytecodePatchContext {
        val accounts = ACCOUNTS.hostsOf(build.path) { FixtureDex.classes(build, setOf(CONFIG, CONTROLLER)).values.toList() }
        val classes = ExtensionDex.classes() + messageBoxHosts(build) + pasteHosts(build) + accounts
        return PatchContexts.of(classes.distinctBy { it.type }.filter { it.type !in without })
    }

    private fun BytecodePatchContext.stub() = tgMutableClassDefBy(FORMATTED_PASTE).methods.single { it.origName == "richAllowed" }
    private fun BytecodePatchContext.offered() = tgMutableClassDefBy(SETTINGS_STATUS).methods.single { it.origName == "formattedPaste" }
        .controlBody().first().let { (it as NarrowLiteralInstruction).narrowLiteral == 1 }

    @Test fun `the message box's clipboard HTML goes through the extension and nothing else changes`() {
        for (build in Fixtures.apks()) {
            val name = build.name
            val context = context(build)
            val site = context.resolveFormattedPaste()
            val before = ImmutableMethod.of(site.method)
            assertEquals("$name: the stub answers yes until it's written", listOf(Opcode.CONST_4, Opcode.RETURN),
                context.stub().controlBody().map { it.opcode })
            formattedPastePatch.execute(context)

            val after = site.method.code()
            val read = after.indexOfFirst { it[2] == HTML_TEXT }
            val held = after[read + 1][1]
            assertEquals("$name: the HTML goes to the extension", listOf(Opcode.INVOKE_STATIC_RANGE, held, FORMATTED_PASTE_HTML), after[read + 2])
            assertEquals("$name: and comes back where it was", listOf(Opcode.MOVE_RESULT_OBJECT, held, null), after[read + 3])
            assertEquals("$name: the rest is Telegram's own", before.code(), after.take(read + 2) + after.drop(read + 4))
            assertEquals("$name: what the account is asked", listOf("$CONFIG->selectedAccount:I", "$CONTROLLER->getInstance(I)$CONTROLLER",
                "$CONTROLLER->richEditorAllowed()Z", "$CONFIG->getInstance(I)$CONFIG", "$CONFIG->isPremium()Z"),
                context.stub().controlBody().mapNotNull { it.controlRef() })
            assertTrue("$name: the switch is offered", context.offered())
        }
    }

    @Test fun `it fits beside Use normal paste in either order`() {
        for (build in Fixtures.apks()) {
            val first = context(build)
            first.resolveFormattedPaste().let { it.insert(it.method) }
            first.resolveNormalPaste().forEach { it.insert(it.method) }

            val second = context(build)
            second.resolveNormalPaste().forEach { it.insert(it.method) }
            val site = second.resolveFormattedPaste()
            site.insert(site.method)
            assertEquals("${build.name}: the same box either way", first.plainPasteEditors().first.code(), site.method.code())
        }
    }

    @Test fun `a box that no longer reads the clipboard's HTML is refused`() {
        for (build in Fixtures.apks()) {
            val box = context(build).resolveFormattedPaste().method.definingClass
            val context = context(build, setOf(box))
            assertThrows("${build.name} without $box", PatchException::class.java) { formattedPastePatch.execute(context) }
            assertTrue("${build.name}: the switch isn't offered", !context.offered())
        }
    }
}
