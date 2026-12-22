/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import static org.junit.Assert.*;

import app.hushtelegram.extension.shared.SettingsContextRule;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
import app.hushtelegram.extension.shared.settings.BooleanSetting;
import app.hushtelegram.extension.shared.settings.HushTelegramPause;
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

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class MessageBarTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static BooleanSetting[] switches() {
        return new BooleanSetting[]{Settings.HIDE_GIFT_BUTTON, Settings.HIDE_COMMANDS_BUTTON, Settings.HIDE_SILENT_BELL};
    }

    @Before public void reset() { restore(); }
    @After public void restore() {
        PauseForTests.resume();
        for (BooleanSetting each : switches()) {
            SettingReadsForTests.mend(each);
            each.resetToDefault();
        }
        HookStatus.clear();
    }

    /** The gift, the slash and the bell as they'd show where Telegram wants all three. */
    private static String showing() {
        return (MessageBar.gift(1) ? "gift " : "") + (MessageBar.slash(0) ? "" : "slash ") + (MessageBar.bell(1) ? "bell" : "");
    }

    @Test public void offByDefaultEveryButtonShowsWhereTelegramShowsIt() {
        for (BooleanSetting each : switches()) assertFalse(each.key, each.get());
        assertEquals("gift slash bell", showing());
        assertFalse(MessageBar.gift(0));
        assertFalse(MessageBar.bell(0));
        assertTrue(String.join("\n", HookStatus.report()).contains(FamilyNames.HIDE_SEND_AS));
    }

    @Test public void eachSwitchHidesItsOwnButtonOnly() {
        Settings.HIDE_GIFT_BUTTON.save(true);
        assertEquals("slash bell", showing());
        Settings.HIDE_GIFT_BUTTON.resetToDefault();
        Settings.HIDE_COMMANDS_BUTTON.save(true);
        assertEquals("gift bell", showing());
        Settings.HIDE_COMMANDS_BUTTON.resetToDefault();
        Settings.HIDE_SILENT_BELL.save(true);
        assertEquals("gift slash ", showing());
        String report = String.join("\n", HookStatus.report());
        for (String line : new String[]{"gift button hidden", "bot commands button hidden", "channel bell hidden"}) {
            assertTrue(line + " in " + report, report.contains(line));
        }
    }

    @Test public void aButtonTelegramHidesStaysHiddenAndIsntCounted() {
        for (BooleanSetting each : switches()) each.save(true);
        assertFalse(MessageBar.gift(0));
        assertFalse(MessageBar.bell(0));
        // The chat has the Menu button, so Telegram's own check hides the slash.
        assertFalse(MessageBar.slash(1));
        assertFalse(String.join("\n", HookStatus.report()).contains("hidden"));
    }

    @Test public void pausingAnEarlyStartOrAnUnreadableSwitchKeepsTheButtons() {
        for (BooleanSetting each : switches()) each.save(true);
        assertEquals("", showing());
        for (HushTelegramPause.Reason reason : HushTelegramPause.Reason.values()) {
            if (reason == HushTelegramPause.Reason.NONE) continue;
            PauseForTests.pause(reason);
            assertEquals(reason.name(), "gift slash bell", showing());
            PauseForTests.resume();
        }
        SettingsContextRule.withoutContext(() -> assertEquals("gift slash bell", showing()));
        for (BooleanSetting each : switches()) SettingReadsForTests.breakReads(each);
        assertEquals("gift slash bell", showing());
        assertFalse(HookStatus.missing(FamilyNames.HIDE_SEND_AS).isEmpty());
    }
}
