package io.github.demchaav.markdown.parser;

import com.vladsch.flexmark.ext.emoji.EmojiExtension;
import com.vladsch.flexmark.ext.footnotes.FootnoteExtension;
import com.vladsch.flexmark.ext.gfm.strikethrough.StrikethroughExtension;
import com.vladsch.flexmark.ext.gfm.tasklist.TaskListExtension;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.ext.typographic.TypographicExtension;
import com.vladsch.flexmark.ext.yaml.front.matter.YamlFrontMatterExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.vladsch.flexmark.util.misc.Extension;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Parses Markdown text into a Flexmark AST.
 *
 * <p>This is the only place in the library that touches Flexmark. The configured
 * {@link Parser} enables CommonMark plus the GFM extensions for tables, task lists,
 * strikethrough and footnotes, and the extensions for emoji shortcodes and YAML front
 * matter — plus, optionally, typographic smart punctuation. Bare addresses (a URL, a
 * {@code www.} address, an e-mail address) are linked after parsing by the library's own
 * step, which keeps an HTML entity next to or inside an address (flexmark's autolink
 * extension could drop it). A single parser instance is reused across calls; Flexmark's
 * {@code parse} is safe to call concurrently once the parser is built.</p>
 *
 * <p>Front matter is a YAML block at the very start of the text (blank lines may come
 * before it): a {@code ---} line, then lines up to a closing {@code ---} or {@code ...} line,
 * where the first line that is neither blank nor a YAML comment ({@code #}) is a key line: a
 * key as YAML reads it (plain, or in single or double quotes), a colon, then a space, a tab or
 * the line's end. After it, every line that does not start with a space (block text, nested
 * values and list items may follow indented) is blank, a comment, a key line, a {@code -} list
 * item under a key line with no value (a list at the key's own indent), or starts with a
 * {@code ]} or <code>&#125;</code> while a {@code [} or <code>&#123;</code> above is still open
 * (the brackets are counted, quoted ones too). A closing line that comes before any other line
 * (only blank or comment lines between) closes front matter too. Text that starts with a
 * {@code ---} line and does not go on that way (no closing line; a first line such as
 * {@code http://x}, {@code 12:30}, {@code - item}, {@code {a: 1}} or a sentence without a colon;
 * or, further down, a line such as a sentence, a {@code -} item under a key line with a value,
 * a line that starts with a tab, or the unindented rest of a quoted value or of a {@code [} or
 * <code>&#123;</code> list) is read as Markdown: the same text is parsed without the
 * front-matter extension, so nothing in it is hidden, and the tree's offsets and line numbers
 * are those of the text.</p>
 */
public final class FlexmarkMarkdownParser {

    /** Flexmark's own opening line of front matter (a line here holds no line end). */
    private static final Pattern OPENING = Pattern.compile("-{3}(\\s.*)?");
    /** Flexmark's own closing line of front matter. */
    private static final Pattern CLOSING = Pattern.compile("(-{3}|\\.{3})(\\s.*)?");
    /** A {@code -} list item: a dash, then a space, a tab or the line's end. Used with {@code lookingAt}. */
    private static final Pattern ITEM = Pattern.compile("-(?:[ \\t]|$)");
    /**
     * A plain key and its colon. A plain key is YAML's plain scalar: it starts with no indicator
     * ({@code - ? :} only when more than white space follows), and holds a colon only before a
     * character that is not white space, a {@code #} only after one, and white space inside it
     * or before the colon. Every loop is possessive and takes a whole run at a time:
     * {@code java.util.regex} recurses once per turn of a group, so a long line would otherwise
     * overflow the stack; nothing a loop gives back could match.
     */
    private static final String PLAIN_KEY = "(?:[^\\s\\-?:,\\[\\]{}#&*!|>'\"%@`]|[-?:](?=\\S))"
            + "(?:[^\\s:#]++|:(?=\\S)|(?<=\\S)#|[ \\t]++(?=[^\\s#:]))*+[ \\t]*:";
    /** A key in double or single quotes and its colon. */
    private static final String QUOTED_KEY = "(?:\"(?:[^\"\\\\]++|\\\\.)*+\"|'(?:[^']++|'')*+')[ \\t]*:";
    /**
     * A YAML key line: a key, then a colon and a space, a tab or the line's end. A quoted key
     * may be followed by its colon and anything, as in JSON.
     */
    private static final Pattern KEY = Pattern.compile(
            " *(?:" + PLAIN_KEY + "(?:[ \\t].*)?|" + QUOTED_KEY + ".*)");
    /**
     * A key line with no value on it: after the colon only white space, at most an anchor and a
     * tag ({@code &a}, {@code !!seq}) and a comment. Its value, a {@code -} list among them, may
     * follow on the next lines.
     */
    private static final Pattern NO_VALUE = Pattern.compile(" *(?:" + PLAIN_KEY + "|" + QUOTED_KEY + ")"
            + "(?:[ \\t]++(?:[&!]\\S*+[ \\t]*+){0,2}(?:#.*)?)?");

    private final Parser parser;
    /** The same parser without the front-matter extension, for text whose {@code ---} opens none. */
    private final Parser withoutFrontMatter;

    /** Creates a parser for CommonMark plus the GFM, emoji and front-matter extensions, and autolinks. */
    public FlexmarkMarkdownParser() {
        this(false);
    }

    /**
     * Creates a parser, optionally with typographic smart punctuation.
     *
     * @param smartPunctuation when {@code true}, straight quotes become curly quotes,
     *                         {@code --} an en-dash, {@code ---} an em-dash and {@code ...}
     *                         an ellipsis (code spans and code blocks stay verbatim)
     */
    public FlexmarkMarkdownParser(boolean smartPunctuation) {
        this.parser = build(smartPunctuation, true);
        this.withoutFrontMatter = build(smartPunctuation, false);
    }

    private static Parser build(boolean smartPunctuation, boolean frontMatter) {
        MutableDataSet options = new MutableDataSet();
        List<Extension> extensions = new ArrayList<>(List.of(
                StrikethroughExtension.create(), TablesExtension.create(),
                TaskListExtension.create(), FootnoteExtension.create(),
                EmojiExtension.create()));
        if (frontMatter) {
            extensions.add(YamlFrontMatterExtension.create());
        }
        if (smartPunctuation) {
            extensions.add(TypographicExtension.create());
        }
        options.set(Parser.EXTENSIONS, extensions);
        // Pin the tables extension to GitHub-Flavored-Markdown semantics. Flexmark's defaults
        // otherwise accept column spans (`| a || b |`), multiple header rows and trailing
        // `[caption]` lines — none of which are GFM — and the mapper silently drops that extra
        // structure, so a document could lose cells or a whole caption without warning.
        options.set(TablesExtension.COLUMN_SPANS, false)
                .set(TablesExtension.MIN_HEADER_ROWS, 1)
                .set(TablesExtension.MAX_HEADER_ROWS, 1)
                .set(TablesExtension.APPEND_MISSING_COLUMNS, true)
                .set(TablesExtension.DISCARD_EXTRA_COLUMNS, true)
                .set(TablesExtension.WITH_CAPTION, false)
                .set(TablesExtension.HEADER_SEPARATOR_COLUMN_MATCH, true);
        return Parser.builder(options).build();
    }

    /**
     * Parses Markdown into a Flexmark document node. Text that starts with a {@code ---} line
     * opening no front matter (see the class description) is read as Markdown, as it is written.
     *
     * @param markdown the Markdown source; {@code null} is treated as empty
     * @return the root Flexmark {@link Document}
     */
    public Document parse(String markdown) {
        String text = markdown == null ? "" : markdown;
        Document document = (mayOpenFrontMatter(text) ? parser : withoutFrontMatter).parse(text);
        Autolinker.link(document);
        return document;
    }

    /**
     * {@code false} when the text's first line that is not blank is Flexmark's opening line of
     * front matter and what follows is not front matter: no closing line, a first line that is
     * neither blank, a comment nor a key line before it, or after that first key line a line
     * that starts with no space and is neither blank, a comment, a key line, a {@code -} item
     * under a key line with no value ({@code NO_VALUE}) nor a {@code ]} or <code>&#125;</code>
     * while a bracket above is open.
     * Where the extension opens nothing at all, both parsers read the text alike.
     */
    static boolean mayOpenFrontMatter(String text) {
        int start = 0;
        String line;
        do {
            if (start > text.length()) {
                return true;
            }
            int end = lineEnd(text, start);
            line = text.substring(start, end);
            start = next(text, end);
        } while (line.isBlank());
        if (!OPENING.matcher(line).matches()) {
            return true;
        }
        boolean key = false;
        boolean list = false;
        int open = 0;
        while (start <= text.length()) {
            int end = lineEnd(text, start);
            line = text.substring(start, end);
            start = next(text, end);
            if (CLOSING.matcher(line).matches()) {
                return true;
            }
            if (line.isBlank() || line.stripLeading().startsWith("#") && (!key || line.charAt(0) != '\t')) {
                continue;
            }
            char first = line.charAt(0);
            if (key && first == ' ') {
                open = Math.max(0, open + brackets(line));
                continue;
            }
            if (key && ITEM.matcher(line).lookingAt()) {
                if (!list) {
                    return false;
                }
            } else if (key && (first == ']' || first == '}')) {
                if (open == 0) {
                    return false;
                }
            } else if (KEY.matcher(line).matches()) {
                key = true;
                list = NO_VALUE.matcher(line).matches();
            } else {
                return false;
            }
            open = Math.max(0, open + brackets(line));
        }
        return false;
    }

    /** The {@code [} and <code>&#123;</code> on a line less its {@code ]} and <code>&#125;</code>. */
    private static int brackets(String line) {
        int count = 0;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '[' || c == '{') {
                count++;
            } else if (c == ']' || c == '}') {
                count--;
            }
        }
        return count;
    }

    /** The index of the line end ({@code \n}, {@code \r}) at or after {@code from}, or the text's length. */
    private static int lineEnd(String text, int from) {
        for (int i = from; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n' || c == '\r') {
                return i;
            }
        }
        return text.length();
    }

    /** Where the line after the line end at {@code end} starts; past the text's length after the last line. */
    private static int next(String text, int end) {
        if (end == text.length()) {
            return end + 1;
        }
        return text.startsWith("\r\n", end) ? end + 2 : end + 1;
    }
}
