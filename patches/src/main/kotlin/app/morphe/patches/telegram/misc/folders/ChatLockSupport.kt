/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.morphe.patches.telegram.misc.folders

import app.morphe.patcher.extensions.InstructionExtensions.getInstruction
import app.morphe.patcher.patch.BytecodePatchContext
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.util.proxy.mutableTypes.MutableMethod
import app.morphe.patcher.util.smali.ExternalLabel
import app.morphe.patches.telegram.misc.extension.EXTENSION_PACKAGE
import app.morphe.patches.telegram.misc.extension.localRegisterCount
import app.morphe.patches.telegram.misc.extension.requireStatusMethod
import app.morphe.patches.telegram.misc.extension.writeStub
import app.morphe.patches.telegram.misc.localcontrols.Mention
import app.morphe.patches.telegram.misc.localcontrols.controlBody
import app.morphe.patches.telegram.misc.localcontrols.controlHook
import app.morphe.patches.telegram.misc.localcontrols.controlMembers
import app.morphe.patches.telegram.misc.localcontrols.controlRef
import app.morphe.patches.telegram.misc.localcontrols.controlShape
import app.morphe.patches.telegram.misc.localcontrols.controlSingle
import app.morphe.patches.telegram.misc.localcontrols.controlString
import app.morphe.patches.telegram.misc.localcontrols.forEachClassMentioning
import app.morphe.patches.telegram.misc.localcontrols.requireReachable
import app.morphe.patches.telegram.misc.mymessages.screenBase
import app.morphe.util.ControlFlow
import app.morphe.util.names.addInstructionsWithLabels
import app.morphe.util.names.origName
import app.morphe.util.names.origReturnType
import app.morphe.util.names.origType
import app.morphe.util.names.tgClassDefByOrNull
import app.morphe.util.names.tgMutableClassDefBy
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod

internal const val CHAT_LOCK = "$EXTENSION_PACKAGE/misc/ChatLock;"
internal const val CHAT_LOCK_OPENS = "$CHAT_LOCK->opens(Ljava/lang/Object;)Z"
internal const val LAUNCH_ACTIVITY = "Lorg/telegram/ui/LaunchActivity;"
internal const val FINGERPRINT_LOCK = "$SHARED_CONFIG->useFingerprintLock:Z"
private const val CHAT_BUNDLE = "Landroid/os/Bundle;"

/** What the chat screen's onFragmentCreate reads from its arguments to know the chat it opens. */
internal val CHAT_SCREEN_KEYS = listOf("chat_id", "user_id", "enc_id", "dialog_folder_id")

/**
 * What the chat lock's stubs reach in this build: Telegram's BaseFragment [base], whose members keep
 * their names, and LaunchActivity's static getLastFragment() [last].
 */
internal class ChatLockRefs(val base: String, val last: String) {
    val arguments get() = "$base->getArguments()$CHAT_BUNDLE"
    val account get() = "$base->getCurrentAccount()I"
    val present get() = "$base->presentFragment($base)Z"
    val close get() = "$base->removeSelfFromStack()V"
}

/**
 * Where the chat lock asks: the start of the chat screen's onFragmentCreate [create], which every way
 * into a chat goes through. Or [missing], why this build's chat screen can't take it.
 */
internal class ChatLockPlan(val create: MutableMethod?, val refs: ChatLockRefs?, val missing: String?) {
    fun apply(into: (MutableMethod) -> MutableMethod = { it }) {
        insertChatGate(into(create ?: return))
    }
}

/**
 * The extension answers first. A no makes onFragmentCreate answer false, which tells Telegram not to
 * show the screen at all, before the screen has read or registered anything; a yes goes on to the
 * stock first instruction.
 */
internal fun insertChatGate(target: MutableMethod) {
    val self = target.localRegisterCount()
    target.addInstructionsWithLabels(0, """
        invoke-static/range {v$self .. v$self}, $CHAT_LOCK_OPENS
        move-result v0
        if-nez v0, :hush_open
        const/4 v0, 0x0
        return v0
    """, ExternalLabel("hush_open", target.getInstruction(0)))
}

/** The extension's side of the chat lock: the hook and its stubs, or a throw that leaves the switch out. */
internal fun BytecodePatchContext.requireChatLockRuntime() {
    requireStatusMethod("chatLock")
    controlHook(CHAT_LOCK, "opens", listOf("Ljava/lang/Object;"), "Z")
    controlHook(CHAT_LOCK, "arguments", listOf("Ljava/lang/Object;"), CHAT_BUNDLE)
    controlHook(CHAT_LOCK, "account", listOf("Ljava/lang/Object;"), "I")
    controlHook(CHAT_LOCK, "present", listOf("Ljava/lang/Object;"), "Z")
    controlHook(CHAT_LOCK, "close", listOf("Ljava/lang/Object;"), "V")
    controlHook(CHAT_LOCK, "fingerprintOn", emptyList(), "Z")
    requireReachable(FINGERPRINT_LOCK, true)
}

/**
 * The chat screen is the one Telegram screen whose onFragmentCreate reads a chat, a user and a secret
 * chat from its arguments, and the folder it was opened in. Its base, BaseFragment, keeps its members'
 * names, and LaunchActivity's getLastFragment() is the static one that asks the screen stack for its
 * last screen. Found and assembled on a copy, or [ChatLockPlan.missing] says why not.
 */
internal fun BytecodePatchContext.resolveChatLock(): ChatLockPlan = try {
    chatLock().also { plan -> plan.apply { MutableMethod(ImmutableMethod.of(it)) } }
} catch (failed: PatchException) {
    ChatLockPlan(null, null, failed.message?.removePrefix("Local controls: ")?.removeSuffix(" (before editing)"))
} catch (failed: RuntimeException) {
    ChatLockPlan(null, null, "the chat screen can't be read (${failed.javaClass.simpleName}: ${failed.message})")
}

private fun BytecodePatchContext.chatLock(): ChatLockPlan {
    requireChatLockRuntime()
    val found = mutableListOf<Pair<String, String>>()
    forEachClassMentioning(Mention.string("enc_id") and Mention.string("dialog_folder_id")) { cls ->
        if (cls.origType.startsWith("Lapp/hushtelegram/")) return@forEachClassMentioning
        cls.methods.filter { it.opensChat() }.forEach { found += cls.type to it.toString() }
    }
    val (type, wanted) = found.controlSingle("the chat screen")
    val create = tgMutableClassDefBy(type).methods.single { it.toString() == wanted }
    // The hook's answer goes in a register of the screen's own, under the one this takes.
    controlShape(create.localRegisterCount() >= 1, "the chat screen has no register to answer in")
    val flow = try {
        ControlFlow.of(create)
    } catch (failed: IllegalArgumentException) {
        throw PatchException("Local controls: the chat screen can't be read (${failed.message}) (before editing)")
    }
    controlShape(flow.normal.none { 0 in it } && flow.exceptional.none { 0 in it },
        "something jumps back to the start of the chat screen")

    val base = screenBase(type)
    controlShape(base != null, "the chat screen's base class is missing")
    controlMembers(base!!, "getArguments()$CHAT_BUNDLE", "getCurrentAccount()I", "presentFragment($base)Z", "removeSelfFromStack()V")

    // getLastFragment(), not getSafeLastFragment(): the screen in front, whatever it is.
    val launch = tgClassDefByOrNull(LAUNCH_ACTIVITY)
    controlShape(launch != null && AccessFlags.PUBLIC.isSet(launch.accessFlags), "Telegram's main screen is missing")
    val lasts = launch!!.methods.filter { m ->
        AccessFlags.STATIC.isSet(m.accessFlags) && AccessFlags.PUBLIC.isSet(m.accessFlags) && m.parameterTypes.isEmpty() && m.returnType == base &&
            m.controlBody().filter { it.opcode == Opcode.INVOKE_INTERFACE }.mapNotNull { it.controlRef() }.let { calls ->
                calls.isNotEmpty() && calls.all { it.substringAfter("->") == "getLastFragment()$base" }
            }
    }
    val last = lasts.controlSingle("the main screen's last screen").toString()
    requireReachable(last, true)
    return ChatLockPlan(create, ChatLockRefs(base, last), null)
}

/** Whether this is a screen's onFragmentCreate that reads which chat to open from its arguments. */
private fun Method.opensChat() = origName == "onFragmentCreate" && parameterTypes.isEmpty() && origReturnType == "Z" &&
    !AccessFlags.STATIC.isSet(accessFlags) && controlBody().mapNotNull { it.controlString() }.toSet().containsAll(CHAT_SCREEN_KEYS)

/** Gives the chat lock's stubs this build's chat screen base, screen stack and fingerprint switch. */
internal fun BytecodePatchContext.writeChatLockStubs(refs: ChatLockRefs) {
    writeStub(CHAT_LOCK, "arguments", 2, """
        check-cast p0, ${refs.base}
        invoke-virtual {p0}, ${refs.arguments}
        move-result-object v0
        return-object v0
    """)
    writeStub(CHAT_LOCK, "account", 2, """
        check-cast p0, ${refs.base}
        invoke-virtual {p0}, ${refs.account}
        move-result v0
        return v0
    """)
    // Shown over the screen in front, the way Telegram opens a chat; with none, nothing to show it over.
    writeStub(CHAT_LOCK, "present", 3, """
        invoke-static {}, ${refs.last}
        move-result-object v0
        if-nez v0, :hush_show
        const/4 v1, 0x0
        return v1
        :hush_show
        check-cast p0, ${refs.base}
        invoke-virtual {v0, p0}, ${refs.present}
        move-result v1
        return v1
    """)
    writeStub(CHAT_LOCK, "close", 1, """
        check-cast p0, ${refs.base}
        invoke-virtual {p0}, ${refs.close}
        return-void
    """)
    writeStub(CHAT_LOCK, "fingerprintOn", 1, """
        sget-boolean v0, $FINGERPRINT_LOCK
        return v0
    """)
}
