/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import app.hushtelegram.extension.shared.Utils;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
import app.hushtelegram.extension.shared.settings.BooleanSetting;
import app.hushtelegram.extension.telegram.settings.FamilyNames;
import app.hushtelegram.extension.telegram.settings.Settings;

/**
 * Three buttons Telegram puts at the end of the message box: the gift in a private chat, the slash
 * that lists a group's bot commands, and the bell in a channel you post in. Each has its own
 * switch and is left out where Telegram decides whether it shows, so nothing else moves.
 */
public final class MessageBar {
    private MessageBar() {}

    /**
     * Asked each time the message box decides whether the gift button shows.
     *
     * @param shown not zero when Telegram would show it
     * @return whether it shows
     */
    public static boolean gift(int shown) {
        return shown != 0 && !hides(Settings.HIDE_GIFT_BUTTON, "gift button hidden");
    }

    /**
     * Asked where Telegram would show the slash button. A bot's own keyboard button takes the same
     * place and is settled before this, so it stays.
     *
     * @param menu not zero when the chat has the Menu button instead, which hides the slash anyway
     * @return whether the slash button is left out
     */
    public static boolean slash(int menu) {
        return menu == 0 && hides(Settings.HIDE_COMMANDS_BUTTON, "bot commands button hidden");
    }

    /**
     * Asked each time the message box decides whether the bell shows.
     *
     * @param shown not zero in a channel you post in
     * @return whether it shows
     */
    public static boolean bell(int shown) {
        return shown != 0 && !hides(Settings.HIDE_SILENT_BELL, "channel bell hidden");
    }

    /** Whether {@code setting}'s button goes, with HushTelegram ready and not paused. */
    private static boolean hides(BooleanSetting setting, String what) {
        HookStatus.invoked(FamilyNames.HIDE_SEND_AS);
        try {
            if (!Utils.settingsReady() || !setting.get()) return false;
            HookStatus.counted(FamilyNames.HIDE_SEND_AS, what);
            return true;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.HIDE_SEND_AS, "message box buttons", failure);
            return false;
        }
    }
}
