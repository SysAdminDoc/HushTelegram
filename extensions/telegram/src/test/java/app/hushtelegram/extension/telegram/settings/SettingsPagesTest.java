/*
 * Forked from https://github.com/SysAdminDoc/HushThreads at b23e5e6 (GPL-3.0),
 * modified for HushTelegram (Telegram), 2026.
 *
 * Copyright 2026 HushThreads contributors
 * https://github.com/SysAdminDoc/HushThreads
 *
 * The cases follow HushThreads' SettingsNavigationTest for the settings look it took from HushGram
 * (https://github.com/SysAdminDoc/HushGram, GPL-3.0): the header, About your account with Got it,
 * the chips under a page's search, Reset to defaults with Undo, and If your account gets suspended.
 */
package app.hushtelegram.extension.telegram.settings;

import static org.junit.Assert.*;

import android.app.Activity;
import android.content.Intent;
import android.preference.Preference;
import android.preference.SwitchPreference;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.TextView;

import java.util.EnumSet;
import java.util.Map;
import java.util.TreeMap;

import app.hushtelegram.extension.shared.L10n;
import app.hushtelegram.extension.shared.SettingsContextRule;
import app.hushtelegram.extension.shared.settings.BaseSettings;
import app.hushtelegram.extension.shared.settings.PauseForTests;
import app.hushtelegram.extension.shared.settings.Setting;
import app.hushtelegram.extension.shared.settings.preference.AbstractPreferenceFragment;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.shadows.ShadowLooper;
import org.robolectric.shadows.ShadowToast;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, qualifiers = "w390dp-h844dp-night-xhdpi")
@SuppressWarnings("deprecation")
public class SettingsPagesTest {
    @Rule public final SettingsContextRule settings = new SettingsContextRule();

    /**
     * The main page with nothing paused or waiting: five group names over thirteen categories and
     * Changed switches, then Report a problem, the list and grid views, Export and Import, If your
     * account gets suspended and Support HushTelegram.
     */
    private static final int HOME_ROWS = 26;

    private ActivityController<Activity> controller;
    private SettingsDialog dialog;
    private HushTelegramPreferenceFragment page;

    @Before public void open() {
        PatchFamily.inBuildForTests = EnumSet.allOf(PatchFamily.class);
        PauseForTests.resume();
        controller = Robolectric.buildActivity(Activity.class).setup().visible();
        dialog = SettingsL10nTest.show(controller.get());
        page = page(dialog);
    }

    @After public void close() {
        controller.close();
        PatchFamily.inBuildForTests = null;
        SettingsNavigation.RISK_NOTICE_DISMISSED.resetToDefault();
        Settings.HIDE_ADS.resetToDefault();
        BaseSettings.DEBUG.resetToDefault();
        AbstractPreferenceFragment.restartPending.clear();
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).checkActivities(false);
        PauseForTests.resume();
    }

    /** The main page opens under the app's logo, name and versions, which a category page leaves out. */
    @Test public void theHeaderNamesTheAppAndItsVersionsOnTheMainPageOnly() {
        View header = dialog.getView().findViewWithTag(SettingsHeader.ROW);
        assertNotNull("no header", header);
        assertEquals(View.VISIBLE, header.getVisibility());
        TextView name = header.findViewWithTag(SettingsHeader.NAME);
        assertEquals("HushTelegram", name.getText().toString());
        TextView version = header.findViewWithTag(SettingsHeader.VERSION);
        assertTrue(version.getText().toString(), version.getText().toString().startsWith("Version "));
        assertTrue(version.getText().toString(), version.getText().toString().contains(" for Telegram "));
        ImageView logo = header.findViewWithTag(SettingsHeader.ICON);
        assertNotNull("no logo", logo.getDrawable());
        page.navigation.navigate("Privacy");
        assertEquals("the header showed on a category page", View.GONE, header.getVisibility());
        page.navigation.navigate("");
        assertEquals(View.VISIBLE, header.getVisibility());
    }

    /**
     * About your account sits under the header on the main page only, says no bans have been seen
     * and what the red ! means, and its Got it takes it away for good.
     */
    @Test public void theRiskNoticeStaysOnTheMainPageUntilGotIt() {
        View notice = dialog.getView().findViewWithTag(SettingsDialog.RISK_NOTICE);
        assertNotNull("no About your account notice", notice);
        assertEquals(View.VISIBLE, notice.getVisibility());
        assertTrue(allText(notice).contains("About your account"));
        assertTrue(allText(notice).contains("So far we haven't seen any reports of Telegram accounts being banned"));
        assertTrue(allText(notice).contains("red !"));
        page.navigation.navigate("Privacy");
        assertEquals("the notice showed on a category page", View.GONE, notice.getVisibility());
        page.navigation.navigate("");
        assertEquals(View.VISIBLE, notice.getVisibility());

        TextView gotIt = dialog.getView().findViewWithTag(SettingsDialog.RISK_GOT_IT);
        assertEquals("Got it", gotIt.getText().toString());
        assertEquals(android.widget.Button.class.getName(), String.valueOf(gotIt.createAccessibilityNodeInfo().getClassName()));
        assertTrue(gotIt.performClick());
        assertEquals(View.GONE, notice.getVisibility());
        assertTrue(SettingsNavigation.RISK_NOTICE_DISMISSED.get());
        assertEquals("Got it changed the list", HOME_ROWS, list().getCount());
        recreate();
        assertEquals(View.GONE, dialog.getView().findViewWithTag(SettingsDialog.RISK_NOTICE).getVisibility());
        page.navigation.navigate("Links");
        page.navigation.navigate("");
        assertEquals(View.GONE, dialog.getView().findViewWithTag(SettingsDialog.RISK_NOTICE).getVisibility());
    }

    /**
     * If your account gets suspended opens where it is: four steps and a link to Telegram's help
     * page, which a tap opens in a browser. A screen reader hears whether it's open, and can open
     * or fold it.
     */
    @Test public void ifYourAccountGetsSuspendedOpensInPlace() {
        Map<String, Object> before = savedValues();
        assertEquals(HOME_ROWS, list().getCount());
        Preference suspended = (Preference) list().getItemAtPosition(position(SettingsNavigation.SUSPENDED));
        assertEquals("What to do and how to appeal", String.valueOf(suspended.getSummary()));
        assertFalse(contains(SettingsNavigation.SUSPENDED_HELP));
        tap(SettingsNavigation.SUSPENDED);
        assertTrue(page.navigation.suspendedOpen());
        assertEquals("", page.navigation.route());
        assertEquals(HOME_ROWS + 5, list().getCount());
        int at = position(SettingsNavigation.SUSPENDED);
        assertTrue(String.valueOf(((Preference) list().getItemAtPosition(at + 1)).getSummary()).contains("@SpamBot"));
        assertEquals("When you're back in, you can turn off the switches marked with a red ! to play it safe.",
                String.valueOf(((Preference) list().getItemAtPosition(at + 4)).getSummary()));
        assertEquals(at + 5, position(SettingsNavigation.SUSPENDED_HELP));
        assertFalse("a step takes a tap", list().getAdapter().isEnabled(at + 1));
        assertEquals("Support HushTelegram stays last", HushTelegramPreferenceFragment.SUPPORT,
                ((Preference) list().getItemAtPosition(list().getCount() - 1)).getKey());

        tap(SettingsNavigation.SUSPENDED_HELP);
        Intent started = org.robolectric.Shadows.shadowOf(controller.get().getApplication()).getNextStartedActivity();
        assertNotNull("nothing opened", started);
        assertEquals(Intent.ACTION_VIEW, started.getAction());
        assertEquals("https://telegram.org/faq_spam", started.getDataString());
        assertTrue(started.hasCategory(Intent.CATEGORY_BROWSABLE));
        assertTrue((started.getFlags() & Intent.FLAG_ACTIVITY_NEW_TASK) != 0);
        org.robolectric.Shadows.shadowOf(org.robolectric.RuntimeEnvironment.getApplication()).checkActivities(true);
        tap(SettingsNavigation.SUSPENDED_HELP);
        assertEquals("Can't open the link. Go to " + L10n.isolate("telegram.org/faq_spam") + ".",
                ShadowToast.getTextOfLatestToast());
        assertFalse(controller.get().isFinishing());

        layout(dialog.getView());
        list().setSelection(position(SettingsNavigation.SUSPENDED));
        layout(dialog.getView());
        View row = visibleRow(SettingsNavigation.SUSPENDED);
        AccessibilityNodeInfo open = row.createAccessibilityNodeInfo();
        assertEquals(android.widget.Button.class.getName(), String.valueOf(open.getClassName()));
        assertEquals("Expanded", String.valueOf(open.getStateDescription()));
        assertTrue(open.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_COLLAPSE));
        assertFalse(open.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND));
        assertNotNull("the help link wears no chevron",
                visibleRow(SettingsNavigation.SUSPENDED_HELP).findViewWithTag(ScreenColors.CHEVRON));
        assertTrue(row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_COLLAPSE, null));
        assertFalse(page.navigation.suspendedOpen());
        assertEquals(HOME_ROWS, list().getCount());
        layout(dialog.getView());
        AccessibilityNodeInfo folded = visibleRow(SettingsNavigation.SUSPENDED).createAccessibilityNodeInfo();
        assertEquals("Collapsed", String.valueOf(folded.getStateDescription()));
        assertTrue(folded.getActionList().contains(AccessibilityNodeInfo.AccessibilityAction.ACTION_EXPAND));
        assertEquals(before, savedValues());
    }

    /**
     * Under a category page's search, a chip per category goes straight to another one, the open
     * one outlined. The main page and search results have none, and a link to a setting opens the
     * page it's on.
     */
    @Test public void theChipsAndSettingLinksGoStraightToAnotherPage() {
        Map<String, Object> before = savedValues();
        View strip = dialog.getView().findViewWithTag(CategoryStrip.TAG);
        assertNotNull("no chip strip", strip);
        assertEquals(View.GONE, strip.getVisibility());
        page.navigation.navigate("Privacy");
        assertEquals(View.VISIBLE, strip.getVisibility());
        assertEquals("Privacy", ((CategoryStrip) strip).shown());
        int chips = 0;
        for (Preference section : page.sections()) {
            String id = String.valueOf(section.getTitle());
            if ("Settings backup".equals(id)) continue;
            chips++;
            assertNotNull("no chip for " + id, strip.findViewWithTag(CategoryStrip.CHIP + id));
        }
        assertEquals(13, chips);
        assertTrue(strip.findViewWithTag(CategoryStrip.CHIP + "Links").performClick());
        ShadowLooper.idleMainLooper();
        assertEquals("Links", page.navigation.route());
        assertEquals("Links", ((CategoryStrip) strip).shown());
        assertEquals(SettingsNavigation.PAGE_PREFIX + "Links", ((Preference) list().getItemAtPosition(0)).getKey());
        assertFalse(contains(Settings.HIDE_ADS.key));

        findSearch(dialog.getView()).setText("Hide ads");
        ShadowLooper.idleMainLooper();
        assertEquals("chips over search results", View.GONE, strip.getVisibility());
        assertTrue(page.navigation.back());
        assertEquals(View.VISIBLE, strip.getVisibility());

        assertTrue(page.navigation.open(page.findPreference(Settings.HIDE_ADS.key)));
        assertEquals("Ads", page.navigation.route());
        assertEquals("Ads", ((CategoryStrip) strip).shown());
        // Back goes to the main page, not through the pages opened on the way.
        assertTrue(page.navigation.back());
        assertEquals("", page.navigation.route());
        assertEquals(View.GONE, strip.getVisibility());
        assertFalse(page.navigation.back());
        assertEquals(before, savedValues());
    }

    /**
     * A link at the foot of the categories opens its page at its top, name first, with the main
     * page's header out of the way. Back comes back to the link where the main page was.
     */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE)
    public void aLinkLowOnTheMainPageOpensItsPageAtTheTop() {
        HeaderColumn column = (HeaderColumn) ((ViewGroup) dialog.getView()).getChildAt(0);
        layout(dialog.getView());
        list().setSelection(position("section_About"));
        layout(dialog.getView());
        int was = list().getFirstVisiblePosition();
        assertTrue("the main page didn't scroll", was > 0);
        tap("section_About");
        layout(dialog.getView());
        assertEquals("About", page.navigation.route());
        assertEquals(0, list().getFirstVisiblePosition());
        assertTrue(list().getItemAtPosition(0) instanceof SettingsNavigation.Hero);
        assertEquals(0, column.getScrollY());
        TextView name = list().getChildAt(0).findViewWithTag(PageHero.NAME);
        assertEquals("About", name.getText().toString());
        assertTrue(name.isAccessibilityHeading());

        assertTrue(page.navigation.back());
        layout(dialog.getView());
        assertEquals(was, list().getFirstVisiblePosition());
    }

    /**
     * Reset to defaults puts the page's switches back the way they started, through their rows,
     * and Undo under the page brings back what they were. A page already at its defaults says so,
     * the tool pages have no Reset, and Pause and Debug logging are never reset.
     */
    @Test public void resetToDefaultsPutsThePageBackWithUndo() {
        page.navigation.navigate("Ads");
        ShadowToast.reset();
        tap(SettingsNavigation.RESET);
        assertEquals("This page is already at its defaults.", ShadowToast.getTextOfLatestToast());
        assertFalse(dialog.undoShown());

        tap(Settings.HIDE_ADS.key);
        assertFalse(Settings.HIDE_ADS.savedValue());
        tap(SettingsNavigation.RESET);
        assertTrue("Reset left Hide ads off", Settings.HIDE_ADS.savedValue());
        assertTrue(((SwitchPreference) page.findPreference(Settings.HIDE_ADS.key)).isChecked());
        assertTrue(dialog.undoShown());
        View bar = dialog.getView().findViewWithTag(SettingsDialog.UNDO_BAR);
        assertTrue(allText(bar).contains("This page is back to its defaults."));
        TextView undo = bar.findViewWithTag(SettingsDialog.UNDO_ACTION);
        assertEquals("Undo", undo.getText().toString());
        assertEquals(android.widget.Button.class.getName(), String.valueOf(undo.createAccessibilityNodeInfo().getClassName()));
        assertTrue(undo.performClick());
        ShadowLooper.idleMainLooper();
        assertFalse("Undo didn't bring Hide ads back off", Settings.HIDE_ADS.savedValue());
        assertEquals("Settings restored.", ShadowToast.getTextOfLatestToast());
        assertFalse(dialog.undoShown());

        // Undo goes by itself after a while, and when the page changes.
        tap(SettingsNavigation.RESET);
        assertTrue(dialog.undoShown());
        ShadowLooper.idleMainLooper(SettingsDialog.UNDO_SHOWN_MS + 1000, java.util.concurrent.TimeUnit.MILLISECONDS);
        assertFalse("Undo stayed", dialog.undoShown());
        tap(Settings.HIDE_ADS.key);
        tap(SettingsNavigation.RESET);
        assertTrue(dialog.undoShown());
        page.navigation.navigate("");
        assertFalse("Undo followed to another page", dialog.undoShown());
        assertTrue(Settings.HIDE_ADS.savedValue());

        assertFalse(HushTelegramPreferenceFragment.resettable(page.findPreference(BaseSettings.PAUSED.key)));
        assertFalse(HushTelegramPreferenceFragment.resettable(page.findPreference(BaseSettings.DEBUG.key)));
        assertTrue(HushTelegramPreferenceFragment.resettable(page.findPreference(Settings.HIDE_ADS.key)));
        for (String tools : new String[]{"Pause", "Diagnostics", "About"}) {
            page.navigation.navigate(tools);
            assertFalse(tools + " has Reset to defaults", contains(SettingsNavigation.RESET));
        }
    }

    private static String allText(View view) {
        StringBuilder text = new StringBuilder();
        if (view instanceof TextView) text.append(((TextView) view).getText()).append('\n');
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) text.append(allText(group.getChildAt(i)));
        }
        return text.toString();
    }

    private static void layout(View root) {
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, 1688);
        ShadowLooper.idleMainLooper();
        root.measure(View.MeasureSpec.makeMeasureSpec(780, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1688, View.MeasureSpec.EXACTLY));
        root.layout(0, 0, 780, 1688);
    }

    private void recreate() {
        controller.recreate();
        ShadowLooper.idleMainLooper();
        dialog = (SettingsDialog) controller.get().getFragmentManager().findFragmentByTag("hushtelegram_settings");
        assertNotNull(dialog);
        page = page(dialog);
    }

    private View visibleRow(String key) {
        int at = position(key);
        assertTrue("no row " + key, at >= 0);
        View row = list().getChildAt(at - list().getFirstVisiblePosition());
        assertNotNull(key + " isn't on screen", row);
        return row;
    }

    private static HushTelegramPreferenceFragment page(SettingsDialog dialog) {
        return (HushTelegramPreferenceFragment) dialog.getChildFragmentManager().findFragmentById(SettingsDialog.CONTAINER_ID);
    }

    private ListView list() { return dialog.getView().findViewById(android.R.id.list); }

    private boolean contains(String key) {
        return position(key) >= 0;
    }

    private int position(String key) {
        for (int i = 0; i < list().getCount(); i++) {
            if (key.equals(((Preference) list().getItemAtPosition(i)).getKey())) return i;
        }
        return -1;
    }

    private void tap(String key) {
        int at = position(key);
        assertTrue("No visible row " + key, at >= 0);
        View row = list().getAdapter().getView(at, null, list());
        assertTrue(list().performItemClick(row, at, list().getAdapter().getItemId(at)));
        ShadowLooper.idleMainLooper();
    }

    private static EditText findSearch(View view) {
        if (view instanceof EditText) return (EditText) view;
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                EditText found = findSearch(group.getChildAt(i));
                if (found != null) return found;
            }
        }
        return null;
    }

    private static Map<String, Object> savedValues() {
        Map<String, Object> values = new TreeMap<>();
        for (Setting<?> setting : Setting.allLoadedSettings()) values.put(setting.key, setting.savedValue());
        return values;
    }
}
