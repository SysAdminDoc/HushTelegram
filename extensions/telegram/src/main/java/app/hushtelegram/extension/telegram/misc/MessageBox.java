/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import android.view.View;
import android.view.ViewParent;
import android.widget.EditText;

import app.hushtelegram.extension.telegram.settings.FamilyNames;
import app.hushtelegram.extension.shared.diagnostics.HookStatus;

/**
 * Telegram's text editor for messages and captions, met once as it's made. The tools that watch
 * what's typed ({@link TextReplacements}) hang on it with Android's own listeners, so with their
 * switches off there's a listener that asks its switch and nothing else.
 *
 * <p>Telegram uses the same editor for a group's name, a poll's question and more. Which one this is
 * only shows once it's on screen, by what it sits in.
 */
public final class MessageBox {
    private MessageBox() {}

    /** Neither the message box nor a caption. */
    static final int OTHER = 0;
    /** The box at the bottom of a chat. */
    static final int MESSAGE = 1;
    /** The caption under a photo, video or file about to be sent. */
    static final int CAPTION = 2;

    /** How far up from the editor its message bar can be. */
    private static final int LEVELS = 8;

    /** Tells what a view around the editor is; a test swaps it. */
    interface Holders {
        int kindOf(Object parent);
    }

    static volatile Holders holders = MessageBox::holderKind;

    /** Telegram just made one of its text editors. */
    public static void made(View editor) {
        HookStatus.invoked(FamilyNames.NORMAL_PASTE);
        try {
            if (editor instanceof EditText) {
                EditText box = (EditText) editor;
                box.addTextChangedListener(new TextReplacements.Watcher(box));
            }
        } catch (Throwable failure) {
            HookStatus.threw(FamilyNames.NORMAL_PASTE, "text editor", failure);
        }
    }

    /** What [editor] is for, by the views it sits in: {@link #MESSAGE}, {@link #CAPTION} or {@link #OTHER}. */
    static int kind(View editor) {
        ViewParent parent = editor.getParent();
        for (int level = 0; parent != null && level < LEVELS; level++) {
            int kind = holders.kindOf(parent);
            if (kind != OTHER) return kind;
            parent = parent.getParent();
        }
        return OTHER;
    }

    /**
     * Whether [parent] is Telegram's message bar, one of its caption fields or neither. The patch
     * fills this in, since the caption fields' names are the app's obfuscated ones.
     */
    private static int holderKind(Object parent) {
        return OTHER;
    }
}
