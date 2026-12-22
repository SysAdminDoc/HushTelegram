/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.morphe.patches.telegram.misc.messagemenu

import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patches.telegram.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.telegram.misc.extension.requireStatusMethod
import app.morphe.patches.telegram.misc.extension.writeStub
import app.morphe.patches.telegram.misc.localcontrols.controlHook
import app.morphe.patches.telegram.misc.localcontrols.controlMembers
import app.morphe.patches.telegram.misc.localcontrols.controlShape
import app.morphe.patches.telegram.misc.localcontrols.controlSingle
import app.morphe.patches.telegram.misc.localcontrols.requireReachable
import app.morphe.util.names.origString
import app.morphe.util.names.tgClassDefByOrNull
import app.morphe.util.superclassChain
import com.android.tools.smali.dexlib2.AccessFlags

internal const val ASSISTANT = "$EXTENSION_PACKAGE/misc/Assistant;"
private const val AS_OBJECT = "Ljava/lang/Object;"
private const val AS_TEXT = "Ljava/lang/CharSequence;"
private const val AS_BOX = "Lorg/telegram/ui/Components/ChatActivityEnterView;"
private const val AS_DRAWABLES = "Lorg/telegram/messenger/R\$drawable;"
internal const val AS_GET_TEXT = "$AS_BOX->getFieldText()$AS_TEXT"
internal const val AS_SET_TEXT = "$AS_BOX->setFieldText($AS_TEXT)V"
internal const val AS_ICON = "$AS_DRAWABLES->msg2_ask_question:I"

/** Ask assistant (#133): the stubs that read and fill the chat's message box, or why this build has none. */
internal class AssistantPlan(val missing: String?, private val box: String = "", private val chat: String = "") {
    fun apply(context: BytecodePatchContext) = context.writeAssistantStubs(chat, box)
}

/**
 * The item rides the message menu's fill and choose hooks and the selection bar's, and everything it
 * reads of a message comes through the menu's own stubs. What it needs of its own is the message box
 * of [chat], the menu's chat screen, so an answer can go in there as a draft.
 */
internal fun BytecodePatchContext.resolveAssistant(chat: String): AssistantPlan = try {
    requireStatusMethod("assistant")
    controlHook(ASSISTANT, "boxText", listOf(AS_OBJECT), AS_TEXT)
    controlHook(ASSISTANT, "fillBox", listOf(AS_OBJECT, AS_TEXT), "Z")
    controlHook(ASSISTANT, "icon", listOf(), "I")
    controlMembers(AS_BOX, "getFieldText()$AS_TEXT", "setFieldText($AS_TEXT)V")
    controlMembers(AS_DRAWABLES, "static msg2_ask_question:I")
    val box = messageBoxField(chat)
    // Checked before anything changes, so a refusal leaves the app as it was.
    writeAssistantStubs(chat, box, install = false)
    AssistantPlan(null, box, chat)
} catch (refused: PatchException) {
    AssistantPlan(refused.message ?: "the chat's message box can't be read")
} catch (failed: RuntimeException) {
    AssistantPlan("the chat's message box can't be read (${failed.javaClass.simpleName}: ${failed.message})")
}

/** The [chat] screen's own message box. */
internal fun BytecodePatchContext.messageBoxField(chat: String): String {
    val screen = tgClassDefByOrNull(chat)
    controlShape(screen != null, "the chat screen is missing")
    // The screen builds its box as a subclass of its own, so the field is known by what its type extends.
    val box = screen!!.fields.filter { !AccessFlags.STATIC.isSet(it.accessFlags) && AS_BOX in superclassChain(it.type) }
        .controlSingle("the chat's message box").origString()
    requireReachable(box, static = false)
    return box
}

private fun BytecodePatchContext.writeAssistantStubs(chat: String, box: String, install: Boolean = true) {
    writeStub(ASSISTANT, "boxText", 2, """
        check-cast p0, $chat
        iget-object v0, p0, $box
        if-eqz v0, :hush_none
        invoke-virtual {v0}, $AS_GET_TEXT
        move-result-object v0
        return-object v0
        :hush_none
        const/4 v0, 0x0
        return-object v0
    """, install)
    writeStub(ASSISTANT, "fillBox", 3, """
        check-cast p0, $chat
        iget-object v0, p0, $box
        if-eqz v0, :hush_none
        invoke-virtual {v0, p1}, $AS_SET_TEXT
        const/4 v0, 0x1
        return v0
        :hush_none
        const/4 v0, 0x0
        return v0
    """, install)
    writeStub(ASSISTANT, "icon", 1, """
        sget v0, $AS_ICON
        return v0
    """, install)
}
