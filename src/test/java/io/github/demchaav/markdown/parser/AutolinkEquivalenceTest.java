package io.github.demchaav.markdown.parser;

import com.vladsch.flexmark.ext.autolink.AutolinkExtension;
import com.vladsch.flexmark.ext.emoji.EmojiExtension;
import com.vladsch.flexmark.ext.footnotes.FootnoteExtension;
import com.vladsch.flexmark.ext.gfm.strikethrough.StrikethroughExtension;
import com.vladsch.flexmark.ext.gfm.tasklist.TaskListExtension;
import com.vladsch.flexmark.ext.tables.TablesExtension;
import com.vladsch.flexmark.ext.typographic.TypographicExtension;
import com.vladsch.flexmark.ext.yaml.front.matter.YamlFrontMatterExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.data.MutableDataSet;
import com.vladsch.flexmark.util.misc.Extension;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.model.TableNode;
import io.github.demchaav.markdown.model.inline.EmphasisRun;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.LineBreakRun;
import io.github.demchaav.markdown.model.inline.LinkRun;
import io.github.demchaav.markdown.model.inline.StrikethroughRun;
import io.github.demchaav.markdown.model.inline.StrongRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The parser's own autolink step links every address flexmark's autolink extension linked, the
 * same way, wherever no HTML entity touches the address: over the repository's Markdown (both
 * benchmarks, the manual, the showcase, the docs) and over a list of edge cases, with smart
 * punctuation off and on. The whole mapped document is compared, not only its links, so text
 * around an address is pinned too. The cases where an entity touches an address are the fix,
 * and {@code EntityAutolinkTest} pins them.
 */
class AutolinkEquivalenceTest {

    /** The parser as it was configured before, with flexmark's autolink extension. */
    static Parser flexmarkAutolinkParser(boolean smartPunctuation) {
        return flexmarkParser(smartPunctuation, true);
    }

    /** The parser as it was configured before, with or without flexmark's autolink extension. */
    static Parser flexmarkParser(boolean smartPunctuation, boolean autolink) {
        MutableDataSet options = new MutableDataSet();
        List<Extension> extensions = new ArrayList<>(List.of(
                StrikethroughExtension.create(), TablesExtension.create(),
                TaskListExtension.create(), FootnoteExtension.create(),
                EmojiExtension.create(), YamlFrontMatterExtension.create()));
        if (autolink) {
            extensions.add(AutolinkExtension.create());
        }
        if (smartPunctuation) {
            extensions.add(TypographicExtension.create());
        }
        options.set(Parser.EXTENSIONS, extensions);
        options.set(TablesExtension.COLUMN_SPANS, false)
                .set(TablesExtension.MIN_HEADER_ROWS, 1)
                .set(TablesExtension.MAX_HEADER_ROWS, 1)
                .set(TablesExtension.APPEND_MISSING_COLUMNS, true)
                .set(TablesExtension.DISCARD_EXTRA_COLUMNS, true)
                .set(TablesExtension.WITH_CAPTION, false)
                .set(TablesExtension.HEADER_SEPARATOR_COLUMN_MATCH, true);
        return Parser.builder(options).build();
    }

    static MarkdownDocument before(String markdown, boolean smartPunctuation) {
        return new FlexmarkAstMapper().map(flexmarkAutolinkParser(smartPunctuation).parse(markdown));
    }

    static MarkdownDocument after(String markdown, boolean smartPunctuation) {
        return new FlexmarkAstMapper().map(new FlexmarkMarkdownParser(smartPunctuation).parse(markdown));
    }

    static final List<String> EDGE_CASES = List.of(
            // trailing punctuation and brackets
            "See https://example.com.", "See https://example.com, then", "(https://example.com)",
            "(see https://example.com/a_(b))", "[https://example.com]", "https://example.com?",
            "https://example.com!", "https://example.com:", "https://example.com;", "\"https://example.com\"",
            "'https://example.com'", "{https://example.com}", "https://example.com/path/", "<https://example.com>",
            // underscores, IDN, ports, paths, queries
            "https://example.com/a_b_c", "_https://example.com_", "__https://example.com__",
            "https://example.com/a\\_b", "https://bücher.de/straße", "https://例え.jp/パス",
            "https://example.com:8080/x", "www.example.com:8080/p x", "https://example.com/a?b=1&c=2#frag",
            "http://[::1]:80/x", "ftp://example.com/file", "mailto:me@example.com", "https:// alone", "https://",
            // www negatives and positives
            "www.", "www", "www.example", "awww.example.com", "foo@www.example.com", "WWW.EXAMPLE.COM",
            "www.example.com", "www.example.com/a/b?q=1&r=2)", "(www.example.com)", "www.example.com.",
            // e-mail
            "me@example.com", "me.you@example.co.uk.", "a+b@example.com", "me@example", "@example.com",
            "x me@example.com y", "first.last@sub.example.com", "me@example.com_",
            // not linked: code, links, HTML
            "`https://example.com`", "```\nhttps://example.com\n```", "    https://example.com",
            "[https://example.com](https://other.org)", "[text](https://example.com)", "[www.example.com][r]\n\n[r]: https://r.org",
            "<a href=\"x\">https://example.com</a>", "<span>https://example.com</span>",
            "<div>\nhttps://example.com\n</div>", "![https://example.com](a.png)", "<!-- https://example.com -->",
            // other inline syntax next to an address
            "https://a.b/x:smile:", ":smile:https://a.b", "~~https://a.b~~", "|https://a.b|", "| a |\n|---|\n|https://a.b|",
            "https://a.b--c", "https://a.b---c", "https://a.b...", "www.a.b[^1]\n\n[^1]: note", "https://a.b[^1]\n\n[^1]: n",
            "*https://a.b*", "**https://a.b**", "***www.a.b***", "https://a.b\"x\"", "\"see https://a.b\"",
            "don't https://a.b", "https://a.b/don't", "it's www.a.b's", "https://a.b/'x'",
            // lines and blocks
            "https://a.b\nnext", "https://a.b  \nnext", "https://a.b\\\nnext", "text\nhttps://a.b\nmore",
            "> https://a.b\nlazy https://c.d", "- https://a.b\n  continued www.c.d", "1. me@a.bc\n2. https://x.y",
            "# https://a.b heading", "Heading www.a.b\n---", "- [ ] https://a.b task",
            "| h |\n|---|\n| https://a.b x |", "---\ntitle: https://a.b\n---\n\nbody",
            "[^n]: https://a.b in a note\n\nref[^n]", "> [!NOTE]\n> https://a.b",
            // escapes and literal ampersands (no entity)
            "https://a.b\\& x", "https://a.b& x", "https://a.b/&x", "a & b https://a.b", "https://a.b/?a=1&b=2",
            "\\https://a.b", "https\\://a.b", "x\\_y@a.bc",
            // several in a row
            "https://a.b https://c.d", "https://a.b,https://c.d", "www.a.b www.c.d me@e.fg", "https://a.bhttps://c.d",
            // an entity that does not touch an address, or that flexmark already kept
            "a https://a.example&lt;https://b.example", "x &amp; https://a.b", "https://a.b &amp; x", "&copy; www.a.b",
            "a&amp;\"see https://x.example\" z", "a&amp;'it www.a.example' z", "&quot;https://x.example&quot;", "https://a.example/\"x https://c.example\" y",
            "a \"b https://c.example/\"d e\" f\"", "x&amp;\"y\" https://z.example",
            // found by the random texts below: where a run of nodes starts, escapes before an address
            "px...www.b.example", "/x#f>)--#fc@d.example", "~~<\\*_\\*_c@d.example\\_", "\\_-c@d.example[");

    static Stream<Arguments> edgeCases() {
        return EDGE_CASES.stream().flatMap(md -> Stream.of(Arguments.of(md, false), Arguments.of(md, true)));
    }

    static Stream<Arguments> corpus() throws IOException {
        List<Path> files = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(Path.of("src/test/resources/markdown"))) {
            walk.filter(p -> p.toString().endsWith(".md")).sorted().forEach(files::add);
        }
        try (Stream<Path> docs = Files.list(Path.of("docs"))) {
            docs.filter(p -> p.toString().endsWith(".md")).sorted().forEach(files::add);
        }
        files.addAll(List.of(Path.of("assets/readme/manual.md"), Path.of("assets/readme/showcase.md"),
                Path.of("README.md"), Path.of("CHANGELOG.md"), Path.of("examples/src/main/resources/sample.md")));
        return files.stream().flatMap(p -> Stream.of(Arguments.of(p, false), Arguments.of(p, true)));
    }

    @ParameterizedTest(name = "{0} smart={1}")
    @MethodSource("corpus")
    void everyDocumentMapsAsBefore(Path file, boolean smartPunctuation) throws IOException {
        String markdown = Files.readString(file, StandardCharsets.UTF_8);

        assertThat(after(markdown, smartPunctuation)).isEqualTo(before(markdown, smartPunctuation));
    }

    @ParameterizedTest(name = "{0} smart={1}")
    @MethodSource("edgeCases")
    void everyEdgeCaseMapsAsBefore(String markdown, boolean smartPunctuation) {
        assertThat(after(markdown, smartPunctuation)).isEqualTo(before(markdown, smartPunctuation));
    }

    @ParameterizedTest(name = "{0} smart={1}")
    @MethodSource("generated")
    void aLongGeneratedTextMapsAsBefore(String name, boolean smartPunctuation, String markdown) {
        assertThat(after(markdown, smartPunctuation)).isEqualTo(before(markdown, smartPunctuation));
    }

    /** Pieces a random text is made of: addresses and the syntax that can stand next to them, no entity. */
    private static final String[] PIECES = {"https://a.example", "www.b.example", "c@d.example", "http://e.example:8080/p",
            "/", "?q=1", "#f", "x", "yz", " ", " ", "\"", "'", "(", ")", "[", "]", "_", "*", "~~", "\\_", "\\*", "--",
            "...", ":smile:", "[^n]", "`", ".", ",", ";", ":", "!", "&", "<", ">", "\n", "  \n", "-", "é", "\t"};

    @ParameterizedTest(name = "seed {0} smart={1}")
    @MethodSource("seeds")
    void randomTextsWithoutEntitiesMapAsBefore(long seed, boolean smartPunctuation) {
        java.util.Random random = new java.util.Random(seed);
        for (int n = 0; n < 500; n++) {
            StringBuilder markdown = new StringBuilder();
            for (int length = 1 + random.nextInt(12); length > 0; length--) {
                markdown.append(PIECES[random.nextInt(PIECES.length)]);
            }
            String text = markdown + "\n\n[^n]: note";
            if (smartPunctuation) {
                // Every link and every char is the same. Only a smart mark that stands between two
                // addresses may differ: flexmark's extension gave it back as the straight mark typed.
                assertThat(straight(describe(after(text, true), true))).as(text)
                        .isEqualTo(straight(describe(before(text, true), true)));
            } else {
                assertThat(after(text, false)).as(text).isEqualTo(before(text, false));
            }
        }
    }

    private static String straight(String text) {
        return text.replace('\u201C', '"').replace('\u201D', '"').replace('\u2018', '\'').replace('\u2019', '\'')
                .replace("\u2014", "---").replace("\u2013", "--").replace("\u2026", "...")
                .replace('\u00AB', '"').replace('\u00BB', '"');
    }

    /** Pieces with entities: addresses, entities right next to them, and the syntax around them. */
    private static final String[] ENTITY_PIECES = {"https://a.example", "www.b.example", "c@d.example", "/p", "?q=1",
            "&amp;", "&#38;", "&#x26;", "&copy;", "&nbsp;", "&lt;", "&gt;", "&quot;", "&hl;", "&#109;", "&#49;", "&", "hl;",
            "x", " ",
            "\"", "(", ")", "*", "_", ".", ",", ";", ":", "\n", "<", ">", "#", "-", "=", "b"};

    @ParameterizedTest(name = "seed {0}")
    @ValueSource(longs = {11, 12, 13, 14})
    void randomTextsWithEntitiesLoseNoText(long seed) {
        // Linking only wraps text in links: the text read is the one the same Markdown gives
        // without any autolinking.
        java.util.Random random = new java.util.Random(seed);
        for (int n = 0; n < 500; n++) {
            StringBuilder markdown = new StringBuilder();
            for (int length = 1 + random.nextInt(12); length > 0; length--) {
                markdown.append(ENTITY_PIECES[random.nextInt(ENTITY_PIECES.length)]);
            }
            String text = markdown.toString();
            MarkdownDocument unlinked = new FlexmarkAstMapper().map(flexmarkParser(false, false).parse(text));
            MarkdownDocument linked = after(text, false);
            assertThat(describe(linked, false)).as(text).isEqualTo(describe(unlinked, false));
            // and every link leads where its text reads
            assertThat(describe(linked, true)).as(text).doesNotContainPattern("\\[([^\\]]*)\\]\\((?!(mailto:|http://)?\\1\\))");
            // and no link ends in the punctuation the scanner trims from an end
            assertThat(describe(linked, true)).as(text).doesNotContainPattern("[.,:;!?]\\]\\(");
        }
    }

    @org.junit.jupiter.api.Test
    void aSmartMarkBetweenTwoAddressesKeepsItsSmartForm() {
        // flexmark's extension gave the text between two addresses of one run back as typed, so a
        // smart quote there turned straight again; the links are the same.
        String markdown = "c@d.example'\" https://a.example x";
        MarkdownDocument now = after(markdown, true);

        assertThat(now).isNotEqualTo(before(markdown, true));
        assertThat(straight(describe(now, true))).isEqualTo(straight(describe(before(markdown, true), true)));
        assertThat(describe(before(markdown, true), true)).contains("'\" ");
        assertThat(describe(now, true)).doesNotContain("'\" ");
    }

    static Stream<Arguments> seeds() {
        return Stream.of(1L, 2L, 3L, 4L).flatMap(seed -> Stream.of(Arguments.of(seed, false), Arguments.of(seed, true)));
    }

    static Stream<Arguments> generated() {
        StringBuilder lines = new StringBuilder();
        StringBuilder paragraph = new StringBuilder();
        for (int i = 0; i < 300; i++) {
            lines.append("Line ").append(i).append(" see https://example.com/p?q=").append(i).append(" and www.a")
                    .append(i).append(".com, mail me").append(i).append("@x.org; \"quoted\" -- *more* text...\n\n");
            paragraph.append("https://e.com/").append(i).append(" www.w").append(i).append(".org m").append(i)
                    .append("@m.org ");
        }
        return Stream.of(false, true).flatMap(smart -> Stream.of(
                Arguments.of("many paragraphs", smart, lines.toString()),
                Arguments.of("one long paragraph", smart, paragraph.toString())));
    }

    /**
     * Every place where the output changes: an entity touches the address. Each is read as its
     * text, with a link written {@code [text](target)}. The output before the change is not the
     * same (that is the defect), and nothing of the entity is lost now.
     */
    static final List<String[]> EXPLAINED = List.of(
            new String[]{"https://example.com&amp; x", "[https://example.com](https://example.com)& x"},
            new String[]{"https://example.com&amp;&amp; x", "[https://example.com](https://example.com)&& x"},
            new String[]{"x https://example.com&#x26; y", "x [https://example.com](https://example.com)& y"},
            new String[]{"https://example.com&#38; x", "[https://example.com](https://example.com)& x"},
            new String[]{"https://example.com&amp;", "[https://example.com](https://example.com)&"},
            new String[]{"https://example.com/&amp; x", "[https://example.com/](https://example.com/)& x"},
            new String[]{"https://example.com&amp;x", "[https://example.com&x](https://example.com&x)"},
            new String[]{"https://example.com/?a=1&amp;b=2", "[https://example.com/?a=1&b=2](https://example.com/?a=1&b=2)"},
            new String[]{"https://example.com/a&amp;b x", "[https://example.com/a&b](https://example.com/a&b) x"},
            new String[]{"https://example.com&nbsp;x", "[https://example.com](https://example.com)\u00A0x"},
            new String[]{"mail@example.co&#109; x", "[mail@example.com](mailto:mail@example.com) x"},
            new String[]{"https://example.co&#109;/p x", "[https://example.com/p](https://example.com/p) x"},
            new String[]{"www.example.com&copy;", "[www.example.com](http://www.example.com)©"},
            new String[]{"www.example.com&hl; x", "[www.example.com](http://www.example.com)&hl; x"},
            new String[]{"> https://example.com&copy; x", "[https://example.com](https://example.com)© x"},
            new String[]{"# https://example.com&amp; x", "[https://example.com](https://example.com)& x"},
            new String[]{"*https://example.com&amp;* x", "[https://example.com](https://example.com)& x"},
            new String[]{"- https://example.com&amp; x", "[https://example.com](https://example.com)& x"},
            new String[]{"| a |\n|---|\n| https://example.com&amp; x |", "a\n[https://example.com](https://example.com)& x"},
            new String[]{"https://example.com&amp;\nnext", "[https://example.com](https://example.com)&\nnext"});

    static Stream<Arguments> explained() {
        return EXPLAINED.stream().flatMap(c -> Stream.of(Arguments.of(c[0], c[1], false), Arguments.of(c[0], c[1], true)));
    }

    @ParameterizedTest(name = "{0} smart={2}")
    @MethodSource("explained")
    void whereAnEntityTouchesAnAddressNothingOfItIsLost(String markdown, String reads, boolean smartPunctuation) {
        MarkdownDocument now = after(markdown, smartPunctuation);

        assertThat(now).isNotEqualTo(before(markdown, smartPunctuation));
        assertThat(describe(now, true)).isEqualTo(reads);
    }

    /**
     * A document's text, a line break or a new block {@code \n}, a link written
     * {@code [text](target)} when {@code links} is set, else as its text alone.
     */
    static String describe(MarkdownDocument document, boolean links) {
        List<String> blocks = new ArrayList<>();
        for (MarkdownNode block : document.blocks()) {
            blocks.add(describeBlock(block, links));
        }
        return String.join("\n", blocks);
    }

    private static String describeBlock(MarkdownNode block, boolean links) {
        if (block instanceof ParagraphNode p) {
            return describeInlines(p.content(), links);
        }
        if (block instanceof HeadingNode h) {
            return describeInlines(h.content(), links);
        }
        if (block instanceof QuoteNode q) {
            return q.content().stream().map(b -> describeBlock(b, links)).collect(Collectors.joining("\n"));
        }
        if (block instanceof ListNode l) {
            return l.items().stream().flatMap(i -> i.content().stream()).map(b -> describeBlock(b, links))
                    .collect(Collectors.joining("\n"));
        }
        if (block instanceof TableNode t) {
            List<String> rows = new ArrayList<>();
            rows.add(t.header().stream().map(c -> describeInlines(c.content(), links)).collect(Collectors.joining("|")));
            t.bodyRows().forEach(r -> rows.add(r.stream().map(c -> describeInlines(c.content(), links))
                    .collect(Collectors.joining("|"))));
            return String.join("\n", rows);
        }
        return block.toString();
    }

    private static String describeInlines(List<InlineNode> inlines, boolean links) {
        StringBuilder out = new StringBuilder();
        for (InlineNode node : inlines) {
            if (node instanceof TextRun t) {
                out.append(t.text());
            } else if (node instanceof LinkRun link && links) {
                out.append('[').append(describeInlines(link.children(), true)).append("](").append(link.url()).append(')');
            } else if (node instanceof LinkRun link) {
                out.append(describeInlines(link.children(), false));
            } else if (node instanceof EmphasisRun e) {
                out.append(describeInlines(e.children(), links));
            } else if (node instanceof StrongRun e) {
                out.append(describeInlines(e.children(), links));
            } else if (node instanceof StrikethroughRun e) {
                out.append(describeInlines(e.children(), links));
            } else if (node instanceof LineBreakRun) {
                out.append('\n');
            } else {
                out.append(node);
            }
        }
        return out.toString();
    }
}
