/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Function;

import app.hushtelegram.extension.shared.Utils;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;
import app.hushtelegram.extension.telegram.settings.FamilyNames;

/**
 * A list of chats picked for one feature on the settings page, kept by Telegram's dialog id: a
 * person's id, or minus a group's or channel's, the same on every account. The lists share one
 * preferences file of the app's own, so {@link DuressWipe} clears them together.
 */
public final class PickedChats {
    static final String PREFS = "hushtelegram_picked_chats";

    /** Chats Keep edit history always covers, whatever kinds of chat it leaves out. */
    public static final PickedChats EDITS_KEPT = new PickedChats(FamilyNames.KEEP_DELETED_MESSAGES, "edits_kept");

    /** Chats Keep edit history never covers. */
    public static final PickedChats EDITS_LEFT_OUT = new PickedChats(FamilyNames.KEEP_DELETED_MESSAGES, "edits_left_out");

    /** Chats whose edit history is never removed by age. */
    public static final PickedChats EDITS_FOREVER = new PickedChats(FamilyNames.KEEP_DELETED_MESSAGES, "edits_forever");

    static final List<PickedChats> ALL = Collections.unmodifiableList(Arrays.asList(EDITS_KEPT, EDITS_LEFT_OUT, EDITS_FOREVER));

    static Function<Context, SharedPreferences> store = context -> context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);

    private final String family;
    private final String key;

    @Nullable
    private volatile Set<Long> saved;

    private PickedChats(String family, String key) {
        this.family = family;
        this.key = key;
    }

    /** The picked chats, empty when there are none or they can't be read. */
    public Set<Long> chats() {
        Set<Long> known = saved;
        if (known != null) return known;
        Context context = Utils.getContext();
        if (context == null) return Collections.emptySet();
        try {
            Set<String> stored = store.apply(context).getStringSet(key, null);
            Set<Long> ids = new LinkedHashSet<>();
            for (String id : stored == null ? Collections.<String>emptySet() : stored) {
                try {
                    ids.add(Long.parseLong(id));
                } catch (NumberFormatException skipped) {
                    // Not one this wrote.
                }
            }
            return saved = Collections.unmodifiableSet(ids);
        } catch (RuntimeException unreadable) {
            HookStatus.threw(family, "picked chats", unreadable);
            return Collections.emptySet();
        }
    }

    public boolean contains(long dialog) {
        return dialog != 0 && chats().contains(dialog);
    }

    /**
     * Saves [ids] as the picked chats, none for an empty set. It's written before this returns, so
     * call it off the main thread.
     *
     * @return whether it was written
     */
    public boolean save(Set<Long> ids) {
        Context context = Utils.getContext();
        if (context == null) return false;
        SharedPreferences.Editor edit = store.apply(context).edit();
        Set<String> stored = new LinkedHashSet<>();
        for (long id : ids) stored.add(String.valueOf(id));
        if (stored.isEmpty()) edit.remove(key);
        else edit.putStringSet(key, stored);
        if (!edit.commit()) return false;
        saved = Collections.unmodifiableSet(new LinkedHashSet<>(ids));
        return true;
    }

    /** Forgets what was read, for a wipe or a test that changes the store under it. */
    static void forget() {
        for (PickedChats list : ALL) list.saved = null;
    }
}
