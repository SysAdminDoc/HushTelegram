/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertSame;

import org.junit.Test;

/** What rich clipboard HTML turns into: only blocks Telegram takes into its normal message box. */
public class PasteHtmlTest {
    /** A sublevel's indent. Telegram trims ordinary spaces off a paragraph and leaves these. */
    private static final String S = "\u00A0\u00A0\u00A0\u00A0";

    private static void free(String expected, String html) {
        assertEquals(expected, PasteHtml.toFree(html));
    }

    @Test
    public void bulletsKeepBold() {
        free("<p>\u2022  <strong>A:</strong> b</p><p>\u2022  c</p>",
                "<meta charset=\"utf-8\"><ul><li><strong>A:</strong> b</li><li>c</li></ul>");
    }

    @Test
    public void numbersStartWhereTheListDoes() {
        free("<p>3.  a</p><p>" + S + "\u2022  b</p><p>4.  c</p>",
                "<ol start=\"3\"><li>a<ul><li>b</li></ul></li><li>c</li></ol>");
    }

    @Test
    public void checkboxes() {
        free("<p>\u2611  a</p><p>\u2610  b</p>",
                "<ul><li><input type=\"checkbox\" checked> a</li><li data-checkbox>b</li></ul>");
    }

    @Test
    public void headingsTurnBold() {
        free("<p><b>T</b></p><p>x</p>", "<h2>T</h2><p>x</p>");
    }

    @Test
    public void tableRowsBecomeLines() {
        free("<p><b>H</b>  |  <b>I</b></p><p>1  |  2</p>",
                "<table><tr><th>H</th><th>I</th></tr><tr><td>1</td><td>2</td></tr></table>");
    }

    @Test
    public void dividerIsALine() {
        free("<p>a</p><p>\u2014\u2014\u2014\u2014\u2014\u2014\u2014\u2014\u2014\u2014</p><p>b</p>", "<p>a</p><hr><p>b</p>");
    }

    @Test
    public void quoteKeepsItsListAndAuthor() {
        free("<blockquote><p>a</p><p>\u2022  b</p><p>\u2014 C</p></blockquote>",
                "<blockquote><p>a</p><ul><li>b</li></ul><cite>C</cite></blockquote>");
    }

    @Test
    public void nestedQuotesBecomeOne() {
        free("<blockquote><p>a</p><p>b</p></blockquote>",
                "<blockquote><p>a</p><blockquote><p>b</p></blockquote></blockquote>");
    }

    @Test
    public void markSubAndSupKeepTheirText() {
        free("<p>x2 y</p>", "<p>x<sup>2</sup> <mark>y</mark></p>");
    }

    @Test
    public void codeKeepsItsSpaces() {
        free("<p><b>T</b></p><pre language=\"java\">a\n  b</pre>",
                "<h1>T</h1><pre language=\"java\">a\n  b</pre>");
    }

    @Test
    public void wrappersAreSeenThrough() {
        free("<p>\u2022  a</p>", "<b style=\"font-weight:normal\"><div><ul><li>a</li></ul></div></b>");
    }

    @Test
    public void entitiesAndLinksPassThrough() {
        free("<p>\u2022  a &lt;b&gt; <a href=\"https://e.x/?a=1&amp;b=2\">c</a></p>",
                "<ul><li>a &lt;b&gt; <a href=\"https://e.x/?a=1&amp;b=2\">c</a></li></ul>");
    }

    @Test
    public void sourceLineBreaksAreSpaces() {
        free("<p>\u2022  a b</p>", "<ul>\n  <li>\n    a\n    b\n  </li>\n</ul>");
    }

    @Test
    public void paragraphsInOneItemStayInIt() {
        free("<p>\u2022  a<br>b</p>", "<ul><li><p>a</p><p>b</p></li></ul>");
    }

    /** Google Docs puts a sublist beside its item, not inside it. */
    @Test
    public void aSublistBesideItsItemIsStillUnderIt() {
        free("<p>1.  a</p><p>" + S + "\u2022  b</p><p>2.  c</p>",
                "<ol><li>a</li><ul><li>b</li></ul><li>c</li></ol>");
    }

    /** An email is laid out in tables, whose cells hold whole blocks and not values. */
    @Test
    public void aLayoutTableIsReadAsItsBlocks() {
        free("<p>a</p><p>\u2022  b</p>", "<table><tr><td><p>a</p><ul><li>b</li></ul></td></tr></table>");
    }

    @Test
    public void blankLinesStay() {
        free("<p><b>T</b></p><p></p><p>a</p>", "<h1>T</h1><p><br></p><p>a</p>");
    }

    @Test
    public void styleSheetsAreNotText() {
        free("<p>\u2022  a</p>", "<style>li > p { color: red }</style><ul><li>a</li></ul>");
    }

    @Test
    public void aSimpleQuoteKeepsBeingCollapsed() {
        free("<p><b>T</b></p><blockquote collapsed>a<br>b</blockquote>", "<h1>T</h1><blockquote collapsed>a<br>b</blockquote>");
    }

    @Test
    public void aLoneAngleBracketIsText() {
        free("<p>\u2022  1 &lt; 2</p>", "<ul><li>1 < 2</li></ul>");
    }

    @Test
    public void webPicturesAreLeftOut() {
        free("<p>\u2022  a</p>", "<ul><li>a</li></ul><img src=\"https://e.x/a.png\">");
    }

    @Test
    public void aPagesOwnButtonIsText() {
        free("<p>\u2022  a</p><p>Copy</p>", "<ul><li>a</li></ul><button data-type=\"primary\">Copy</button>");
    }

    @Test
    public void plainHtmlIsUntouched() {
        String html = "<p><b>a</b></p>";
        assertSame(html, PasteHtml.toFree(html));
    }

    @Test
    public void telegramMediaIsUntouched() {
        for (String own : new String[] {"<img src=\"123\" />", "<video src=\"123\" />", "<audio src=\"123\" />",
                "<document src=\"123\" />", "<location lat=\"1\" long=\"2\" />",
                "<button data-type=\"url\" data-url=\"https://e.x\">b</button>"}) {
            String html = "<ul><li>a</li></ul>" + own;
            assertSame(own, html, PasteHtml.toFree(html));
        }
    }
}
