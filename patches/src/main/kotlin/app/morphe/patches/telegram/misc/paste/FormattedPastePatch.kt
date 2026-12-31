/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.morphe.patches.telegram.misc.paste

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.bytecodePatch
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patches.shared.compat.AppCompatibilities
import app.morphe.patches.telegram.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.telegram.misc.extension.enableStatus
import app.morphe.patches.telegram.misc.extension.requireStatusMethod
import app.morphe.patches.telegram.misc.extension.telegramExtensionPatch
import app.morphe.patches.telegram.misc.extension.writeStub
import app.morphe.patches.telegram.misc.localcontrols.controlBody
import app.morphe.patches.telegram.misc.localcontrols.controlCallable
import app.morphe.patches.telegram.misc.localcontrols.controlHook
import app.morphe.patches.telegram.misc.localcontrols.controlRef
import app.morphe.patches.telegram.misc.localcontrols.controlShape
import app.morphe.patches.telegram.misc.localcontrols.controlSingle
import app.morphe.patches.telegram.misc.localcontrols.requireReachable
import app.morphe.patches.telegram.misc.settings.settingsPatch
import app.morphe.util.addInstructionsAtControlFlowLabel
import app.morphe.util.namedRegisters
import app.morphe.util.names.tgMutableClassDefBy
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

internal const val FORMATTED_PASTE = "$EXTENSION_PACKAGE/misc/FormattedPaste;"
internal const val FORMATTED_PASTE_HTML = "$FORMATTED_PASTE->html(Ljava/lang/String;)Ljava/lang/String;"
private const val CLIPBOARD_HTML = "Landroid/content/ClipData\$Item;->getHtmlText()Ljava/lang/String;"
private const val CONFIG = "Lorg/telegram/messenger/UserConfig;"
private const val CONTROLLER = "Lorg/telegram/messenger/MessagesController;"

@Suppress("unused")
val formattedPastePatch = bytecodePatch(
    name = "Paste formatted text",
    description = "Pastes lists, headings and tables into the message box as ordinary text with bullets, bold and links, " +
        "instead of opening Telegram's rich text editor. Starts off. Turn it on in HushTelegram settings > Conversations.",
    default = true,
) {
    category("Writing")
    dependsOn(settingsPatch, telegramExtensionPatch)
    compatibleWith(*AppCompatibilities.telegramOnly())
    execute {
        val site = resolveFormattedPaste()
        // Assembled on a copy first, so a refusal leaves the app untouched.
        writeRichAllowed(install = false)
        site.insert(MutableMethod(ImmutableMethod.of(site.method)))
        writeRichAllowed(install = true)
        site.insert(site.method)
        enableStatus("formattedPaste")
    }
}

/** The message box's paste [method], and [at], right after it takes the clipboard's HTML into [register]. */
internal class FormattedPasteSite(val method: MutableMethod, val at: Int, val register: Int) {
    /** Everything after reads the HTML from that register, so what the extension answers is what's pasted. */
    fun insert(target: MutableMethod) = target.addInstructionsAtControlFlowLabel(at, """
        invoke-static/range {v$register .. v$register}, $FORMATTED_PASTE_HTML
        move-result-object v$register
    """)
}

internal fun BytecodePatchContext.resolveFormattedPaste(): FormattedPasteSite {
    requireStatusMethod("formattedPaste")
    controlHook(FORMATTED_PASTE, "html", listOf("Ljava/lang/String;"), "Ljava/lang/String;")
    controlHook(FORMATTED_PASTE, "richAllowed", emptyList(), "Z")
    requireReachable("$CONFIG->selectedAccount:I", true)
    requireReachable("$CONFIG->getInstance(I)$CONFIG", true)
    requireReachable("$CONFIG->isPremium()Z", false)
    requireReachable("$CONTROLLER->getInstance(I)$CONTROLLER", true)
    requireReachable("$CONTROLLER->richEditorAllowed()Z", false)
    val found = plainPasteEditors().first
    val method = tgMutableClassDefBy(found.definingClass).methods.filter { it.toString() == found.toString() }
        .controlSingle("the message box's paste")
    controlShape(method.controlCallable(false), "the message box's paste changed")
    val body = method.controlBody()
    val read = body.indices.filter { body[it].controlRef() == CLIPBOARD_HTML }.controlSingle("the message box's clipboard HTML")
    controlShape(body[read + 1].opcode == Opcode.MOVE_RESULT_OBJECT, "the message box drops the clipboard's HTML")
    return FormattedPasteSite(method, read + 2, body[read + 1].namedRegisters().single())
}

/**
 * The two questions Telegram's editor asks before it locks its send button, for the account in front.
 * They're only read here: an account that can send rich text keeps Telegram's own paste.
 */
private fun BytecodePatchContext.writeRichAllowed(install: Boolean) = writeStub(FORMATTED_PASTE, "richAllowed", 2, """
    sget v0, $CONFIG->selectedAccount:I
    invoke-static {v0}, $CONTROLLER->getInstance(I)$CONTROLLER
    move-result-object v1
    invoke-virtual {v1}, $CONTROLLER->richEditorAllowed()Z
    move-result v1
    if-nez v1, :hush_done
    invoke-static {v0}, $CONFIG->getInstance(I)$CONFIG
    move-result-object v0
    invoke-virtual {v0}, $CONFIG->isPremium()Z
    move-result v1
    :hush_done
    return v1
""", install)
