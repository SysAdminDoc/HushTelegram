/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.view.View;
import androidx.annotation.Nullable;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.function.Function;
import app.hushtelegram.extension.shared.L10n;
import app.hushtelegram.extension.shared.Utils;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
import app.hushtelegram.extension.shared.settings.HushTelegramPause;
import app.hushtelegram.extension.telegram.settings.FamilyNames;
import app.hushtelegram.extension.telegram.settings.PasscodePrompt;
import app.hushtelegram.extension.telegram.settings.PatchFamily;
import app.hushtelegram.extension.telegram.settings.Settings;
import app.hushtelegram.extension.telegram.settings.SettingsLock;

/**
 * Lock picked chats, a switch under Hide picked chats (#66). A chat locked from the chat list's long
 * press menu asks for Telegram's own passcode before it opens, or a strong fingerprint or face first
 * when Telegram unlocks with the fingerprint. The patch asks {@link #opens} at the start of the chat
 * screen's onFragmentCreate, which every way into a chat goes through: the chat list, search, a
 * notification, a link, a preview and a forward's go to chat alike. A no there stops Telegram from
 * showing the screen at all, and the right answer shows that same screen again. An unlock lasts
 * until Telegram goes to the background: then it's forgotten, and a locked chat still open closes.
 *
 * <p>The lock is on only while the switch is and Telegram has a passcode, so it's never weaker than
 * Telegram's own lock screen: the passcode is Telegram's, checked by Telegram, with the same count of
 * wrong tries ({@link AppPasscode}). Nothing about it is kept here, and the unlocks live in memory
 * only. The locked chats are kept per account on this phone, like the hidden ones, and stay out of a
 * settings backup the same way. Off or paused, every chat opens as stock.
 */
public final class ChatLock {
    private ChatLock() {}

    /** Where each account's locked chats are kept, by user ID. */
    static final String PREFS = "hushtelegram_locked_chats";

    /** The long press menu's Lock chat and Unlock chat, ids far from Telegram's own. */
    static final int LOCK_ID = 0x48544818;
    static final int UNLOCK_ID = 0x48544819;

    private static final String FAMILY = FamilyNames.HIDE_FOLDER_COUNTERS;

    static Function<Context, SharedPreferences> store = context -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

    /** What this needs from Telegram, through the stubs below. A test answers it itself. */
    interface Telegram {
        /** The chat screen's arguments, which name the chat it opens. */
        @Nullable
        Bundle arguments(Object chat);

        /** The account slot the chat screen opens under. */
        int account(Object chat);

        /** Shows the chat screen over the one in front, the way Telegram opens a chat. */
        boolean present(Object chat);

        /** Takes the chat screen off Telegram's stack. */
        void close(Object chat);

        /** Whether Telegram unlocks with the fingerprint. */
        boolean fingerprintOn();
    }

    static Telegram telegram = new Stubs();

    /** How the question is put. A test answers it itself. */
    interface Prompt {
        /**
         * Asks over [activity], a strong biometric first when [biometric], and runs [granted] after
         * a right answer. [ended] runs once the question is over, whatever the answer.
         */
        void ask(Activity activity, boolean biometric, Runnable granted, Runnable ended);
    }

    static Prompt prompt = ChatLock::askNow;

    // Main thread only, all of it.
    private static final Set<String> UNLOCKED = new HashSet<>();
    /** Each locked chat screen open now, so going to the background can close it. */
    private static final Map<Object, Boolean> OPEN = new WeakHashMap<>();
    /** The chat screen waiting for an answer, and the key it unlocks. */
    private static Object waiting;
    private static String waitingKey;
    private static boolean asking;
    private static WeakReference<Activity> askedOver = new WeakReference<>(null);
    /** Telegram's screen that's resumed, which the question goes over. */
    private static WeakReference<Activity> front = new WeakReference<>(null);
    private static int started;

    /** Each chat list's two items, so they can follow the selection. Main thread only. */
    private static final Map<Object, WeakReference<View>> LOCK_ITEMS = new WeakHashMap<>();
    private static final Map<Object, WeakReference<View>> UNLOCK_ITEMS = new WeakHashMap<>();

    /** Watches Telegram's screens: a pending question shows on the next one, and leaving Telegram locks again. */
    public static void onTelegramStart(Context context) {
        if (context instanceof Application) ((Application) context).registerActivityLifecycleCallbacks(new Screens());
    }

    /**
     * Called first in the chat screen's onFragmentCreate. True lets Telegram go on as stock. False
     * makes onFragmentCreate answer false, so Telegram doesn't show the screen; the question goes up
     * instead, and the right answer shows this same screen again.
     */
    public static boolean opens(Object chat) {
        HookStatus.invoked(FAMILY);
        long dialog;
        int account;
        try {
            if (!active()) return true;
            dialog = dialogOf(telegram.arguments(chat));
            if (dialog == 0) return true;
            account = telegram.account(chat);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat lock", failure);
            return true;
        }
        long user = 0;
        Set<Long> locked = null;
        try {
            user = HiddenChats.telegram.userId(account);
            if (user == 0) return true;
            locked = lockedChats(user);
        } catch (Throwable failure) {
            // The chat is known but not whether it's locked: it asks rather than opens.
            HookStatus.threw(FAMILY, "chat lock list", failure);
        }
        if (locked != null && !locked.contains(dialog)) return true;
        String key = user + ":" + dialog;
        if (UNLOCKED.contains(key)) {
            OPEN.put(chat, Boolean.TRUE);
            return true;
        }
        HookStatus.counted(FAMILY, "locked chats asked for");
        request(chat, key);
        return false;
    }

    /**
     * Whether the lock is on: the switch, with a Telegram passcode set. The Pause switch turns it off
     * (pausing asked for the passcode); the marker file and safe mode don't ({@link Settings}).
     */
    static boolean active() {
        return Utils.settingsReady() && Settings.CHAT_LOCK.get() && AppPasscode.isSet();
    }

    /** HushTelegram classes the question runs through. */
    private static final String[] QUESTION = {"ChatLock", "PasscodePrompt", "AppPasscode"};

    /**
     * Whether a pause nobody gave the passcode for follows a crash the question could have caused: it
     * went through the question's code, or the start that held the lock crashed young. The locked chat
     * then stays closed without asking, so the question can't keep a crash loop going.
     */
    static boolean questionRefused() {
        return HushTelegramPause.pausedWithoutPasscode()
                && (HushTelegramPause.locksCrashedWhilePaused() || HushTelegramPause.lastCrashWentThrough(QUESTION));
    }

    /** The dialog ID the chat screen's arguments name, the way the chat screen reads them, or 0. */
    static long dialogOf(@Nullable Bundle arguments) {
        if (arguments == null) return 0;
        long chat = arguments.getLong("chat_id", 0);
        if (chat != 0) return -chat;
        long user = arguments.getLong("user_id", 0);
        if (user != 0) return user;
        int secret = arguments.getInt("enc_id", 0);
        // DialogObject.makeEncryptedDialogId.
        if (secret != 0) return 0x4000000000000000L | (secret & 0xffffffffL);
        return 0;
    }

    private static void request(Object chat, String key) {
        if (questionRefused()) {
            HookStatus.counted(FAMILY, "locked chats kept shut after a crash");
            Utils.showToastShort(L10n.t("Locked with your Telegram passcode."));
            return;
        }
        // One question at a time: a second chat asked for meanwhile stays closed.
        if (asking) return;
        waiting = chat;
        waitingKey = key;
        Activity activity = inFront();
        // Opened from a notification, the chat list's screen isn't in front yet: it asks once it is.
        if (activity != null) show(activity);
    }

    @Nullable
    private static Activity inFront() {
        Activity activity = front.get();
        return activity == null || activity.isFinishing() || activity.isDestroyed() ? null : activity;
    }

    private static void show(Activity activity) {
        if (waiting == null || asking) return;
        Object chat = waiting;
        String key = waitingKey;
        asking = true;
        askedOver = new WeakReference<>(activity);
        try {
            prompt.ask(activity, fingerprint(), () -> granted(chat, key), ChatLock::ended);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat lock question", failure);
            ended();
        }
    }

    private static void granted(Object chat, String key) {
        UNLOCKED.add(key);
        try {
            if (!telegram.present(chat)) HookStatus.counted(FAMILY, "unlocked chats Telegram didn't show");
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "unlocked chat", failure);
        }
    }

    private static void ended() {
        asking = false;
        waiting = null;
        waitingKey = null;
        askedOver = new WeakReference<>(null);
    }

    private static boolean fingerprint() {
        try {
            return telegram.fingerprintOn();
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat lock fingerprint", failure);
            return false;
        }
    }

    /** Telegram went to the background: every unlock is forgotten and each locked chat still open closes. */
    static void wentBack() {
        UNLOCKED.clear();
        if (!asking) {
            waiting = null;
            waitingKey = null;
        }
        List<Object> open = new ArrayList<>(OPEN.keySet());
        OPEN.clear();
        for (Object chat : open) {
            try {
                telegram.close(chat);
            } catch (Throwable failure) {
                HookStatus.threw(FAMILY, "locked chat closing", failure);
            }
        }
    }

    /** Started counts Telegram's visible screens; none left, outside a rotation, means it went to the background. */
    static final class Screens implements Application.ActivityLifecycleCallbacks {
        @Override public void onActivityStarted(Activity activity) { started++; }

        @Override public void onActivityStopped(Activity activity) {
            started = Math.max(0, started - 1);
            if (started == 0 && !activity.isChangingConfigurations()) wentBack();
        }

        @Override public void onActivityResumed(Activity activity) {
            front = new WeakReference<>(activity);
            if (waiting != null && !asking) show(activity);
        }

        @Override public void onActivityPaused(Activity activity) {
            if (front.get() == activity) front = new WeakReference<>(null);
        }

        @Override public void onActivityDestroyed(Activity activity) {
            // The question goes with the screen it was over, and its dialog never says so itself.
            if (asking && askedOver.get() == activity) ended();
        }

        @Override public void onActivityCreated(Activity activity, Bundle state) { }
        @Override public void onActivitySaveInstanceState(Activity activity, Bundle state) { }
    }

    /**
     * The real question: with Telegram's fingerprint unlock on, Android's prompt for a strong
     * biometric, and Telegram's passcode behind its Use passcode button or when it can't run. A
     * cancel leaves the chat closed. Without the fingerprint unlock, the passcode alone.
     */
    private static void askNow(Activity activity, boolean biometric, Runnable granted, Runnable ended) {
        if (biometric && biometricReady(activity)) {
            try {
                askBiometric(activity, granted, ended);
                return;
            } catch (RuntimeException failure) {
                // Android's prompt wouldn't start: the passcode still guards the chat.
                HookStatus.threw(FAMILY, "chat lock fingerprint prompt", failure);
            }
        }
        askPasscode(activity, granted, ended);
    }

    private static void askPasscode(Activity activity, Runnable granted, Runnable ended) {
        AlertDialog dialog = PasscodePrompt.ask(activity, L10n.t("Passcode needed"), granted);
        if (dialog == null) {
            ended.run();
            return;
        }
        dialog.setOnDismissListener(ignored -> ended.run());
    }

    private static boolean biometricReady(Activity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return true;
        BiometricManager manager = activity.getSystemService(BiometricManager.class);
        if (manager == null) return false;
        int answer = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                ? manager.canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_STRONG)
                : manager.canAuthenticate();
        return answer == BiometricManager.BIOMETRIC_SUCCESS;
    }

    private static void askBiometric(Activity activity, Runnable granted, Runnable ended) {
        CancellationSignal cancel = new CancellationSignal();
        BiometricPrompt.Builder builder = new BiometricPrompt.Builder(activity)
                .setTitle(L10n.t("Unlock chat"))
                .setNegativeButton(L10n.t("Use passcode"), activity.getMainExecutor(),
                        (ignored, which) -> askPasscode(activity, granted, ended));
        // Before Android 11 the prompt takes only strong biometrics; from then on it's asked to.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_STRONG);
        }
        builder.build().authenticate(cancel, activity.getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
            @Override public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult result) {
                ended.run();
                granted.run();
            }

            @Override public void onAuthenticationError(int code, CharSequence message) {
                if (code == BiometricPrompt.BIOMETRIC_ERROR_USER_CANCELED || code == BiometricPrompt.BIOMETRIC_ERROR_CANCELED
                        || activity.isFinishing() || activity.isDestroyed()) {
                    ended.run();
                    return;
                }
                // Locked out or unavailable: the passcode is never weaker, and it's still Telegram's.
                askPasscode(activity, granted, ended);
            }
        });
    }

    /** Each account's locked chats, or null when they can't be read. */
    @Nullable
    static Set<Long> lockedChats(long user) {
        Context context = Utils.getContext();
        if (context == null) return null;
        Set<String> saved = store.apply(context).getStringSet(String.valueOf(user), null);
        if (saved == null || saved.isEmpty()) return Collections.emptySet();
        Set<Long> ids = new LinkedHashSet<>();
        for (String id : saved) {
            try {
                ids.add(Long.parseLong(id));
            } catch (NumberFormatException skipped) {
                // Not one this wrote.
            }
        }
        return ids;
    }

    /** Saves [user]'s locked chats, or says it couldn't. */
    static boolean lockChats(long user, Set<Long> ids) {
        Context context = Utils.getContext();
        if (user == 0 || context == null) return false;
        SharedPreferences.Editor edit = store.apply(context).edit();
        if (ids.isEmpty()) {
            edit.remove(String.valueOf(user));
        } else {
            Set<String> saved = new LinkedHashSet<>();
            for (long id : ids) saved.add(String.valueOf(id));
            edit.putStringSet(String.valueOf(user), saved);
        }
        return edit.commit();
    }

    /** Called by {@link HiddenChats#menuItem}: Lock chat and Unlock chat under the long press menu's other items. */
    static void menuItem(Object list, Object more) {
        try {
            Context context = Utils.getContext();
            int icon = context == null ? 0 : context.getResources().getIdentifier("msg_secret", "drawable", context.getPackageName());
            Object lock = HiddenChats.telegram.addMenuItem(more, LOCK_ID, icon, L10n.t("Lock chat"));
            Object unlock = HiddenChats.telegram.addMenuItem(more, UNLOCK_ID, icon, L10n.t("Unlock chat"));
            if (lock instanceof View) LOCK_ITEMS.put(list, new WeakReference<>((View) lock));
            if (unlock instanceof View) UNLOCK_ITEMS.put(list, new WeakReference<>((View) unlock));
            menuShown(list);
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat lock items", failure);
        }
    }

    /**
     * Called by {@link HiddenChats#menuShown} each time the selection changes. With the lock on,
     * Unlock chat shows when every picked chat is locked and Lock chat when any isn't.
     */
    static void menuShown(Object list) {
        boolean lockShown = false;
        boolean unlockShown = false;
        try {
            if (PatchFamily.Capability.CHAT_LOCK.installed() && active()) {
                Set<Long> picked = picked(HiddenChats.telegram.selectedOf(list));
                long user = HiddenChats.telegram.userId(HiddenChats.telegram.selectedAccount());
                Set<Long> locked = user == 0 ? null : lockedChats(user);
                boolean all = !picked.isEmpty() && locked != null && locked.containsAll(picked);
                unlockShown = all;
                lockShown = !all && user != 0;
            }
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat lock items", failure);
        }
        shown(LOCK_ITEMS.get(list), lockShown);
        shown(UNLOCK_ITEMS.get(list), unlockShown);
    }

    private static void shown(@Nullable WeakReference<View> held, boolean shown) {
        View item = held == null ? null : held.get();
        if (item != null) item.setVisibility(shown ? View.VISIBLE : View.GONE);
    }

    /**
     * Called by {@link HiddenChats#menuChoice} for a tap on either item. Lock chat locks the picked
     * chats at once. Unlock chat asks the same question a locked chat does first, and takes the settings
     * lock's word too, since it lets the chats open freely again. Either closes the selection.
     */
    static int menuChoice(Object listener, int id) {
        try {
            if (id == UNLOCK_ID && SettingsLock.refuses()) return id;
            Set<Long> picked = picked(HiddenChats.telegram.selectedChats(listener));
            long user = HiddenChats.telegram.userId(HiddenChats.telegram.selectedAccount());
            if (picked.isEmpty() || user == 0 || !active()) return HiddenChats.CLOSE_SELECTION;
            if (id == LOCK_ID) {
                change(user, picked, true);
                return HiddenChats.CLOSE_SELECTION;
            }
            if (questionRefused()) {
                Utils.showToastShort(L10n.t("Locked with your Telegram passcode."));
                return HiddenChats.CLOSE_SELECTION;
            }
            Activity activity = inFront();
            if (activity != null) prompt.ask(activity, fingerprint(), () -> change(user, picked, false), () -> { });
            return HiddenChats.CLOSE_SELECTION;
        } catch (Throwable failure) {
            HookStatus.threw(FAMILY, "chat lock", failure);
            return id;
        }
    }

    /** Locks or unlocks [picked] for [user], read and written in one queued task so quick taps don't drop each other's chats. */
    private static void change(long user, Set<Long> picked, boolean lock) {
        boolean queued = Utils.runInOrderOnBackgroundThread(() -> {
            Set<Long> now = lockedChats(user);
            boolean saved = false;
            if (now != null) {
                Set<Long> next = new LinkedHashSet<>(now);
                if (lock) next.addAll(picked);
                else next.removeAll(picked);
                saved = lockChats(user, next);
            }
            boolean landed = saved;
            Utils.runOnMainThread(() -> {
                if (!landed) {
                    Utils.showToastLong(L10n.t("Couldn't save the chats. Try again in a moment."));
                    return;
                }
                if (!lock) {
                    for (long dialog : picked) UNLOCKED.remove(user + ":" + dialog);
                }
                Utils.showToastShort(lock ? L10n.t("Locked with your Telegram passcode.") : L10n.t("Unlocked."));
            });
        });
        if (!queued) Utils.showToastLong(L10n.t("Couldn't save the chats. Try again in a moment."));
    }

    private static Set<Long> picked(@Nullable List<?> selected) {
        Set<Long> picked = new LinkedHashSet<>();
        for (int i = 0; selected != null && i < selected.size(); i++) {
            Object chat = selected.get(i);
            if (chat instanceof Long && (Long) chat != 0) picked.add((Long) chat);
        }
        return picked;
    }

    /** Forgets every unlock and anything waiting. For tests. */
    static void forget() {
        UNLOCKED.clear();
        OPEN.clear();
        LOCK_ITEMS.clear();
        UNLOCK_ITEMS.clear();
        ended();
        front = new WeakReference<>(null);
        started = 0;
    }

    private static final class Stubs implements Telegram {
        @Override public Bundle arguments(Object chat) { return ChatLock.arguments(chat); }
        @Override public int account(Object chat) { return ChatLock.account(chat); }
        @Override public boolean present(Object chat) { return ChatLock.present(chat); }
        @Override public void close(Object chat) { ChatLock.close(chat); }
        @Override public boolean fingerprintOn() { return ChatLock.fingerprintOn(); }
    }

    // Stubs. The patch gives each one Telegram's code; until then they do nothing.

    /** {@code ((BaseFragment) chat).getArguments()}. */
    @Nullable
    public static Bundle arguments(Object chat) { return null; }

    /** {@code ((BaseFragment) chat).getCurrentAccount()}. */
    public static int account(Object chat) { return 0; }

    /** {@code LaunchActivity.getLastFragment().presentFragment((BaseFragment) chat)}, false with no screen to show it over. */
    public static boolean present(Object chat) { return false; }

    /** {@code ((BaseFragment) chat).removeSelfFromStack()}. */
    public static void close(Object chat) {}

    /** {@code SharedConfig.useFingerprintLock}. */
    public static boolean fingerprintOn() { return false; }
}
