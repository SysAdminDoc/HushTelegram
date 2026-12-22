/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import static org.junit.Assert.*;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.os.Looper;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.TextView;
import app.hushtelegram.extension.shared.L10nTablesForTests;
import app.hushtelegram.extension.shared.SettingsContextRule;
import app.hushtelegram.extension.shared.Utils;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
import app.hushtelegram.extension.shared.settings.HushTelegramPause;
import app.hushtelegram.extension.shared.settings.PauseForTests;
import app.hushtelegram.extension.telegram.settings.PatchFamily;
import app.hushtelegram.extension.telegram.settings.PatchFamilyForTests;
import app.hushtelegram.extension.telegram.settings.Settings;
import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;
import org.robolectric.shadows.ShadowDialog;
import org.robolectric.shadows.ShadowToast;

/** Ask assistant (#133): where it's offered, what it sends and when, and what the sheet does with the answer. */
@RunWith(RobolectricTestRunner.class)
@Config(sdk = 30, shadows = {AssistantTest.Menu.class, AssistantTest.Selection.class, AssistantTest.Box.class},
        instrumentedPackages = "app.hushtelegram.extension.telegram.misc")
public class AssistantTest {
    @Rule public final SettingsContextRule settingsContext = new SettingsContextRule();

    private static final String KEY = "sk-chat-77aa10";
    private static final long SELF = 1L, ANN = 2L, CHAT = -100500L, SECRET = 0x4000000000000005L;

    static final class Message {
        final int id;
        final int date;
        final long sender;
        final String text;
        long dialog = CHAT;

        Message(int id, int date, long sender, String text) {
            this.id = id;
            this.date = date;
            this.sender = sender;
            this.text = text;
        }
    }

    @Implements(value = MessageMenu.class, isInAndroidSdk = false)
    public static class Menu {
        static Activity activity;
        static Object selected;
        static boolean canSend = true;

        @Implementation protected static Object selected(Object chat) { return selected; }
        @Implementation protected static Activity activity(Object chat) { return activity; }
        @Implementation protected static int id(Object message) { return ((Message) message).id; }
        @Implementation protected static int date(Object message) { return ((Message) message).date; }
        @Implementation protected static long sender(Object message) { return ((Message) message).sender; }
        @Implementation protected static long dialog(Object message) { return ((Message) message).dialog; }
        @Implementation protected static String text(Object message) { return ((Message) message).text; }
        @Implementation protected static long selfId(int account) { return SELF; }
        @Implementation protected static String title(int account, long dialog) { return dialog == ANN ? "Ann Lee" : null; }
        @Implementation protected static boolean secret(long dialog) { return dialog == SECRET; }
        @Implementation protected static boolean canSend(Object message) { return canSend; }
    }

    @Implements(value = SelectBetween.class, isInAndroidSdk = false)
    public static class Selection {
        static SparseArray<Object>[] selected;
        @Implementation protected static SparseArray<Object>[] selected(Object chat) { return selected; }
    }

    /** The chat's message box. */
    @Implements(value = Assistant.class, isInAndroidSdk = false)
    public static class Box {
        static CharSequence text;
        static boolean there = true;
        @Implementation protected static CharSequence boxText(Object chat) { return text; }
        @Implementation protected static boolean fillBox(Object chat, CharSequence filled) {
            if (there) text = filled;
            return there;
        }
        @Implementation protected static int icon() { return 0x7f010019; }
    }

    private final Object chat = new Object();
    private ActivityController<Activity> controller;
    private LocalServiceForTests service;
    private Executor work;

    @Before public void setUp() throws Exception {
        work = Assistant.work;
        reset();
        PatchFamilyForTests.installed(PatchFamily.Capability.ASSISTANT);
        Settings.MESSAGE_MENU_ASSISTANT.save(true);
        controller = Robolectric.buildActivity(Activity.class).setup();
        Menu.activity = controller.get();
    }

    @After public void tearDown() throws Exception {
        if (service != null) service.close();
        settle();
        reset();
        if (controller != null) controller.pause().stop().destroy();
    }

    private void reset() {
        Assistant.work = work;
        PauseForTests.resume();
        Settings.MESSAGE_MENU_ASSISTANT.resetToDefault();
        PatchFamilyForTests.resetCapabilities();
        Menu.activity = null;
        Menu.selected = null;
        Menu.canSend = true;
        Selection.selected = null;
        Box.text = null;
        Box.there = true;
        new File(RuntimeEnvironment.getApplication().getNoBackupFilesDir(), AssistantStore.FILE).delete();
        AssistantStore.forgetForTests();
        HookStatus.clear();
        ShadowToast.reset();
        ShadowDialog.reset();
    }

    private static void settle() throws Exception {
        for (int round = 0; round < 3; round++) {
            Utils.awaitBackgroundTasksForTests();
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200));
        }
    }

    /** A service that answers [words], with the request made on the test's own thread. */
    private void serviceSaying(String words) throws Exception {
        service((request, out) -> {
            out.write(LocalServiceForTests.streaming());
            out.write(LocalServiceForTests.piece(words));
            out.write(LocalServiceForTests.end());
        });
        Assistant.work = Runnable::run;
    }

    private void service(LocalServiceForTests.Answers answers) throws Exception {
        service = new LocalServiceForTests(answers);
        assertTrue(AssistantStore.saveService(-1, new AssistantStore.Service("Home box", service.address(), "model-1", KEY)));
    }

    private static List<Object> offered(Object message) {
        List<Object> options = new ArrayList<>(Collections.singletonList(MessageMenu.DETAILS));
        MessageMenuTools.offer(new Object(), message, new ArrayList<>(Collections.singletonList(0)),
                new ArrayList<>(Collections.singletonList("Message details")), options, true);
        return options;
    }

    @SuppressWarnings("unchecked")
    private static void select(Message... messages) {
        SparseArray<Object> side = new SparseArray<>();
        for (Message message : messages) side.put(message.id, message);
        Selection.selected = new SparseArray[]{side, new SparseArray<>()};
    }

    private static String report() {
        return String.join("\n", HookStatus.report());
    }

    private static List<String> buttons(View view) {
        List<String> found = new ArrayList<>();
        if (view instanceof Button) found.add(((Button) view).getText().toString());
        if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) found.addAll(buttons(((ViewGroup) view).getChildAt(i)));
        }
        return found;
    }

    private static Button button(View view, String text) {
        if (view instanceof Button && text.contentEquals(((Button) view).getText())) return (Button) view;
        if (view instanceof ViewGroup) {
            for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) {
                Button found = button(((ViewGroup) view).getChildAt(i), text);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Taps the item for [message], then [prompt] in the list. */
    private Dialog ask(Message message, String prompt) throws Exception {
        MessageMenuTools.choose(Menu.activity, chat, message, MessageMenuTools.ASSISTANT);
        settle();
        return pick(prompt);
    }

    private static Dialog pick(String prompt) throws Exception {
        Dialog list = ShadowDialog.getLatestDialog();
        assertNotNull("the prompts are listed", list);
        Button row = button(list.getWindow().getDecorView(), prompt);
        assertNotNull(prompt + " in " + buttons(list.getWindow().getDecorView()), row);
        row.performClick();
        settle();
        Dialog sheet = ShadowDialog.getLatestDialog();
        assertNotSame(list, sheet);
        assertTrue(sheet instanceof AlertDialog);
        return sheet;
    }

    private static TextView part(Dialog sheet, String tag) {
        TextView part = sheet.getWindow().getDecorView().findViewWithTag("hushtelegram_assistant_" + tag);
        assertNotNull(tag, part);
        return part;
    }

    private static boolean shows(Dialog sheet, String tag) {
        for (View view = part(sheet, tag); ; view = (View) view.getParent()) {
            if (view.getVisibility() != View.VISIBLE) return false;
            if (!(view.getParent() instanceof View)) return true;
        }
    }

    private static void assertActions(Dialog sheet, String... tags) {
        List<String> shown = new ArrayList<>();
        for (String tag : new String[]{"send", "retry", "draft", "copy"}) if (shows(sheet, tag)) shown.add(tag);
        assertEquals(Arrays.asList(tags), shown);
    }

    @Test public void theMenuOffersItOnWordsOutsideSecretChatsOnly() {
        Message words = new Message(1, 10, ANN, "Hello");
        assertTrue(offered(words).contains(MessageMenuTools.ASSISTANT));
        assertFalse("nothing to ask about", offered(new Message(2, 10, ANN, " ")).contains(MessageMenuTools.ASSISTANT));
        assertFalse(offered(new Message(3, 10, ANN, null)).contains(MessageMenuTools.ASSISTANT));
        Message secret = new Message(4, 10, ANN, "Hello");
        secret.dialog = SECRET;
        assertFalse(offered(secret).contains(MessageMenuTools.ASSISTANT));

        Settings.MESSAGE_MENU_ASSISTANT.save(false);
        assertFalse("off", offered(words).contains(MessageMenuTools.ASSISTANT));
        Settings.MESSAGE_MENU_ASSISTANT.save(true);
        PauseForTests.pause(HushTelegramPause.Reason.CRASH_LOOP);
        assertFalse("paused", offered(words).contains(MessageMenuTools.ASSISTANT));
        PauseForTests.resume();
        PatchFamilyForTests.resetCapabilities();
        assertFalse("the patch couldn't write the stubs", offered(words).contains(MessageMenuTools.ASSISTANT));
    }

    @Test public void theSwitchStartsOff() {
        assertFalse(Settings.MESSAGE_MENU_ASSISTANT.defaultValue);
    }

    @Test public void withNoServiceItSaysWhereToAddOneAndAsksNothing() throws Exception {
        boolean[] worked = {false};
        Assistant.work = task -> worked[0] = true;
        MessageMenuTools.choose(Menu.activity, chat, new Message(1, 10, ANN, "Hello"), MessageMenuTools.ASSISTANT);
        settle();
        assertEquals("Add an assistant service in settings first", ShadowToast.getTextOfLatestToast());
        assertNull(ShadowDialog.getLatestDialog());
        assertFalse(worked[0]);
    }

    @Test(timeout = 60_000) public void theFirstTimeItSaysWhereTheTextGoesAndWaitsForSend() throws Exception {
        serviceSaying("It's a greeting.");
        MessageMenuTools.choose(Menu.activity, chat, new Message(1, 10, ANN, "Hello"), MessageMenuTools.ASSISTANT);
        settle();
        assertEquals(Arrays.asList("Summarize", "Explain", "Fact-check"),
                buttons(ShadowDialog.getLatestDialog().getWindow().getDecorView()).subList(0, 3));
        Dialog sheet = pick("Explain");
        assertEquals("Explain", part(sheet, "title").getText().toString());
        String notice = part(sheet, "text").getText().toString();
        assertTrue(notice, notice.contains("leaves this phone") && notice.contains("127.0.0.1"));
        assertActions(sheet, "send");
        assertEquals("nothing went out yet", 0, service.seen.size());

        part(sheet, "send").performClick();
        settle();
        assertEquals(1, service.seen.size());
        JSONArray sent = new JSONObject(service.seen.get(0).body).getJSONArray("messages");
        assertTrue(sent.getJSONObject(0).getString("content").endsWith("Explain what these messages mean in plain words, including any slang, jargon or references."));
        assertEquals("one message goes without its sender", "Hello", sent.getJSONObject(1).getString("content"));
        assertEquals("It's a greeting.", part(sheet, "text").getText().toString());
        assertTrue(part(sheet, "from").getText().toString().contains("Home box"));
        assertFalse("nothing left to say", shows(sheet, "status"));
        assertActions(sheet, "draft", "copy");
        sheet.dismiss();

        Dialog next = ask(new Message(2, 11, ANN, "Bye"), "Summarize");
        assertEquals("told once per address, so this one asked at once", 2, service.seen.size());
        assertActions(next, "draft", "copy");
        assertTrue(report(), report().contains("assistant answered"));
        assertFalse(report(), report().contains(KEY) || report().contains("127.0.0.1") || report().contains("Hello") || report().contains("greeting"));
    }

    @Test(timeout = 60_000) public void closingTheNoticeSendsNothing() throws Exception {
        serviceSaying("No.");
        Dialog sheet = ask(new Message(1, 10, ANN, "Hello"), "Explain");
        sheet.cancel();
        settle();
        assertEquals(0, service.seen.size());
        sheet = ask(new Message(1, 10, ANN, "Hello"), "Explain");
        assertActions(sheet, "send");
    }

    @Test(timeout = 60_000) public void aSelectionGoesOldestFirstWithWhoWroteEach() throws Exception {
        serviceSaying("They'll meet.");
        AssistantStore.markTold(AssistantStore.service());
        select(new Message(9, 30, ANN, "At five?"), new Message(7, 10, SELF, " When? "), new Message(8, 20, ANN, null), new Message(11, 30, 77L, "Fine"));
        assertEquals("the bar leaves selection", SelectionScreenshot.BACK, SelectBetween.clicked(chat, Assistant.SELECTION_ITEM));
        settle();
        pick("Summarize");
        assertEquals("Me: When?\n\nAnn Lee: At five?\n\nFine",
                new JSONObject(service.seen.get(0).body).getJSONArray("messages").getJSONObject(1).getString("content"));
    }

    @Test public void aSelectionThatCantBeAskedAboutStaysSelected() throws Exception {
        assertTrue(AssistantStore.saveService(-1, new AssistantStore.Service("", "https://ai.example.com", "m", KEY)));
        Message secret = new Message(2, 10, ANN, "Hello");
        secret.dialog = SECRET;
        Message[][] picked = {{new Message(1, 10, ANN, null)}, {secret}, {new Message(1, 10, ANN, "a".repeat(40_000)), new Message(2, 10, ANN, "b".repeat(40_000))}};
        String[] said = {"There's no text in that", "Not in secret chats", "That's too much text. Select fewer messages."};
        for (int i = 0; i < picked.length; i++) {
            select(picked[i]);
            assertEquals(said[i], SelectBetween.TAKEN, SelectBetween.clicked(chat, Assistant.SELECTION_ITEM));
            settle();
            assertEquals(said[i], ShadowToast.getTextOfLatestToast());
            assertNull(ShadowDialog.getLatestDialog());
        }
        Settings.MESSAGE_MENU_ASSISTANT.save(false);
        select(new Message(1, 10, ANN, "Hello"));
        assertEquals(SelectBetween.TAKEN, SelectBetween.clicked(chat, Assistant.SELECTION_ITEM));
        settle();
        assertNull("switched off since the bar opened", ShadowDialog.getLatestDialog());
    }

    @Test(timeout = 60_000) public void theAnswerWaitsInTheMessageBoxUnderWhatWasTyped() throws Exception {
        serviceSaying("Two points.");
        AssistantStore.markTold(AssistantStore.service());
        Dialog sheet = ask(new Message(1, 10, ANN, "Hello"), "Summarize");
        part(sheet, "draft").performClick();
        assertEquals("Two points.", Box.text.toString());
        assertFalse("the box is what's next", sheet.isShowing());

        Box.text = "Look:";
        sheet = ask(new Message(1, 10, ANN, "Hello"), "Summarize");
        part(sheet, "draft").performClick();
        assertEquals("Look:\n\nTwo points.", Box.text.toString());

        Box.there = false;
        sheet = ask(new Message(1, 10, ANN, "Hello"), "Summarize");
        part(sheet, "draft").performClick();
        settle();
        assertTrue("the answer isn't lost with the box", sheet.isShowing());
        assertEquals("Couldn't complete that action. Try again.", ShadowToast.getTextOfLatestToast());
    }

    @Test(timeout = 60_000) public void aChatThatTakesNoMessagesOnlyOffersCopy() throws Exception {
        serviceSaying("Two points.");
        AssistantStore.markTold(AssistantStore.service());
        Menu.canSend = false;
        Dialog sheet = ask(new Message(1, 10, ANN, "Hello"), "Summarize");
        assertActions(sheet, "copy");
        part(sheet, "copy").performClick();
        settle();
        ClipboardManager clipboard = (ClipboardManager) Menu.activity.getSystemService(Context.CLIPBOARD_SERVICE);
        assertEquals("Two points.", clipboard.getPrimaryClip().getItemAt(0).getText().toString());
        assertEquals("Text copied", ShadowToast.getTextOfLatestToast());
        assertTrue("copying leaves it open", sheet.isShowing());
    }

    @Test(timeout = 60_000) public void aRefusalSaysWhyAndRetryAsksAgain() throws Exception {
        boolean[] works = {false};
        service((request, out) -> out.write(works[0]
                ? LocalServiceForTests.answer("200 OK", "application/json", "{\"choices\":[{\"message\":{\"content\":\"Now it works\"},\"finish_reason\":\"stop\"}]}")
                : LocalServiceForTests.answer("401 Unauthorized", "application/json", "{\"error\":{\"message\":\"bad key " + KEY + "\"}}")));
        Assistant.work = Runnable::run;
        AssistantStore.markTold(AssistantStore.service());
        Dialog sheet = ask(new Message(1, 10, ANN, "Hello"), "Summarize");
        assertEquals("Your AI service didn't accept the key", part(sheet, "status").getText().toString());
        assertActions(sheet, "retry");
        assertTrue(report(), report().contains("assistant KEY_REFUSED 401"));
        assertFalse(report(), report().contains(KEY));
        works[0] = true;
        part(sheet, "retry").performClick();
        settle();
        assertEquals("Now it works", part(sheet, "text").getText().toString());
        assertActions(sheet, "draft", "copy");
    }

    @Test(timeout = 60_000) public void closingTheSheetEndsTheRequest() throws Exception {
        CountDownLatch first = new CountDownLatch(1), hold = new CountDownLatch(1), ended = new CountDownLatch(1);
        service((request, out) -> {
            out.write(LocalServiceForTests.streaming());
            out.write(LocalServiceForTests.piece("Some of it"));
            out.flush();
            first.countDown();
            try {
                hold.await();
            } catch (InterruptedException stopped) {
                Thread.currentThread().interrupt();
            }
        });
        Assistant.work = task -> new Thread(() -> {
            task.run();
            ended.countDown();
        }).start();
        AssistantStore.markTold(AssistantStore.service());
        Dialog sheet = ask(new Message(1, 10, ANN, "Hello"), "Summarize");
        assertTrue(first.await(10, TimeUnit.SECONDS));
        for (int i = 0; i < 100 && !"Some of it".contentEquals(part(sheet, "text").getText()); i++) {
            Thread.sleep(20);
            settle();
        }
        assertEquals("it shows while the rest is coming", "Some of it", part(sheet, "text").getText().toString());
        assertEquals("Loading...", part(sheet, "status").getText().toString());
        assertActions(sheet);
        sheet.cancel();
        settle();
        assertTrue("the connection closed with the sheet", ended.await(10, TimeUnit.SECONDS));
        settle();
        assertEquals("nothing is shown after", "Loading...", part(sheet, "status").getText().toString());
        assertFalse(report(), report().contains("assistant answer cut short") || report().contains("UNREACHABLE"));
        hold.countDown();
    }

    @Test(timeout = 60_000) public void aSheetOverAProtectedChatCantBeScreenshottedEither() throws Exception {
        serviceSaying("Two points.");
        AssistantStore.markTold(AssistantStore.service());
        Dialog open = ask(new Message(1, 10, ANN, "Hello"), "Summarize");
        assertEquals(0, open.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
        open.dismiss();
        Menu.activity.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        Dialog guarded = ask(new Message(1, 10, ANN, "Hello"), "Summarize");
        assertNotEquals(0, guarded.getWindow().getAttributes().flags & WindowManager.LayoutParams.FLAG_SECURE);
    }

    @Test public void everyToastFitsTwoShortLinesInEveryLanguage() {
        for (String toast : new String[]{"There's no text in that", "That's too much text. Select fewer messages.", "Not in secret chats",
                "Add an assistant service in settings first", "Text copied", "Removed.", "Saved.", "Couldn't save that. Try again.",
                "Couldn't copy that. Try again.", "Couldn't complete that action. Try again."}) {
            assertFitsATwoLineToast("en", toast);
            for (String language : new String[]{"bg", "de", "es", "in", "it", "pt-rbr", "ru", "tr", "zh-hans"}) {
                String row = L10nTablesForTests.of(language).get(toast);
                assertNotNull(language + ": " + toast, row);
                assertFitsATwoLineToast(language, row);
            }
        }
    }

    /**
     * A toast line holds about 34 characters on a small phone; 28 leaves room for wider letters.
     * Chinese breaks between letters, each about as wide as two Latin ones.
     */
    private static void assertFitsATwoLineToast(String language, String text) {
        if (language.equals("zh-hans")) {
            int width = 0;
            for (int i = 0; i < text.length(); i++) width += text.charAt(i) >= 0x2E80 ? 2 : 1;
            assertTrue(language + ": " + text, width <= 56);
            return;
        }
        List<String> lines = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (line.length() > 0 && line.length() + 1 + word.length() > 28) {
                lines.add(line.toString());
                line.setLength(0);
            }
            if (line.length() > 0) line.append(' ');
            line.append(word);
        }
        if (line.length() > 0) lines.add(line.toString());
        assertTrue(language + ": " + text, lines.size() <= 2);
        for (String each : lines) assertTrue(language + ": " + each, each.length() <= 28);
    }
}
