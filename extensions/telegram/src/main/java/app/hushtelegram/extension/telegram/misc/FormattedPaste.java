/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import app.hushtelegram.extension.shared.Utils;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
import app.hushtelegram.extension.telegram.settings.FamilyNames;
import app.hushtelegram.extension.telegram.settings.Settings;

/**
 * Hands Telegram's message box a pasted list, heading or table as ordinary formatted text, so it stays
 * in the box. An account that can send rich text gets Telegram's own editor for it, as before.
 */
public final class FormattedPaste {
    private FormattedPaste() {}

    /** The clipboard's HTML as the message box read it, or what to paste in its place. */
    public static String html(String html) {
        boolean rich;
        try {
            rich = richAllowed();
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.FORMATTED_PASTE, "rich editor question", failure);
            return html;
        }
        return convert(html, rich);
    }

    static String convert(String html, boolean richAllowed) {
        HookStatus.invoked(FamilyNames.FORMATTED_PASTE);
        try {
            if (richAllowed || !Utils.settingsReady() || !Settings.FORMATTED_PASTE.get()) return html;
            String free = PasteHtml.toFree(html);
            if (free != html) HookStatus.counted(FamilyNames.FORMATTED_PASTE, "formatted paste");
            return free;
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.FORMATTED_PASTE, "formatted paste", failure);
            return html;
        }
    }

    /**
     * Whether the account in front can send rich text, by the same two questions Telegram's editor asks
     * before it locks its send button. The patch fills this in. It only reads the answer.
     */
    public static boolean richAllowed() {
        return true;
    }
}
