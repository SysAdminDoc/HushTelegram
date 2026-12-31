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
import app.morphe.patches.telegram.misc.extension.freeLocalsAt
import app.morphe.patches.telegram.misc.extension.localRegisterCount
import app.morphe.patches.telegram.misc.extension.requireStatusMethod
import app.morphe.patches.telegram.misc.extension.writeStub
import app.morphe.patches.telegram.misc.localcontrols.Mention
import app.morphe.patches.telegram.misc.localcontrols.controlBody
import app.morphe.patches.telegram.misc.localcontrols.controlField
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
import app.morphe.util.namedRegisters
import app.morphe.util.names.addInstructionsWithLabels
import app.morphe.util.names.origDefiningClass
import app.morphe.util.names.origName
import app.morphe.util.names.origReturnType
import app.morphe.util.names.origType
import app.morphe.util.names.tgClassDefByOrNull
import app.morphe.util.names.tgMutableClassDefBy
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.Instruction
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
 * The extension answers first, through [hook]. A no makes onFragmentCreate answer false, which tells
 * Telegram not to show the screen at all, before the screen has read or registered anything; a yes
 * goes on to the stock first instruction.
 */
internal fun insertChatGate(target: MutableMethod, hook: String = CHAT_LOCK_OPENS) {
    val self = target.localRegisterCount()
    target.addInstructionsWithLabels(0, """
        invoke-static/range {v$self .. v$self}, $hook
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

internal const val CHAT_LOCK_PROFILE = "$CHAT_LOCK->profileOpens(Ljava/lang/Object;)Z"
internal const val CHAT_LOCK_MEDIA = "$CHAT_LOCK->mediaOpens(Ljava/lang/Object;)Z"
internal const val CHAT_LOCK_TOPICS = "$CHAT_LOCK->topicsOpens(Ljava/lang/Object;)Z"

/** What the profile's onFragmentCreate reads: the person or group, a secret chat, and whether it's the profile tab. */
internal val PROFILE_SCREEN_KEYS = listOf("user_id", "chat_id", "dialog_id", "my_profile", "hasMainTabs")

/** What the shared media screen's onFragmentCreate reads. */
internal val MEDIA_SCREEN_KEYS = listOf("type", "dialog_id", "topic_id", "hashtag", "storiesCount", "start_from")

/** What the topic list's constructor reads from the arguments it keeps: the forum, and what it's picked for. */
internal val TOPICS_SCREEN_KEYS = listOf("chat_id", "for_select", "forward_to", "bot_share_to")

/** A screen of a locked chat with its own gate: its onFragmentCreate [create], or [missing] says why not. */
internal class ChatScreenGate(val what: String, val create: MutableMethod?, val hook: String, val missing: String?) {
    fun apply(into: (MutableMethod) -> MutableMethod = { it }) {
        insertChatGate(into(create ?: return), hook)
    }
}

/**
 * A locked forum's topic list and the chat list's side panel. The side panel opens a forum by calling
 * the topic list's onFragmentCreate itself and showing the screen whatever it answers, so its [panel]
 * method has to heed the answer too. The stubs reach [topics], the topic list's class, and [parent],
 * the field the side panel's own topic lists keep the chat list in.
 */
internal class TopicsGate(
    val create: MutableMethod?,
    val panel: MutableMethod?,
    val topics: String?,
    val parent: String?,
    val base: String?,
    val missing: String?,
    private val origTopics: String? = topics,
) {
    fun apply(into: (MutableMethod) -> MutableMethod = { it }) {
        insertChatGate(into(create ?: return), CHAT_LOCK_TOPICS)
        into(panel!!).heedPanel(origTopics!!)
    }
}

/** The other screens a locked chat shows: its profile, its shared media and a locked forum's topic list. */
internal class ChatLockScreens(val profile: ChatScreenGate, val media: ChatScreenGate, val topics: TopicsGate)

/**
 * Finds the profile, shared media and topic list screens, and rehearses each one's gate on a copy.
 * Each is on its own: one this build can't gate comes back with why, and the lock goes on without it.
 * [base] is BaseFragment, which the chat lock's stubs cast a screen to.
 */
internal fun BytecodePatchContext.resolveChatLockScreens(base: String) = ChatLockScreens(
    profile = rehearsedGate("the profile") { screenGate("the profile", CHAT_LOCK_PROFILE, base, PROFILE_SCREEN_KEYS) },
    media = rehearsedGate("shared media") { screenGate("shared media", CHAT_LOCK_MEDIA, base, MEDIA_SCREEN_KEYS) },
    topics = try {
        topicsGate(base).also { plan -> plan.apply { MutableMethod(ImmutableMethod.of(it)) } }
    } catch (failed: PatchException) {
        TopicsGate(null, null, null, null, null, gateMissing(failed))
    } catch (failed: RuntimeException) {
        TopicsGate(null, null, null, null, null, "the topic list can't be read (${failed.javaClass.simpleName}: ${failed.message})")
    },
)

private fun gateMissing(failed: PatchException) = failed.message?.removePrefix("Local controls: ")?.removeSuffix(" (before editing)")

private fun rehearsedGate(what: String, find: () -> ChatScreenGate): ChatScreenGate = try {
    find().also { plan -> plan.apply { MutableMethod(ImmutableMethod.of(it)) } }
} catch (failed: PatchException) {
    ChatScreenGate(what, null, "", gateMissing(failed))
} catch (failed: RuntimeException) {
    ChatScreenGate(what, null, "", "$what can't be read (${failed.javaClass.simpleName}: ${failed.message})")
}

/** The one screen whose onFragmentCreate reads every one of [keys], ready for a gate through [hook]. */
private fun BytecodePatchContext.screenGate(what: String, hook: String, base: String, keys: List<String>): ChatScreenGate {
    controlHook(CHAT_LOCK, hook.substringAfter("->").substringBefore("("), listOf("Ljava/lang/Object;"), "Z")
    val found = mutableListOf<Pair<String, String>>()
    forEachClassMentioning(keys.map(Mention::string).reduce { all, key -> all and key }) { cls ->
        if (cls.origType.startsWith("Lapp/hushtelegram/")) return@forEachClassMentioning
        cls.methods.filter { it.isFragmentCreate() && it.loadsAll(keys) }.forEach { found += cls.type to it.toString() }
    }
    val (type, wanted) = found.controlSingle(what)
    val create = tgMutableClassDefBy(type).methods.single { it.toString() == wanted }
    requireGateFits(create, what, type, base)
    return ChatScreenGate(what, create, hook, null)
}

/** Whether a gate can go at the start of [create]: a register to answer in, nothing jumping back there, a screen of [base]'s. */
private fun BytecodePatchContext.requireGateFits(create: Method, what: String, type: String, base: String) {
    controlShape(create.localRegisterCount() >= 1, "$what has no register to answer in")
    val flow = try {
        ControlFlow.of(create)
    } catch (failed: IllegalArgumentException) {
        throw PatchException("Local controls: $what can't be read (${failed.message}) (before editing)")
    }
    controlShape(flow.normal.none { 0 in it } && flow.exceptional.none { 0 in it }, "something jumps back to the start of $what")
    controlShape(screenBase(type) == base, "$what isn't a screen the chat lock's stubs reach")
}

private fun Method.isFragmentCreate() = origName == "onFragmentCreate" && parameterTypes.isEmpty() && origReturnType == "Z" &&
    !AccessFlags.STATIC.isSet(accessFlags) && implementation != null

private fun Method.loadsAll(keys: List<String>) = controlBody().mapNotNull { it.controlString() }.toSet().containsAll(keys)

/**
 * The topic list is the screen whose constructor reads a forum and what it's picked for from its
 * arguments. The side panel is the one place that calls its onFragmentCreate and drops the answer.
 */
private fun BytecodePatchContext.topicsGate(base: String): TopicsGate {
    controlHook(CHAT_LOCK, "topicsOpens", listOf("Ljava/lang/Object;"), "Z")
    controlHook(CHAT_LOCK, "slidingTopics", listOf("Ljava/lang/Object;"), "Z")
    controlHook(CHAT_LOCK, "freshTopics", listOf("Ljava/lang/Object;"), "Ljava/lang/Object;")
    val found = mutableListOf<String>()
    forEachClassMentioning(Mention.string("for_select") and Mention.string("bot_share_to")) { cls ->
        if (cls.origType.startsWith("Lapp/hushtelegram/")) return@forEachClassMentioning
        if (cls.methods.any { it.origName == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf(CHAT_BUNDLE) && it.loadsAll(TOPICS_SCREEN_KEYS) }) {
            found += cls.type
        }
    }
    val topics = found.controlSingle("the topic list")
    val cls = tgMutableClassDefBy(topics)
    val init = cls.methods.single { it.origName == "<init>" && it.parameterTypes.map(CharSequence::toString) == listOf(CHAT_BUNDLE) }
    controlShape(AccessFlags.PUBLIC.isSet(cls.accessFlags) && !AccessFlags.ABSTRACT.isSet(cls.accessFlags) && AccessFlags.PUBLIC.isSet(init.accessFlags),
        "the topic list can't be made from outside it")
    val create = cls.methods.filter { it.isFragmentCreate() }.controlSingle("the topic list's onFragmentCreate")
    requireGateFits(create, "the topic list", topics, base)
    controlMembers(base, "getArguments()$CHAT_BUNDLE")

    val panels = mutableListOf<Pair<String, String>>()
    val origTopics = cls.origType
    forEachClassMentioning(Mention.type(origTopics)) { owner ->
        owner.methods.filter { method -> method.controlBody().let { body -> body.indices.any { body.dropsAnswerOf(it, origTopics) } } }
            .forEach { panels += owner.type to it.toString() }
    }
    val (owner, wanted) = panels.controlSingle("the chat list's side panel")
    val panel = tgMutableClassDefBy(owner).methods.single { it.toString() == wanted }
    val parent = panel.panelParent(origTopics)
    panel.panelCall(origTopics)
    return TopicsGate(create, panel, topics, parent, base, null, origTopics)
}

/** Whether [at] calls [topics]' onFragmentCreate and goes on without reading the answer. */
private fun List<Instruction>.dropsAnswerOf(at: Int, topics: String) =
    (this[at].opcode == Opcode.INVOKE_VIRTUAL || this[at].opcode == Opcode.INVOKE_VIRTUAL_RANGE) &&
        this[at].controlRef() == "$topics->onFragmentCreate()Z" && getOrNull(at + 1)?.opcode != Opcode.MOVE_RESULT

/** Where the side panel opens a topic list, the paused check's way past it, and a register free between them. */
private class PanelCall(val call: Int, val skip: Int, val free: Int)

private fun Method.panelCall(topics: String): PanelCall {
    val body = controlBody()
    val call = body.indices.filter { body.dropsAnswerOf(it, topics) }.controlSingle("the side panel's topic list")
    // The side panel opens nothing while it's paused: `iget-boolean vP, panel.paused; if-nez vP, past`.
    val check = (call - 1 downTo maxOf(1, call - 4)).firstOrNull { at ->
        body[at].opcode == Opcode.IF_NEZ && body[at - 1].opcode == Opcode.IGET_BOOLEAN &&
            body[at].namedRegisters().first() == body[at - 1].namedRegisters().first()
    }
    controlShape(check != null, "the side panel no longer checks it's paused before it opens a topic list")
    val flow = try {
        ControlFlow.of(this)
    } catch (failed: IllegalArgumentException) {
        throw PatchException("Local controls: the side panel can't be read (${failed.message}) (before editing)")
    }
    val skip = flow.normal[check!!].filter { it != check + 1 }.controlSingle("the side panel's way past a topic list")
    controlShape(flow.normal.withIndex().none { (at, next) -> at != call && call + 1 in next } && flow.exceptional.none { call + 1 in it },
        "something jumps into the side panel right after it opens a topic list")
    val free = freeLocalsAt("the side panel's answer", call + 1, 1, listOf(skip), highest = 255).single()
    return PanelCall(call, skip, free)
}

/**
 * The field the side panel writes the chat list into on its topic list, between making it and asking
 * it: `iput-object chatList, topics, Topics->parent`. Its type is the side panel's own class.
 */
private fun Method.panelParent(topics: String): String {
    val body = controlBody()
    val call = body.indices.single { body.dropsAnswerOf(it, topics) }
    val screen = body[call].namedRegisters().first()
    val made = (call - 1 downTo 0).firstOrNull { at ->
        body[at].opcode == Opcode.INVOKE_DIRECT && body[at].controlRef() == "$topics-><init>($CHAT_BUNDLE)V" && body[at].namedRegisters().first() == screen
    }
    controlShape(made != null, "the side panel no longer makes the topic list it opens")
    val writes = (made!! + 1 until call).filter { at ->
        body[at].opcode == Opcode.IPUT_OBJECT && body[at].namedRegisters().getOrNull(1) == screen && body[at].controlField()?.let { field ->
            field.origDefiningClass == topics && field.type == definingClass
        } == true
    }
    val write = writes.controlSingle("the chat list the side panel hands its topic list")
    return body[write].controlField()!!.toString()
}

/**
 * Makes the side panel heed the topic list's answer: right after the call, a no takes the same way
 * past as a paused side panel, so nothing of the forum shows.
 */
internal fun MutableMethod.heedPanel(origTopics: String) {
    val site = panelCall(origTopics)
    addInstructionsWithLabels(site.call + 1, """
        move-result v${site.free}
        if-eqz v${site.free}, :hush_past
    """, ExternalLabel("hush_past", getInstruction(site.skip)))
}

/** Gives the topic list's stubs this build's class and the side panel's field. */
internal fun BytecodePatchContext.writeTopicsStubs(gate: TopicsGate) {
    writeStub(CHAT_LOCK, "slidingTopics", 2, """
        check-cast p0, ${gate.topics}
        iget-object v0, p0, ${gate.parent}
        if-eqz v0, :hush_own
        const/4 v0, 0x1
        return v0
        :hush_own
        const/4 v0, 0x0
        return v0
    """)
    writeStub(CHAT_LOCK, "freshTopics", 3, """
        check-cast p0, ${gate.base}
        invoke-virtual {p0}, ${gate.base}->getArguments()$CHAT_BUNDLE
        move-result-object v0
        new-instance v1, ${gate.topics}
        invoke-direct {v1, v0}, ${gate.topics}-><init>($CHAT_BUNDLE)V
        return-object v1
    """)
}
