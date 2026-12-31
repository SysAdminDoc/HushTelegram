/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.morphe.patches.telegram.misc.paste

import app.morphe.ExtensionDex
import app.morphe.PatchContexts
import app.morphe.patches.telegram.misc.localcontrols.controlHook
import org.junit.Assert.assertEquals
import org.junit.Test

/** What the patch calls and fills in, in the extension as it ships, without a Telegram build. */
class FormattedPasteHookTest {
    @Test fun `the extension has one hook and one question for the patch`() {
        val context = PatchContexts.of(ExtensionDex.classes())
        val string = "Ljava/lang/String;"
        assertEquals(FORMATTED_PASTE_HTML, context.controlHook(FORMATTED_PASTE, "html", listOf(string), string).toString())
        assertEquals("$FORMATTED_PASTE->richAllowed()Z", context.controlHook(FORMATTED_PASTE, "richAllowed", emptyList(), "Z").toString())
    }
}
