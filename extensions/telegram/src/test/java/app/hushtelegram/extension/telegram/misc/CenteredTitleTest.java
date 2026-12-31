/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.graphics.drawable.ColorDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.ImageSpan;
import android.view.View;
import android.widget.FrameLayout;

import app.hushtelegram.extension.shared.SettingsContextRule;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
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
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

/**
 * Centered titles: where a title line's text goes in the top bar, and when the whole bar stays as
 * Telegram laid it out. The numbers are a 1080 pixel wide bar with a back arrow 216 pixels wide at
 * one end and 180 pixels of buttons at the other, the room Telegram's layout leaves between them.
 */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30)
public class CenteredTitleTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final int BAR = 1080;
    /** Telegram's name in Arabic letters, shorter than the wordmark drawn over it. */
    private static final String ARABIC_NAME = new String(new char[] {(char) 0x062a, (char) 0x064a, (char) 0x0644,
            (char) 0x064a, (char) 0x062c, (char) 0x0631, (char) 0x0627, (char) 0x0645});

    @Before public void reset() {
        restore();
    }

    @After public void restore() {
        PauseForTests.resume();
        SettingReadsForTests.mend(Settings.CENTERED_TITLES);
        Settings.CENTERED_TITLES.resetToDefault();
        HookStatus.clear();
    }

    @Test public void textThatFitsItsRoomStartsWhereItsMiddleMeetsTheBarsMiddle() {
        assertEquals(390, CenteredTitle.centeredStart(BAR, 216, 900, 300));
        // Exactly as wide as the room left on the back arrow's side: it still fits.
        assertEquals(216, CenteredTitle.centeredStart(BAR, 216, 900, 648));
        // A pixel wider runs under the back arrow.
        assertEquals(CenteredTitle.NO_ROOM, CenteredTitle.centeredStart(BAR, 216, 900, 650));
        // Room that ends short of the middle's far edge, as under the buttons, refuses too.
        assertEquals(CenteredTitle.NO_ROOM, CenteredTitle.centeredStart(BAR, 216, 600, 300));
        // Nothing to place, no bar or no room.
        assertEquals(CenteredTitle.NO_ROOM, CenteredTitle.centeredStart(BAR, 216, 900, 0));
        assertEquals(CenteredTitle.NO_ROOM, CenteredTitle.centeredStart(0, 216, 900, 300));
        assertEquals(CenteredTitle.NO_ROOM, CenteredTitle.centeredStart(BAR, 900, 216, 300));
    }

    @Test public void aBarTheOtherWayRoundCentersTheSameText() {
        // Buttons on the left, the back arrow on the right: the room is the mirror image.
        int start = CenteredTitle.centeredStart(BAR, 180, 864, 300);
        assertEquals(390, start);
        assertEquals(BAR / 2, start + 300 / 2);
        assertEquals(CenteredTitle.NO_ROOM, CenteredTitle.centeredStart(BAR, 180, 864, 650));
    }

    @Test public void titleAndSubtitleMoveToTheMiddleKeepingTheirFarEdge() {
        View title = line(216, 900, 0);
        View subtitle = line(216, 900, 0);
        assertTrue(CenteredTitle.center(BAR, new View[] {title, null, subtitle}, new float[] {300f, 0f, 199.2f}));
        assertEquals(390, title.getLeft());
        assertEquals(900, title.getRight());
        assertEquals(440, subtitle.getLeft());
        assertEquals(BAR / 2, title.getLeft() + 300 / 2);
    }

    @Test public void inARightToLeftBarTheTitleStaysCentered() {
        FrameLayout bar = new FrameLayout(RuntimeEnvironment.getApplication());
        bar.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        View title = line(180, 864, 0);
        title.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        bar.addView(title);
        title.layout(180, 0, 864, 100);
        assertTrue(CenteredTitle.center(BAR, new View[] {title, null, null}, new float[] {300f, 0f, 0f}));
        assertEquals(BAR / 2, title.getLeft() + 150);
        assertEquals(864, title.getRight());
    }

    @Test public void paddingStaysOutsideTheText() {
        View title = line(206, 900, 10);
        assertTrue(CenteredTitle.center(BAR, new View[] {title, null, null}, new float[] {300f, 0f, 0f}));
        // The text, past the padding, starts at 390.
        assertEquals(390, title.getLeft() + title.getPaddingLeft());
    }

    @Test public void aLineThatWontFitLeavesEveryLineWhereTelegramPutIt() {
        View title = line(216, 900, 0);
        View subtitle = line(216, 900, 0);
        assertFalse(CenteredTitle.center(BAR, new View[] {title, null, subtitle}, new float[] {300f, 0f, 700f}));
        assertEquals(216, title.getLeft());
        assertEquals(216, subtitle.getLeft());
    }

    @Test public void hiddenAndEmptyLinesNeitherMoveNorHoldTheOthersBack() {
        View title = line(216, 900, 0);
        View gone = line(216, 900, 0);
        gone.setVisibility(View.GONE);
        View empty = line(216, 900, 0);
        assertTrue(CenteredTitle.center(BAR, new View[] {title, gone, empty}, new float[] {300f, 900f, 0f}));
        assertEquals(390, title.getLeft());
        assertEquals(216, gone.getLeft());
        assertEquals(216, empty.getLeft());
        // With nothing to move, nothing moved.
        assertFalse(CenteredTitle.center(BAR, new View[] {null, gone, empty}, new float[] {0f, 900f, 0f}));
    }

    /**
     * The chat list's bar draws Telegram's wordmark, a picture spanned over the app name in whatever
     * language, so the wordmark is what gets centered, not the name under it. Measured by its name it
     * sat 7 dp left of the middle in English and about 4 dp right of it in Arabic (device pass,
     * 2026-12-31). A title of plain text keeps its own width.
     */
    @Test public void theChatListsWordmarkIsCenteredByThePictureNotTheNameUnderIt() {
        TextPaint paint = new TextPaint();
        paint.setTextSize(54);
        ColorDrawable mark = new ColorDrawable();
        mark.setBounds(0, 5, 235, 60);
        int side = 40;
        for (String name : new String[] {"Telegram", ARABIC_NAME}) {
            SpannableStringBuilder title = new SpannableStringBuilder(name);
            title.setSpan(new ImageSpan(mark), 0, title.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            // getExactWidth: the name's letters plus the side drawables.
            float exact = paint.measureText(name) + side;
            assertEquals(name, 235 + side, CenteredTitle.drawnWidth(exact, title, paint), 0.5f);
            View line = line(216, 900, 0);
            assertTrue(CenteredTitle.center(BAR, new View[] {line, null, null},
                    new float[] {CenteredTitle.drawnWidth(exact, title, paint), 0f, 0f}));
            assertEquals(name + ": the wordmark's middle on the bar's", BAR / 2, line.getLeft() + (235 + side) / 2, 1);
        }
        // With an emoji after the wordmark, the picture and the emoji's own letters.
        SpannableStringBuilder decorated = new SpannableStringBuilder("Telegram" + (char) 0xa0 + "ab");
        decorated.setSpan(new ImageSpan(mark), 0, 8, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        float exact = paint.measureText(decorated.toString());
        assertEquals(235 + paint.measureText(decorated, 8, decorated.length()),
                CenteredTitle.drawnWidth(exact, decorated, paint), 0.5f);
        // Plain text, or nothing to read it with, keeps getExactWidth's answer.
        assertEquals(300f, CenteredTitle.drawnWidth(300f, "Archived chats", paint), 0f);
        assertEquals(300f, CenteredTitle.drawnWidth(300f, null, paint), 0f);
        assertEquals(300f, CenteredTitle.drawnWidth(300f, decorated, null), 0f);
    }

    @Test public void offByDefaultTheBarIsLeftAlone() {
        assertFalse(Settings.CENTERED_TITLES.get());
        assertFalse(CenteredTitle.on());
        Settings.CENTERED_TITLES.save(true);
        assertTrue(CenteredTitle.on());
        // An unpatched build's stubs answer nothing, so the hook touches nothing and never throws.
        CenteredTitle.layOut(null);
        CenteredTitle.layOut(new FrameLayout(RuntimeEnvironment.getApplication()));
        assertFalse(String.join("\n", HookStatus.report()).contains("centered"));
    }

    @Test public void pausedHushTelegramAndAnUnreadableSwitchLeaveTelegramsLayout() {
        Settings.CENTERED_TITLES.save(true);
        for (HushTelegramPause.Reason reason : HushTelegramPause.Reason.values()) {
            if (reason == HushTelegramPause.Reason.NONE) continue;
            PauseForTests.pause(reason);
            assertFalse(reason.name(), CenteredTitle.on());
            PauseForTests.resume();
        }
        SettingReadsForTests.breakReads(Settings.CENTERED_TITLES);
        assertFalse(CenteredTitle.on());
        assertTrue(String.join("\n", HookStatus.report()).contains(FamilyNames.HOLIDAY_LOOK));
    }

    /** A title line laid out from [left] to [right] by Telegram, with [padding] on each side. */
    private static View line(int left, int right, int padding) {
        View view = new View(RuntimeEnvironment.getApplication());
        view.setPadding(padding, 0, padding, 0);
        view.layout(left, 0, right, 100);
        return view;
    }
}
