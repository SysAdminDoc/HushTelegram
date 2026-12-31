/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

/** Pastes for an account without the rich editor, since the unpatched app says every account has it. */
public final class FormattedPasteForTests {
    private FormattedPasteForTests() {}

    public static boolean converts(String html) {
        return FormattedPaste.convert(html, false) != html;
    }
}
