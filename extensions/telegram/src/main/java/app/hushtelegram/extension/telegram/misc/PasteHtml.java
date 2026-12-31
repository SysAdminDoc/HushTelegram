/*
 * Copyright 2026 HushTelegram contributors
 * https://github.com/SysAdminDoc/HushTelegram
 */
package app.hushtelegram.extension.telegram.misc;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Rewrites clipboard HTML with the blocks any account can send. Telegram opens its rich editor for a
 * list, a heading, a table and the like, and takes paragraphs, quotes and code into the message box,
 * so the first kind becomes the second here, before Telegram reads it: a list its bullets or numbers,
 * a heading bold text, a table row a line. Tags are read the way Telegram's own parser reads them.
 */
final class PasteHtml {
    /** What Telegram sends only as rich text. HTML with none of these goes through as it came. */
    private static final Set<String> RICH = set("ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "hr",
            "details", "footer", "mark", "sub", "sup");
    /** Blocks a value in a table never holds, so a table with one is an email's or a page's layout. */
    private static final Set<String> HEAVY = set("ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "hr",
            "details", "pre", "blockquote");
    /** Every tag that starts a line of its own. */
    private static final Set<String> BLOCKS = set("ul", "ol", "li", "h1", "h2", "h3", "h4", "h5", "h6", "table", "hr",
            "details", "pre", "blockquote", "p", "div", "section", "article", "header", "footer", "main", "aside", "nav",
            "address", "figure", "figcaption", "dl", "dt", "dd", "caption", "thead", "tbody", "tfoot", "tr", "td", "th",
            "summary", "form", "fieldset", "html", "body");
    /** The inline formatting Telegram reads and any account can send. Other inline tags leave their text. */
    private static final Set<String> STYLES = set("b", "strong", "i", "em", "u", "s", "strike", "del", "code", "tt",
            "spoiler", "a", "animated-emoji");
    /** What a button in Telegram's own HTML can do. */
    private static final Set<String> BUTTONS = set("url", "copy", "user-profile");
    private static final Set<String> VOID = set("br", "hr", "img", "input", "meta", "link", "wbr");
    /** Their text is never shown. */
    private static final Set<String> UNSEEN = set("style", "script", "title", "template");

    private static final String BULLET = "\u2022  ";
    private static final String CHECKED = "\u2611  ";
    private static final String UNCHECKED = "\u2610  ";
    private static final String DIVIDER = "\u2014\u2014\u2014\u2014\u2014\u2014\u2014\u2014\u2014\u2014";
    private static final String AUTHOR = "\u2014 ";
    /** No-break spaces, since Telegram trims ordinary ones off a paragraph's start. */
    private static final String INDENT = "\u00A0\u00A0\u00A0\u00A0";
    private static final String CELLS = "  |  ";
    private static final String BREAK = "<br>";

    private PasteHtml() {}

    /**
     * [html] with free formatting only. The same string comes back when there's nothing rich in it, and
     * when it holds a picture, video, map or button of Telegram's own, which this would lose.
     */
    static String toFree(String html) {
        if (html == null || html.isEmpty()) return html;
        Reader reader = new Reader(html);
        reader.read();
        if (!reader.rich || reader.ownMedia) return html;
        Writer writer = new Writer();
        writer.blocks(reader.root.children, 0, false);
        writer.flush();
        return writer.out.length() == 0 ? html : writer.out.toString();
    }

    private static Set<String> set(String... tags) {
        return new HashSet<>(Arrays.asList(tags));
    }

    private static boolean space(char c) {
        return c == ' ' || c == '\n' || c == '\t' || c == '\r';
    }

    /** An element, or a run of text when it has no tag. */
    private static final class Node {
        final String tag;
        /** The text as written, or what follows the tag's name. */
        final String raw;
        final Node parent;
        final List<Node> children = new ArrayList<>();
        boolean holdsBlock;
        boolean holdsHeavy;
        private Map<String, String> attributes;

        Node(String tag, String raw, Node parent) {
            this.tag = tag;
            this.raw = raw;
            this.parent = parent;
        }

        boolean is(String name) {
            return name.equals(tag);
        }

        boolean isList() {
            return is("ul") || is("ol");
        }

        boolean isHeading() {
            return tag.length() == 2 && tag.charAt(0) == 'h' && tag.charAt(1) >= '1' && tag.charAt(1) <= '6';
        }

        boolean has(String name) {
            return attribute(name) != null;
        }

        /** The attribute's value as written, empty when it has none, or null without the attribute. */
        String attribute(String name) {
            if (attributes == null) attributes = readAttributes(raw);
            return attributes.get(name);
        }

        boolean classHas(String part) {
            String value = attribute("class");
            return value != null && value.toLowerCase(Locale.ROOT).contains(part);
        }
    }

    private static Map<String, String> readAttributes(String raw) {
        Map<String, String> found = new HashMap<>();
        int i = 0;
        int n = raw.length();
        while (i < n) {
            while (i < n && space(raw.charAt(i))) i++;
            int start = i;
            while (i < n && raw.charAt(i) != '=' && !space(raw.charAt(i))) i++;
            String name = raw.substring(start, i).toLowerCase(Locale.ROOT);
            while (i < n && space(raw.charAt(i))) i++;
            String value = "";
            if (i < n && raw.charAt(i) == '=') {
                i++;
                while (i < n && space(raw.charAt(i))) i++;
                if (i < n && (raw.charAt(i) == '"' || raw.charAt(i) == '\'')) {
                    int end = raw.indexOf(raw.charAt(i), i + 1);
                    if (end < 0) end = n;
                    value = raw.substring(i + 1, end);
                    i = Math.min(n, end + 1);
                } else {
                    start = i;
                    while (i < n && !space(raw.charAt(i))) i++;
                    value = raw.substring(start, i);
                }
            }
            if (!name.isEmpty()) found.put(name, value);
        }
        return found;
    }

    /** Builds the tree and notes what's in it. */
    private static final class Reader {
        final Node root = new Node("", "", null);
        boolean rich;
        boolean ownMedia;
        private final String html;
        private int at;
        private Node open = root;
        private int quotes;

        Reader(String html) {
            this.html = html;
        }

        void read() {
            while (at < html.length()) {
                if (html.charAt(at) != '<') {
                    text(until("<", 0));
                } else if (html.startsWith("<!--", at)) {
                    until("-->", 3);
                } else if (html.startsWith("<!", at) || html.startsWith("<?", at)) {
                    until(">", 1);
                } else if (html.startsWith("</", at)) {
                    String tag = until(">", 1).substring(2);
                    close(tag.replace(">", "").trim().toLowerCase(Locale.ROOT));
                } else {
                    int end = at + 1 < html.length() && Character.isLetter(html.charAt(at + 1)) ? tagEnd() : -1;
                    if (end < 0) {
                        text("&lt;");
                        at++;
                    } else {
                        String inner = html.substring(at + 1, end);
                        at = end + 1;
                        element(inner);
                    }
                }
            }
        }

        /** What's left up to [mark], with [more] characters of it, or all of it without the mark. */
        private String until(String mark, int more) {
            int found = html.indexOf(mark, at);
            int end = found < 0 ? html.length() : found + more;
            String read = html.substring(at, end);
            at = end;
            return read;
        }

        /** Where the tag being read ends. A bracket inside a quoted value isn't it. */
        private int tagEnd() {
            char quote = 0;
            for (int i = at + 1; i < html.length(); i++) {
                char c = html.charAt(i);
                if (quote != 0) {
                    if (c == quote) quote = 0;
                } else if (c == '"' || c == '\'') {
                    quote = c;
                } else if (c == '>') {
                    return i;
                }
            }
            return -1;
        }

        private void text(String text) {
            open.children.add(new Node(null, text, open));
        }

        private void element(String inner) {
            boolean closed = inner.endsWith("/");
            if (closed) inner = inner.substring(0, inner.length() - 1);
            int name = 0;
            while (name < inner.length() && !space(inner.charAt(name))) name++;
            String tag = inner.substring(0, name).toLowerCase(Locale.ROOT);
            if (UNSEEN.contains(tag)) {
                if (!closed) skip(tag);
                return;
            }
            Node node = new Node(tag, inner.substring(name), open);
            open.children.add(node);
            note(node);
            if (closed || VOID.contains(tag)) return;
            open = node;
            if (node.is("blockquote")) quotes++;
        }

        /** Past [tag]'s end, whatever its text holds. */
        private void skip(String tag) {
            String end = "</" + tag;
            while (at < html.length() && !html.regionMatches(true, at, end, 0, end.length())) at++;
            until(">", 1);
        }

        private void note(Node node) {
            if (RICH.contains(node.tag)
                    || node.is("blockquote") && (quotes > 0 || node.classHas("pull"))
                    || node.is("cite") && node.parent.is("blockquote")) rich = true;
            if (isOwnMedia(node)) ownMedia = true;
            // A parent that already knows told its own parents too.
            if (BLOCKS.contains(node.tag)) {
                for (Node up = node.parent; up != null && !up.holdsBlock; up = up.parent) up.holdsBlock = true;
            }
            if (HEAVY.contains(node.tag)) {
                for (Node up = node.parent; up != null && !up.holdsHeavy; up = up.parent) up.holdsHeavy = true;
            }
        }

        private void close(String tag) {
            Node node = open;
            while (node != root && !node.is(tag)) node = node.parent;
            if (node == root) return;
            for (Node inside = open; inside != node.parent; inside = inside.parent) {
                if (inside.is("blockquote")) quotes--;
            }
            open = node.parent;
        }
    }

    /** Whether Telegram wrote [node] for something it holds itself: its media go by number, not by address. */
    private static boolean isOwnMedia(Node node) {
        if (node.is("location")) return true;
        if (node.is("button")) return BUTTONS.contains(String.valueOf(node.attribute("data-type")));
        if (!node.is("img") && !node.is("video") && !node.is("audio") && !node.is("document")) return false;
        String source = node.attribute("src");
        return source != null && source.trim().matches("[1-9][0-9]{0,18}");
    }

    /** Writes the tree again, a line at a time. */
    private static final class Writer {
        final StringBuilder out = new StringBuilder();
        private final StringBuilder line = new StringBuilder();
        /** The bullet or number the next line starts with. */
        private String marker = "";
        /** Whether the next text in this list item starts under what's there. */
        private boolean under;
        private boolean quoted;

        /** [nodes] in a list [level] deep, or in none at 0. In an [item], paragraphs share its line. */
        void blocks(List<Node> nodes, int level, boolean item) {
            for (Node node : nodes) block(node, level, item);
        }

        private void block(Node node, int level, boolean item) {
            if (node.tag == null || !BLOCKS.contains(node.tag)) {
                // A page can wrap whole blocks in inline formatting. The blocks count, not the wrapper.
                if (node.holdsBlock) blocks(node.children, level, item);
                else add(inline(node));
            } else if (node.isList()) {
                flush();
                list(node, level + 1);
            } else if (node.is("li")) {
                item(node, Math.max(level, 1), BULLET);
            } else if (node.is("pre")) {
                flush();
                StringBuilder code = new StringBuilder();
                for (Node child : node.children) code(child, code);
                out.append("<pre").append(node.raw).append('>').append(code).append("</pre>");
            } else if (node.is("blockquote")) {
                quote(node, level);
            } else if (node.is("table")) {
                flush();
                if (isLayout(node)) blocks(node.children, level, false);
                else table(node);
                flush();
            } else if (node.is("hr")) {
                flush();
                add(DIVIDER);
                flush();
            } else {
                boolean heading = node.isHeading();
                if (item) under = true;
                else flush();
                if (heading) add(bold(values(node)));
                else blocks(node.children, level, item);
                if (item) under = true;
                else flush();
            }
        }

        private void list(Node list, int level) {
            int number = 1;
            String start = list.attribute("start");
            if (start != null && start.trim().matches("[0-9]{1,9}")) number = Integer.parseInt(start.trim());
            for (Node child : list.children) {
                if (child.is("li")) item(child, level, list.is("ol") ? number++ + ".  " : BULLET);
                else block(child, level, false);
            }
        }

        private void item(Node item, int level, String mark) {
            flush();
            Node box = checkbox(item);
            if (box != null) mark = box.has("checked") || box.has("data-checked") ? CHECKED : UNCHECKED;
            StringBuilder start = new StringBuilder();
            for (int i = 1; i < level; i++) start.append(INDENT);
            marker = start.append(mark).toString();
            blocks(item.children, level, true);
            flush();
            marker = "";
        }

        /** What says [item] is a task: itself in Telegram's own HTML, a checkbox inside it in a page's. */
        private static Node checkbox(Node item) {
            if (item.has("data-checkbox") || item.classHas("checkbox")) return item;
            for (Node child : item.children) {
                if (child.tag == null || child.isList()) continue;
                if (child.is("input") && "checkbox".equalsIgnoreCase(child.attribute("type"))) return child;
                Node inside = checkbox(child);
                if (inside != null) return inside;
            }
            return null;
        }

        private void quote(Node node, int level) {
            flush();
            if (quoted) {
                blocks(node.children, level, false);
                author(node);
                flush();
                return;
            }
            String open = node.has("collapsed") || node.has("data-collapsed") ? "<blockquote collapsed>" : "<blockquote>";
            Node cite = cite(node);
            if (!node.holdsBlock && cite == null) {
                add(inline(node));
                String text = take();
                if (text != null) out.append(open).append(text).append("</blockquote>");
                return;
            }
            int before = out.length();
            out.append("<blockquote>");
            int empty = out.length();
            quoted = true;
            blocks(node.children, level, false);
            author(node);
            flush();
            quoted = false;
            if (out.length() == empty) out.setLength(before);
            else out.append("</blockquote>");
        }

        private static Node cite(Node quote) {
            for (Node child : quote.children) if (child.is("cite")) return child;
            return null;
        }

        private void author(Node quote) {
            Node cite = cite(quote);
            if (cite == null) return;
            String name = values(cite);
            if (name.isEmpty()) return;
            flush();
            add(AUTHOR + name);
        }

        /** Whether a cell of [table] holds whole blocks, as a page or an email laid out in tables does. */
        private static boolean isLayout(Node table) {
            for (Node child : table.children) {
                if (child.is("td") || child.is("th") ? child.holdsHeavy : child.tag != null && isLayout(child)) return true;
            }
            return false;
        }

        private void table(Node node) {
            for (Node child : node.children) {
                if (child.is("tr")) {
                    StringBuilder row = new StringBuilder();
                    boolean any = false;
                    boolean first = true;
                    for (Node cell : child.children) {
                        if (!cell.is("td") && !cell.is("th")) continue;
                        String value = values(cell);
                        any |= !value.isEmpty();
                        if (!first) row.append(CELLS);
                        first = false;
                        row.append(cell.is("th") ? bold(value) : value);
                    }
                    if (any) add(row.toString());
                    flush();
                } else if (child.is("caption")) {
                    add(values(child));
                    flush();
                } else if (child.tag != null) {
                    table(child);
                }
            }
        }

        private static String bold(String text) {
            return text.isEmpty() ? text : "<b>" + text + "</b>";
        }

        /** Everything in [node] on one line, as a heading, a cell or a name has it. */
        private static String values(Node node) {
            StringBuilder text = new StringBuilder();
            for (Node child : node.children) {
                String value = child.tag != null && child.holdsBlock || child.tag != null && BLOCKS.contains(child.tag)
                        ? " " + values(child) + " " : inline(child);
                text.append(value);
            }
            return trim(text.toString().replace(BREAK, " "));
        }

        private static String inline(Node node) {
            StringBuilder text = new StringBuilder();
            inline(node, text);
            return text.toString();
        }

        private static void inline(Node node, StringBuilder text) {
            if (node.tag == null) {
                collapse(node.raw, text);
                return;
            }
            if (node.is("br")) {
                text.append(BREAK);
                return;
            }
            // Its author gets a line of their own.
            if (node.is("cite") && node.parent.is("blockquote")) return;
            boolean style = STYLES.contains(node.tag);
            int before = text.length();
            if (style) {
                text.append('<').append(node.tag);
                if (node.is("a") || node.is("animated-emoji")) text.append(node.raw);
                text.append('>');
            }
            int empty = text.length();
            for (Node child : node.children) inline(child, text);
            if (!style) return;
            if (text.length() == empty) text.setLength(before);
            else text.append("</").append(node.tag).append('>');
        }

        /** A line break in the source is a space on the page. Runs of spaces alone stay, as Telegram keeps them. */
        private static void collapse(String raw, StringBuilder text) {
            for (int i = 0; i < raw.length(); ) {
                if (!space(raw.charAt(i))) {
                    text.append(raw.charAt(i++));
                    continue;
                }
                int end = i;
                boolean only = true;
                while (end < raw.length() && space(raw.charAt(end))) only &= raw.charAt(end++) == ' ';
                text.append(only ? raw.substring(i, end) : " ");
                i = end;
            }
        }

        /** Code as it was, without the colors a page gives it. */
        private static void code(Node node, StringBuilder text) {
            if (node.tag == null) {
                text.append(node.raw);
                return;
            }
            if (node.is("br")) {
                text.append(BREAK);
                return;
            }
            boolean block = BLOCKS.contains(node.tag);
            if (block && text.length() > 0 && text.charAt(text.length() - 1) != '\n') text.append('\n');
            for (Node child : node.children) code(child, text);
        }

        private void add(String text) {
            if (under && !trim(text).isEmpty()) {
                if (!trim(line.toString()).isEmpty()) line.append(BREAK);
                under = false;
            }
            line.append(text);
        }

        /** The line so far without what's blank at its ends, or null when it's all blank. */
        private String take() {
            String text = trim(line.toString());
            line.setLength(0);
            under = false;
            return text.isEmpty() ? null : text;
        }

        /** Ends the line. A blank one stays when a break asked for it, and a marker waits for its text. */
        void flush() {
            boolean blank = marker.isEmpty() && line.indexOf(BREAK) >= 0;
            String text = take();
            if (text == null && !blank) return;
            out.append("<p>").append(marker).append(text == null ? "" : text).append("</p>");
            marker = "";
        }

        private static String trim(String text) {
            int from = 0;
            int to = text.length();
            while (true) {
                if (from < to && space(text.charAt(from))) from++;
                else if (from < to && space(text.charAt(to - 1))) to--;
                else if (to - from >= BREAK.length() && text.startsWith(BREAK, from)) from += BREAK.length();
                else if (to - from >= BREAK.length() && text.startsWith(BREAK, to - BREAK.length())) to -= BREAK.length();
                else return text.substring(from, to);
            }
        }
    }
}
