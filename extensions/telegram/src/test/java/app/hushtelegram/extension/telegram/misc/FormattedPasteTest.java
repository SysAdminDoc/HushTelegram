/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;
import static org.junit.Assert.assertTrue;

import app.hushtelegram.extension.shared.SettingsContextRule;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
import app.hushtelegram.extension.shared.settings.PauseForTests;
import app.hushtelegram.extension.shared.settings.SettingReadsForTests;
import app.hushtelegram.extension.telegram.settings.FamilyNames;
import app.hushtelegram.extension.telegram.settings.Settings;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

/** When a paste is rewritten, and that nothing about it can stop one. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class FormattedPasteTest {
    private static final String LIST = "<ul><li>a</li></ul>";

    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    @Before public void reset() { restore(); }
    @After public void restore() {
        PauseForTests.resume();
        SettingReadsForTests.mend(Settings.FORMATTED_PASTE);
        Settings.FORMATTED_PASTE.resetToDefault();
        HookStatus.clear();
    }

    private static String report() {
        return String.join("\n", HookStatus.report());
    }

    @Test public void offByDefault() {
        assertFalse(Settings.FORMATTED_PASTE.get());
        assertSame(LIST, FormattedPaste.convert(LIST, false));
        assertTrue("the hook still says it ran", report().contains(FamilyNames.FORMATTED_PASTE));
    }

    @Test public void convertsWhenOnAndNotAllowed() {
        Settings.FORMATTED_PASTE.save(true);
        assertEquals("<p>\u2022  a</p>", FormattedPaste.convert(LIST, false));
        assertTrue(report().contains("formatted paste"));
    }

    @Test public void leavesPremiumAlone() {
        Settings.FORMATTED_PASTE.save(true);
        assertSame(LIST, FormattedPaste.convert(LIST, true));
    }

    /** Without the patch's answer the account counts as one that has the rich editor. */
    @Test public void anUnpatchedAppIsLeftAlone() {
        Settings.FORMATTED_PASTE.save(true);
        assertSame(LIST, FormattedPaste.html(LIST));
    }

    @Test public void nullAndEmptyComeBack() {
        Settings.FORMATTED_PASTE.save(true);
        assertNull(FormattedPaste.convert(null, false));
        assertEquals("", FormattedPaste.convert("", false));
    }

    @Test public void hopelessNestingComesBackAsItWas() {
        Settings.FORMATTED_PASTE.save(true);
        StringBuilder deep = new StringBuilder();
        for (int i = 0; i < 200_000; i++) deep.append("<ul>");
        String html = deep.toString();
        assertSame(html, FormattedPaste.convert(html, false));
    }

    @Test public void aBrokenSwitchLeavesThePasteAsItWas() {
        SettingReadsForTests.breakReads(Settings.FORMATTED_PASTE);
        assertSame(LIST, FormattedPaste.convert(LIST, false));
    }
}
