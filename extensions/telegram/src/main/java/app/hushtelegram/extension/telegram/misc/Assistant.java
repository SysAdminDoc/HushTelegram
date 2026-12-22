/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import android.app.Activity;
import android.content.Context;
import android.text.SpannableStringBuilder;
import androidx.annotation.Nullable;
import app.hushtelegram.extension.shared.L10n;
import app.hushtelegram.extension.shared.Utils;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
import app.hushtelegram.extension.telegram.settings.AssistantSheet;
import app.hushtelegram.extension.telegram.settings.FamilyNames;
import app.hushtelegram.extension.telegram.settings.PatchFamily;
import app.hushtelegram.extension.telegram.settings.Settings;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Ask assistant (#133): a message's long-press menu and the selection bar offer the person's own
 * prompts, and the answer from the service they set up shows in a sheet only they see. From there
 * it can be copied or put in the message box, where it waits as a draft like anything typed.
 *
 * <p>Only the text of the messages picked goes out, and with more than one of them who wrote each.
 * It goes once per tap, to the address in {@link AssistantStore}, and there's none until the person
 * types one. The first time for an address the sheet says so and waits. Secret chats never have
 * the item.
 */
public final class Assistant {
    private Assistant() {}

    /** The selection bar's item, after the kept media ones. */
    static final int SELECTION_ITEM = 0x48544d26;
    /** The most text one question may hold. */
    static final int MAX_TEXT = 60_000;
    /** How often the sheet redraws while an answer comes in. */
    private static final long REDRAW_MS = 100;

    /** Runs a request. Each has a thread of its own, since a cancelled one can take a moment to let go. */
    static Executor work = task -> {
        Thread thread = new Thread(task, "HushTelegram Assistant");
        thread.setDaemon(true);
        thread.start();
    };

    /** Whether the switch is on, HushTelegram isn't paused and the patch wrote the stubs. */
    static boolean on() {
        return MessageMenu.on(Settings.MESSAGE_MENU_ASSISTANT) && PatchFamily.Capability.ASSISTANT.installed();
    }

    /** Whether the message menu offers it: a message with words in it, outside secret chats. */
    static boolean offered(Object chat, Object message) {
        try {
            return on() && !MessageMenu.secret(MessageMenu.dialog(message)) && !MessageMenu.copyable(chat, message).trim().isEmpty();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSAGE_MENU_REPEAT, "assistant item", failure);
            return false;
        }
    }

    /** The message menu's item. */
    static void choose(Context context, Object chat, Object message) {
        // An album's caption can sit on another of its messages than the one held down.
        String text = MessageMenu.copyable(chat, message);
        ask(context, chat, Collections.singletonList(message), text);
    }

    /** Asked by the selection bar's click hook. Returns what Telegram's own handler should see. */
    static int clicked(Object chat) {
        try {
            if (!on()) return SelectBetween.TAKEN;
            List<Object> messages = SelectBetween.selectedMessages(chat);
            if (messages.isEmpty()) return SelectBetween.TAKEN;
            Context host = MessageMenu.activity(chat);
            // Asked, the bar leaves selection the way its back arrow does.
            return ask(host != null ? host : Utils.getContext(), chat, messages, text(messages)) ? SelectionScreenshot.BACK : SelectBetween.TAKEN;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSAGE_MENU_REPEAT, "assistant selection", failure);
            MessageMenu.feedback(Utils.getContext(), L10n.t("Couldn't complete that action. Try again."));
            return SelectBetween.TAKEN;
        }
    }

    /** Lists the prompts for [text], or says why it can't. */
    private static boolean ask(Context context, Object chat, List<Object> messages, String text) {
        for (Object message : messages) {
            if (MessageMenu.secret(MessageMenu.dialog(message))) return refuse(context, L10n.t(context, "Not in secret chats"));
        }
        if (text.trim().isEmpty()) return refuse(context, L10n.t(context, "There's no text in that"));
        if (text.length() > MAX_TEXT) return refuse(context, L10n.t(context, "That's too much text. Select fewer messages."));
        AssistantStore.Service service = AssistantStore.service();
        if (service == null) return refuse(context, L10n.t(context, "Add an assistant service in settings first"));
        List<AssistantStore.Prompt> prompts = AssistantStore.prompts();
        List<String> names = new ArrayList<>();
        for (AssistantStore.Prompt prompt : prompts) names.add(prompt.name);
        boolean sendable = MessageMenu.canSend(messages.get(0));
        WeakReference<Object> held = new WeakReference<>(chat);
        Utils.runOnMainThread(() -> MessageMenu.chooseRow(context, L10n.t(context, "Ask assistant"), names, Settings.MESSAGE_MENU_ASSISTANT,
                index -> open(held, new Question(service, prompts.get(index), text, held, sendable))));
        HookStatus.counted(FamilyNames.MESSAGE_MENU_REPEAT, "assistant opened");
        return true;
    }

    private static boolean refuse(Context context, String why) {
        MessageMenu.feedback(context, why);
        return false;
    }

    private static void open(WeakReference<Object> held, Question question) {
        try {
            Object chat = held.get();
            Activity activity = chat == null ? null : MessageMenu.activity(chat);
            if (activity == null || activity.isFinishing() || activity.isDestroyed()) throw new IllegalStateException("no screen to show it on");
            AssistantSheet.show(activity, question);
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.MESSAGE_MENU_REPEAT, "assistant sheet", failure);
            MessageMenu.feedback(Utils.getContext(), L10n.t("Couldn't complete that action. Try again."));
        }
    }

    /**
     * The words of the messages picked, oldest first. More than one of them carry who wrote each, so
     * a conversation reads as one. Messages without words are left out.
     */
    static String text(List<Object> picked) {
        List<Object> messages = new ArrayList<>(picked);
        Collections.sort(messages, Comparator.<Object>comparingInt(MessageMenu::date).thenComparingInt(MessageMenu::id));
        List<Object> worded = new ArrayList<>();
        for (Object message : messages) {
            String text = MessageMenu.text(message);
            if (text != null && !text.trim().isEmpty()) worded.add(message);
        }
        if (worded.size() == 1) return MessageMenu.text(worded.get(0)).trim();
        StringBuilder all = new StringBuilder();
        for (Object message : worded) {
            if (all.length() > 0) all.append("\n\n");
            String name = name(message);
            if (!name.isEmpty()) all.append(name).append(": ");
            all.append(MessageMenu.text(message).trim());
        }
        return all.toString();
    }

    private static String name(Object message) {
        int account = MessageMenu.account(message);
        long sender = MessageMenu.sender(message);
        if (sender != 0 && sender == MessageMenu.selfId(account)) return L10n.t("Me");
        String name = MessageMenu.title(account, sender);
        return name == null ? "" : name.trim();
    }

    /** Hears how a request goes, on the main thread, and nothing once it's cancelled. */
    public interface Reader {
        /** The answer so far. */
        void grew(String soFar);

        /** The whole answer, or what came of it before it stopped early. */
        void done(String answer, boolean cutShort);

        /** Why there's no answer, ready to show. */
        void failed(String why);
    }

    /** One prompt about the messages picked, and what the sheet can do with it. Used on the main thread. */
    public static final class Question {
        private final AssistantStore.Service service;
        private final AssistantStore.Prompt prompt;
        private final String text;
        private final WeakReference<Object> chat;
        private final boolean sendable;
        @Nullable private AssistantClient.Call call;

        Question(AssistantStore.Service service, AssistantStore.Prompt prompt, String text, WeakReference<Object> chat, boolean sendable) {
            this.service = service;
            this.prompt = prompt;
            this.text = text;
            this.chat = chat;
            this.sendable = sendable;
        }

        /** The prompt's name. */
        public String title() {
            return prompt.name;
        }

        /** What the person calls the service. */
        public String serviceName() {
            return service.label();
        }

        /** Where the messages go. */
        public String host() {
            return service.host();
        }

        /** Whether the person hasn't been told yet that messages go to this address. */
        public boolean needsNotice() {
            return !AssistantStore.told(service);
        }

        /** They've read it and gone on. Should the write fail, the next question says it again. */
        public void agree() {
            Utils.runInOrderOnBackgroundThread(() -> AssistantStore.markTold(service));
        }

        /** Asks, or asks again. */
        public void start(Reader reader) {
            cancel();
            AssistantClient.Call started = new AssistantClient.Call();
            call = started;
            HookStatus.counted(FamilyNames.MESSAGE_MENU_REPEAT, "assistant asked");
            work.execute(() -> run(started, reader));
        }

        private void run(AssistantClient.Call started, Reader reader) {
            AtomicReference<String> waiting = new AtomicReference<>();
            Runnable tell;
            try {
                AssistantClient.Result result = AssistantClient.ask(service, prompt.text, text, started, soFar -> {
                    // One redraw at a time, always with the newest text.
                    if (soFar.isEmpty() || waiting.getAndSet(soFar) != null) return;
                    Utils.runOnMainThreadDelayed(() -> {
                        String newest = waiting.getAndSet(null);
                        if (newest != null && !started.cancelled()) reader.grew(newest);
                    }, REDRAW_MS);
                });
                HookStatus.counted(FamilyNames.MESSAGE_MENU_REPEAT, result.cutShort ? "assistant answer cut short" : "assistant answered");
                tell = () -> reader.done(result.answer, result.cutShort);
            } catch (AssistantClient.Failed failed) {
                if (failed.why == AssistantClient.Why.CANCELLED) return;
                HookStatus.counted(FamilyNames.MESSAGE_MENU_REPEAT, failed.getMessage());
                tell = () -> reader.failed(failed.said());
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.MESSAGE_MENU_REPEAT, "assistant request", failure);
                tell = () -> reader.failed(L10n.t("Couldn't complete that action. Try again."));
            }
            Runnable last = tell;
            Utils.runOnMainThread(() -> {
                waiting.set(null);
                if (!started.cancelled()) last.run();
            });
        }

        /** Ends the request under way, if any. Its connection is closed and its reader hears nothing more. */
        public void cancel() {
            if (call != null) call.cancel();
            call = null;
        }

        /** Whether the chat takes messages, so an answer can go in its box. */
        public boolean sendable() {
            return sendable && chat.get() != null;
        }

        public void copy(Context context, String answer) {
            try {
                Utils.setClipboard(context, L10n.t(context, "Ask assistant"), answer);
                MessageMenu.feedback(context, L10n.t(context, "Text copied"));
                HookStatus.counted(FamilyNames.MESSAGE_MENU_REPEAT, "assistant answer copied");
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.MESSAGE_MENU_REPEAT, "assistant copy", failure);
                MessageMenu.feedback(context, L10n.t(context, "Couldn't copy that. Try again."));
            }
        }

        /** Puts the answer in the chat's message box, under anything typed there already. Nothing is sent. */
        public boolean draft(Context context, String answer) {
            try {
                Object to = chat.get();
                if (to == null) throw new IllegalStateException("the chat is gone");
                CharSequence typed = boxText(to);
                boolean empty = typed == null || typed.toString().trim().isEmpty();
                CharSequence both = empty ? answer : new SpannableStringBuilder(typed).append("\n\n").append(answer);
                if (!fillBox(to, both)) throw new IllegalStateException("no message box");
                HookStatus.counted(FamilyNames.MESSAGE_MENU_REPEAT, "assistant answer put in the box");
                return true;
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.MESSAGE_MENU_REPEAT, "assistant draft", failure);
                MessageMenu.feedback(context, L10n.t(context, "Couldn't complete that action. Try again."));
                return false;
            }
        }
    }

    /**
     * Asks the service in the editor which models it offers. [got] gets their names and [failed] why
     * there are none, on the main thread, and neither once it's cancelled.
     */
    public static AssistantClient.Call fetchModels(AssistantStore.Service service, Consumer<List<String>> got, Consumer<String> failed) {
        AssistantClient.Call call = new AssistantClient.Call();
        work.execute(() -> {
            Runnable tell;
            try {
                List<String> names = AssistantClient.models(service, call);
                HookStatus.counted(FamilyNames.MESSAGE_MENU_REPEAT, "assistant models fetched");
                tell = names.isEmpty() ? () -> failed.accept(L10n.t("The service lists no models. Type the name yourself."))
                        : () -> got.accept(names);
            } catch (AssistantClient.Failed refused) {
                HookStatus.counted(FamilyNames.MESSAGE_MENU_REPEAT, refused.getMessage());
                tell = () -> failed.accept(refused.said());
            } catch (Throwable failure) {
                HookStatus.threw(FamilyNames.MESSAGE_MENU_REPEAT, "assistant models", failure);
                tell = () -> failed.accept(L10n.t("Couldn't complete that action. Try again."));
            }
            Runnable last = tell;
            Utils.runOnMainThread(() -> {
                if (!call.cancelled()) last.run();
            });
        });
        return call;
    }

    /** What's typed in the chat's message box, formatting included. Null when it's empty. Replaced when patching. */
    public static CharSequence boxText(Object chat) { return null; }

    /** Puts the text in the chat's message box. False when the chat has none. Replaced when patching. */
    public static boolean fillBox(Object chat, CharSequence text) { return false; }

    /** The icon beside Ask assistant. Replaced when patching. */
    public static int icon() { return 0; }
}
