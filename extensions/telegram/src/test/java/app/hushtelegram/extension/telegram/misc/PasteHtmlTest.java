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

    /** A news card or a search result is a link around whole blocks. */
    @Test
    public void aLinkAroundBlocksStaysOnEach() {
        free("<p><b>News</b></p><p><a href=\"https://e.x/1\"><b>One</b></a></p><p><a href=\"https://e.x/1\">more</a></p>",
                "<h2>News</h2><a href=\"https://e.x/1\"><h3>One</h3><p>more</p></a>");
        free("<p>\u2022  <a href=\"https://e.x/1\">a</a></p>", "<ul><li><a href=\"https://e.x/1\"><div>a</div></a></li></ul>");
        free("<p>1  |  <a href=\"https://e.x/1\">a</a></p>",
                "<table><tr><td>1</td><td><a href=\"https://e.x/1\"><div>a</div></a></td></tr></table>");
    }

    @Test
    public void aSpoilerAroundBlocksStaysCovered() {
        free("<p><b>T</b></p><p><spoiler>a</spoiler></p>", "<h1>T</h1><spoiler><p>a</p></spoiler>");
    }

    /** Google Docs wraps a document in a bold tag that says it isn't bold. */
    @Test
    public void aBoldTagThatSaysNormalIsNotBold() {
        free("<p><b>T</b></p><p>a</p>", "<b style=\"font-weight:normal;\"><h1>T</h1><p>a</p></b>");
        free("<p><b>T</b></p><p>a</p>", "<h1>T</h1><p><b style=\"font-weight: 400\">a</b></p>");
    }

    @Test
    public void anEmailInATableKeepsItsParagraphs() {
        free("<p>Hi Ana,</p><p>First.</p><p>Second.</p>",
                "<table><tr><td><table><tr><td><p>Hi Ana,</p><p>First.</p><p>Second.</p></td></tr></table></td></tr></table>");
        free("<p>Hi Ana,<br><br>It shipped.</p>", "<table><tr><td>Hi Ana,<br><br>It shipped.</td></tr></table>");
        free("<p>Hi Ana,</p><p>First.</p>", "<table><tr><td></td><td><p>Hi Ana,</p><p>First.</p></td><td></td></tr></table>");
        free("<p>Hi Ana,</p><p>First.</p>", "<table><tr><td>&nbsp;</td><td><p>Hi Ana,</p><p>First.</p></td><td>\u00A0</td></tr></table>");
    }

    /** A cell in Google Docs holds a paragraph, and one in a comparison can hold a list. */
    @Test
    public void aTableStaysALineARowWhateverItsCellsHold() {
        free("<p>1  |  2</p>", "<table><tr><td><p>1</p></td><td><p>2</p></td></tr></table>");
        free("<p><b>Plan</b>  |  <b>Includes</b></p><p>Basic  |  Mail, Chat</p><p>Pro  |  All</p>",
                "<table><tr><th>Plan</th><th>Includes</th></tr><tr><td>Basic</td><td><ul><li>Mail</li><li>Chat</li></ul></td></tr>"
                        + "<tr><td>Pro</td><td>All</td></tr></table>");
    }

    @Test
    public void anItemThatStartsWithCodeKeepsItsNumber() {
        free("<p>1.  a</p><p>2.</p><pre>npm i</pre><p>b</p>", "<ol><li><p>a</p></li><li><pre>npm i</pre><p>b</p></li></ol>");
        free("<blockquote>1.  a</blockquote>", "<ol><li><blockquote>a</blockquote></li></ol>");
    }

    /** Chrome ends many copies with a break of its own. */
    @Test
    public void noBlankLineIsAddedAtTheEnds() {
        free("<p>\u2022  a</p>", "<br><ul><li>a</li></ul><br class=\"Apple-interchange-newline\">");
    }

    @Test
    public void noSpaceIsLeftNextToABreak() {
        free("<p>\u2022  one<br>two</p>", "<ul><li>one\n<br>\ntwo</li></ul>");
    }

    @Test
    public void aCheckboxSaysItsOwnState() {
        free("<p>\u2611  a</p>", "<ul><li class=\"checkbox\"><input type=\"checkbox\" checked>a</li></ul>");
        free("<p>\u2611  a</p><p>\u2610  b</p>",
                "<ul><li role=\"checkbox\" aria-checked=\"true\">a</li><li role=\"checkbox\" aria-checked=\"false\">b</li></ul>");
        free("<p>\u2611  a</p>", "<ul><li data-checkbox data-checked>a</li></ul>");
    }

    /** Telegram's own button says what it does, not only what kind it is. */
    @Test
    public void aCopyButtonOnAPageIsNotTelegrams() {
        free("<p>\u2022  a</p><p>Copy</p>", "<ul><li>a</li></ul><button data-type=\"copy\">Copy</button>");
    }

    @Test(timeout = 5000)
    public void aTagThatNeverEndsIsTextAndQuick() {
        free("<p>\u2022  a &lt;b c</p>", "<ul><li>a <b c");
        StringBuilder broken = new StringBuilder("<ul><li>a</li></ul>");
        for (int i = 0; i < 100_000; i++) broken.append("<a \"' ");
        PasteHtml.toFree(broken.toString());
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
                "<button data-type=\"url\" data-url=\"https://e.x\">b</button>", "<button data-type=\"copy\" data-copy-text=\"c\">b</button>",
                "<button data-type=\"user-profile\" data-user-id=\"5\">b</button>"}) {
            String html = "<ul><li>a</li></ul>" + own;
            assertSame(own, html, PasteHtml.toFree(html));
        }
    }
}
