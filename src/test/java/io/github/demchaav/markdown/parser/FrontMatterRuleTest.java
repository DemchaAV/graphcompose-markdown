package io.github.demchaav.markdown.parser;

import com.vladsch.flexmark.ast.Paragraph;
import com.vladsch.flexmark.ast.ThematicBreak;
import com.vladsch.flexmark.ext.yaml.front.matter.YamlFrontMatterBlock;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.FrontMatterNode;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/**
 * A text that starts with a {@code ---} line is front matter only when a YAML block follows:
 * closed by {@code ---} or {@code ...}, its first line that is neither blank nor a comment a
 * {@code key:} line, and every later line that starts with no space blank, a comment, a key
 * line, a {@code -} item under a key line with no value, or a closing {@code ]} or
 * <code>}</code> while a bracket above is open. Any other such text is read
 * as Markdown on every path, and nothing in it is hidden; real front matter reads as before.
 */
class FrontMatterRuleTest {

    private static final MarkdownTheme THEME = DefaultMarkdownTheme.light();
    private static final MarkdownComposer BLOCKS = MarkdownComposer.create(THEME);
    private static final MarkdownComposer NO_BLOCKS =
            MarkdownComposer.builder().theme(THEME).customBlocks(false).build();
    private static final MarkdownComposer STRICT =
            MarkdownComposer.builder().theme(THEME).strictMode(true).build();
    private static final FlexmarkMarkdownParser FLEXMARK = new FlexmarkMarkdownParser();

    /** Texts that start with {@code ---} and are no front matter, with the words each must show. */
    static Stream<Arguments> notFrontMatter() {
        return Stream.of(
                arguments("---\nqz0001\n", List.of("qz0001")),
                arguments("---\nqz0001\n\nqz0002\n", List.of("qz0001", "qz0002")),
                arguments("---\n\nqz0002\n", List.of("qz0002")),
                arguments("---\n# qz0003\n\n- qz0004\n", List.of("qz0003", "qz0004")),
                arguments("---\ntitle: qz0005\nqz0006\n\nqz0007\n", List.of("qz0005", "qz0006", "qz0007")),
                arguments("***\nqz0001\n", List.of("qz0001")),
                arguments("---\nmk qz0008\n\n---\nmk qz0009", List.of("qz0008", "qz0009")),
                arguments("---\nmk qz0008\n\nmk qz0009\n---", List.of("qz0008", "qz0009")),
                arguments("---\nhttp://qz0010.example\n---\n", List.of("qz0010")),
                arguments("---\n12:30 qz0011\n---\n", List.of("12:30 qz0011")),
                arguments("--- x qz0012\nqz0013\n", List.of("qz0012", "qz0013")),
                arguments("\n\n---\nqz0014\n", List.of("qz0014")),
                arguments("---\r\nqz0015\r\n\r\nqz0016\r\n", List.of("qz0015", "qz0016")),
                // Flexmark reads these as front matter; they are not a YAML mapping, so they show
                arguments("---\n- qz0020\n- qz0021\n---\n", List.of("qz0020", "qz0021")),
                arguments("---\n{a: qz0022}\n---\n", List.of("qz0022")),
                arguments("---\n[qz0023, b]\n---\n", List.of("qz0023")),
                arguments("---\n|\n  qz0024\n---\n", List.of("qz0024")),
                arguments("---\ntitle:qz0025\n---\n", List.of("qz0025")),
                arguments("---\n#comment\nqz0026\n---\n", List.of("qz0026")),
                // A later line that YAML cannot hold in a mapping: the whole block shows
                arguments("---\nTODO: qz0050\n\nqz0051 prose\n\n---", List.of("qz0050", "qz0051 prose")),
                arguments("---\nTODO: qz0050\n\nqz0051 prose\n\n---\n", List.of("qz0050", "qz0051 prose")),
                arguments("---\ntitle: qz0052\nIntroduction qz0053\n---\nbody\n", List.of("qz0052", "qz0053")),
                arguments("---\ntitle: qz0052\n\nqz0053\n\n...\n", List.of("qz0052", "qz0053")),
                arguments("---\na: 1\n-- qz0054\n---\n", List.of("qz0054")),
                arguments("---\na: 1\n\tqz0055: 2\n---\n", List.of("qz0055")),
                // YAML parsers accept these (the YAML spec asks for the indent): the rule does not
                arguments("---\ntitle: \"qz0056\nqz0057\"\n---\n", List.of("qz0056", "qz0057")),
                arguments("---\ntitle: 'qz0056\nqz0057'\n---\n", List.of("qz0056", "qz0057")),
                arguments("---\ntags: [qz0058,\nqz0059]\n---\n", List.of("qz0058", "qz0059")),
                arguments("---\ntags: [\nqz0060,\n]\n---\n", List.of("qz0060")),
                // YAML, but no key line, item or comment
                arguments("---\na: 1\n? qz0061\n: 2\n---\n", List.of("qz0061")),
                arguments("---\na: 1\n&x qz0062: 2\n---\n", List.of("qz0062")),
                // A list under a key line with a value, a ] with no [ open: not YAML
                arguments("---\nTODO: qz0063\n- qz0064\n- qz0065\n---\n", List.of("qz0063", "qz0064", "qz0065")),
                arguments("---\ntitle: qz0066\n] qz0067\n---\n", List.of("qz0066", "qz0067")));
    }

    @ParameterizedTest
    @MethodSource("notFrontMatter")
    void aDashesLineThatOpensNoFrontMatterIsReadAsMarkdownOnEveryPath(String markdown, List<String> words) {
        String withBlock = markdown + "\n\n::: note\nqz0099\n:::\n";
        List<Shown> paths = List.of(
                Shown.of("render(String)", BLOCKS.render(markdown)),
                Shown.of("render(String) with a ::: block", BLOCKS.render(withBlock)),
                Shown.of("customBlocks(false)", NO_BLOCKS.render(markdown)),
                Shown.of("render(Document)", BLOCKS.render(FLEXMARK.parse(markdown))),
                Shown.of("strict", STRICT.render(markdown)));
        for (Shown shown : paths) {
            assertThat(shown.blocks()).as("%s of %s", shown.path(), markdown)
                    .noneMatch(FrontMatterNode.class::isInstance);
            for (String word : words) {
                assertThat(shown.pdf()).as("PDF, %s of %s", shown.path(), markdown).contains(word);
                assertThat(shown.docx()).as("DOCX, %s of %s", shown.path(), markdown).contains(word);
            }
        }
        assertThat(paths.get(1).pdf()).contains("qz0099");
        assertThat(paths.get(1).docx()).contains("qz0099");
    }

    @ParameterizedTest
    @MethodSource("notFrontMatter")
    void theTreeOfATextThatIsNoFrontMatterKeepsTheTextsOffsetsAndLines(String markdown, List<String> words) {
        Document tree = FLEXMARK.parse(markdown);

        assertThat(tree.getChars().toString()).isEqualTo(markdown);
        assertThat(descendants(tree)).noneMatch(YamlFrontMatterBlock.class::isInstance);
        for (Node node : descendants(tree)) {
            assertThat(node.getChars().toString()).isEqualTo(markdown.substring(node.getStartOffset(), node.getEndOffset()));
        }
        for (String word : words) {
            int offset = markdown.indexOf(word);
            Node text = descendants(tree).stream()
                    .filter(n -> n.getFirstChild() == null && n.getStartOffset() <= offset && offset < n.getEndOffset())
                    .findFirst().orElseThrow();
            int line = markdown.substring(0, offset).replace("\r\n", "\n").replace('\r', '\n').split("\n", -1).length - 1;
            assertThat(tree.getLineNumber(text.getStartOffset())).as(word).isEqualTo(line);
        }
    }

    @Test
    void anUnclosedDashesLineIsAThematicBreakAndTheTextAfterIt() {
        Document tree = FLEXMARK.parse("---\nqz0001\n");

        assertThat(tree.getFirstChild()).isInstanceOf(ThematicBreak.class);
        assertThat(tree.getFirstChild().getNext()).isInstanceOf(Paragraph.class);
        assertThat(tree.getFirstChild().getNext().getChars().toString()).isEqualTo("qz0001\n");
    }

    // ------------------------------------------------------------------ real front matter

    /** Real front matter, in the shapes it is written in: read as before, the title shown, the YAML not. */
    @ParameterizedTest
    @ValueSource(strings = {
            "---\ntitle: T1\n---\nbody\n",
            "---\r\ntitle: T1\r\n---\r\nbody\r\n",
            "---  \ntitle: T1\n---  \nbody\n",
            "---\ntitle: T1\n...\nbody\n",
            "---\n# a comment\ntitle: T1\n---\nbody\n",
            "---\n\ntitle: T1\n---\nbody\n",
            "\n\n---\ntitle: T1\n---\nbody\n",
            "---\ntitle:\tT1\n---\nbody\n",
            "---\nmy-key.x: v\ntitle: T1\n---\nbody\n",
            "---\n\"quoted key\": v\ntitle: T1\n---\nbody\n",
            "---\n'it''s': v\ntitle: T1\n---\nbody\n",
            "---\ntags:\n  - a\ntitle: T1\n---\nbody\n",
            "--- words\ntitle: T1\n---\nbody\n",
            "---\nशीर्षक: x\ntitle: T1\n---\nbody\n",
            "---\nre\u0301sume\u0301: x\ntitle: T1\n---\nbody\n",
            "---\nog:title: x\ntitle: T1\n---\nbody\n",
            "---\n$schema: x\ntitle: T1\n---\nbody\n",
            "---\nMy key: x\ntitle: T1\n---\nbody\n",
            "---\n\"a\":1\ntitle: T1\n---\nbody\n",
            // every later line: lists, block text, nested maps, comments, blank lines, closers
            "---\ntitle: T1\ntags:\n- a\n-\n  b\n- c\n---\nbody\n",
            "---\ntitle: T1\ntags: # c\n- a\nmore: &x\n- b\nlast: !!seq\n- c\n---\nbody\n",
            "---\ntitle: T1\ntags:\n  - a\n  - b: 1\n    c: 2\n---\nbody\n",
            "---\ntitle: T1\nabstract: |\n  line one\n\n  line two\nnext: v\n---\nbody\n",
            "---\ntitle: T1\nabstract: >-\n  folded\n  text\n\n---\nbody\n",
            "---\ntitle: T1\nmeta:\n  a:\n    b: 1\n  c: [1, 2]\n---\nbody\n",
            "---\ntitle: T1\n# a comment\n\n\nmy-key: v\nmy.key: v\n  # indented comment\n---\nbody\n",
            "---\ntitle: T1\ntags: [a, b]\n...\nbody\n",
            "---\ntitle: T1\ntags: [\n  a,\n]\nm: {\n  a: 1\n}\n---\nbody\n",
            "---\ntitle: T1\nm: {\na: 1\n}\n---\nbody\n",
            "---\ntitle: T1\nnote: \"a\n  b\"\nplain: a\n  b\n---\nbody\n",
            "---\ntitle: T1\n\"quoted\": v\n-key: v\nurl: http://x.example/a#b\n---\nbody\n",
            "---\r\ntitle: T1\r\ntags:\r\n- a\r\n\r\n- b: |\r\n    c\r\n---\r\nbody\r\n"})
    void realFrontMatterIsReadAsBefore(String markdown) {
        for (Shown shown : List.of(Shown.of("render(String)", BLOCKS.render(markdown)),
                Shown.of("render(String) with a ::: block", BLOCKS.render(markdown + "\n::: note\nqz0099\n:::\n")),
                Shown.of("customBlocks(false)", NO_BLOCKS.render(markdown)),
                Shown.of("render(Document)", BLOCKS.render(FLEXMARK.parse(markdown))),
                Shown.of("strict", STRICT.render(markdown)))) {
            assertThat(shown.blocks().get(0)).as("%s of %s", shown.path(), markdown).isInstanceOf(FrontMatterNode.class);
            assertThat(((FrontMatterNode) shown.blocks().get(0)).first("title")).isEqualTo("T1");
            assertThat(shown.pdf()).as("%s of %s", shown.path(), markdown).contains("T1").contains("body")
                    .doesNotContain("title");
            assertThat(shown.docx()).as("%s of %s", shown.path(), markdown).contains("T1").contains("body")
                    .doesNotContain("title");
        }
    }

    @Test
    void aClosingLineAtTheVeryEndWithoutALineEndClosesFrontMatter() {
        Shown shown = Shown.of("render(String)", BLOCKS.render("---\ntitle: T1\n---"));

        assertThat(shown.blocks()).hasSize(1);
        assertThat(((FrontMatterNode) shown.blocks().get(0)).first("title")).isEqualTo("T1");
        assertThat(shown.pdf()).isEqualTo("T1");
    }

    @Test
    void theTitleSubtitleAuthorAndDateAreShownAndOtherKeysAreNot() {
        Shown shown = Shown.of("render(String)", BLOCKS.render(
                "---\ntitle: T1\nauthor: A1\ndate: D1\nsubtitle: S1\nother: O1\n---\nbody\n"));

        assertThat(shown.pdf()).contains("T1", "S1", "A1", "D1", "body").doesNotContain("O1");
        assertThat(((FrontMatterNode) shown.blocks().get(0)).first("other")).isEqualTo("O1");
    }

    @Test
    void twoDashesLinesWithNothingOrOnlyCommentsBetweenAreStillFrontMatter() {
        for (String markdown : List.of("---\n---\nafter\n", "---\n\n---\nafter\n", "---\n# c\n---\nafter\n")) {
            Shown shown = Shown.of("render(String)", BLOCKS.render(markdown));

            assertThat(shown.blocks().get(0)).as(markdown).isInstanceOf(FrontMatterNode.class);
            assertThat(shown.pdf()).as(markdown).isEqualTo("after");
        }
    }

    @Test
    void aKeyLineWithProseIsValidYamlAndStaysFrontMatterEvenAfterABlankLine() {
        for (String markdown : List.of("---\nNote: qz0030\n---\nafter\n", "\n---\nNote: qz0030\n---\nafter\n")) {
            Shown shown = Shown.of("render(String)", BLOCKS.render(markdown));

            assertThat(shown.blocks().get(0)).as(markdown).isInstanceOf(FrontMatterNode.class);
            assertThat(shown.pdf()).as(markdown).doesNotContain("qz0030").contains("after");
        }
        Shown stars = Shown.of("render(String)", BLOCKS.render("***\nNote: qz0030\n***\nafter\n"));
        assertThat(stars.pdf()).contains("Note: qz0030").contains("after");
    }

    @Test
    void aByteOrderMarkBeforeTheDashesIsNoFrontMatterAndHidesNothing() {
        // As before: the mark is text, so the line is not Flexmark's opening line
        Shown shown = Shown.of("render(String)", BLOCKS.render("\uFEFF---\ntitle: T1\n---\nbody\n"));

        assertThat(shown.blocks()).noneMatch(FrontMatterNode.class::isInstance);
        assertThat(shown.pdf()).contains("title: T1").contains("body");
    }

    @Test
    void theRuleReadsAKeyLineAsYamlDoes() {
        for (String text : List.of("---\na: 1\n---", "---\na:\n---", "---\na:\t1\n---", "---\n  a: 1\n---",
                "---\n\"a: b\": 1\n---", "---\n'a': 1\n---", "---\na-b.c_d: 1\n---", "---\nтема: 1\n---", "---\nशीर्षक: 1\n---",
                "---\na : b\n---", "---\na b: 1\n---", "---\nog:title: x\n---", "---\n$schema: x\n---",
                "---\nc++: x\n---", "---\n\"a\":1\n---", "---\n-a: 1\n---", "---\nNote: text\n---",
                "---\n---", "---\n# c\n...", "x\n---\nqz\n", "", "***\nqz\n",
                "---\na: 1\nb: 2\n---", "---\na: 1\n\n# c\n\nb: 2\n---", "---\na:\n- x\n-\n- \ty\n---",
                "---\na: |\n  any text: at all\n\n  - more\n---", "---\na: [\n  1\n]\n---", "---\na: {\n  b: 1\n}\n---",
                "---\na: 1\n  prose\n---", "---\na: 1\n   \t \n---",
                "---\na: 1\n\"b\": 2\n---", "---\na: 1\n...", "---\na: 1\n--- x",
                "---\na: # c\n- x\n---", "---\na: &x\n- y\n---", "---\na: !!seq\n- y\n---", "---\na: &x !!seq # c\n- y\n---",
                "---\n\"a\":\n- y\n---", "---\na:\n- x\nb:\n- y\n---", "---\na:\n- x\n  b: 1\n- y\n---",
                "---\na: {\nb: 1\n}\n---", "---\na: [[\n  1\n], [2\n]]\n---")) {
            assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter(text)).as(text).isTrue();
        }
        for (String text : List.of("---\nhttp://x\n---", "---\n12:30\n---", "---\na:b\n---", "---\n{a: 1}\n---",
                "---\n[a, b]\n---", "---\n- a: 1\n---", "---\n|\n---", "---\na #b: 1\n---",
                "---\n? k\n---", "---\n%YAML 1.2\n---", "---\nSee: http://x\n", "---\na: 1", "---\na: 1\n", "---", "---\n",
                "---\nqz\n\n---\nqz", "\n \t\n---\nqz\n---", "---\r\nqz\r\n---\r\n",
                "---\nTODO: x\n\nprose\n\n---", "---\na: 1\nprose\n---", "---\na: 1\nhttp://x\n---",
                "---\na: 1\n12:30\n---", "---\na: 1\nb:c\n---", "---\na: 1\n\tb: 2\n---", "---\na: 1\n\t# c\n---",
                "---\na: 1\n-x\n---", "---\na: 1\n--\n---", "---\na: 1\n[b]\n---", "---\na: 1\n{b: 1}\n---",
                "---\na: \"x\ny\"\n---", "---\na: 'x\ny'\n---", "---\na: [x,\ny]\n---", "---\na: 1\n? b\n---",
                "---\na: 1\n: b\n---", "---\na: 1\n&x b: 1\n---", "---\na: 1\n!!str b: 1\n---", "---\na: 1\n|\n---",
                "---\na: 1\nb: 2\nprose\n", "---\r\na: 1\r\nprose\r\n---\r\n",
                "---\nTODO: x\n- a\n- b\n---", "---\na: &x y\n- z\n---", "---\na: x\nb:\nc: 1\n- x\n---",
                "---\na: 1\n]\n---", "---\na: 1\n}\n---", "---\na: [1]\n]\n---", "---\na: 1\n] x\n---")) {
            assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter(text)).as(text).isFalse();
        }
    }

    @Test
    void aLongFirstLineIsReadWithoutOverflowingTheStack() {
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\n" + "word ".repeat(20_000) + "\n---")).isFalse();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\n" + "a#:b".repeat(25_000) + "\n---")).isFalse();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\n" + "a".repeat(100_000) + ": v\n---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\n" + "a b".repeat(30_000) + ": v\n---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\n\"" + "a".repeat(100_000) + "\": v\n---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\n'" + "a''".repeat(30_000) + "': v\n---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\n\"" + "a".repeat(100_000) + "\n---")).isFalse();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\na: 1\n" + "word ".repeat(20_000) + "\n---")).isFalse();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\na: 1\n" + "a#:b".repeat(25_000) + "\n---")).isFalse();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\na: 1\n" + "a b".repeat(30_000) + ": v\n---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\na:\n- " + "x ".repeat(50_000) + "\n---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\n" + "a b".repeat(30_000) + ":\n- x\n---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\na: " + "&x ".repeat(30_000) + "\n- x\n---")).isFalse();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\na: [\n" + "  [\n".repeat(50_000) + "]\n---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\na: 1\n" + "b: 1\n".repeat(50_000) + "---")).isTrue();
        assertThat(FlexmarkMarkdownParser.mayOpenFrontMatter("---\na: 1\n" + "b: 1\n".repeat(50_000) + "prose\n---")).isFalse();

        String prose = "word qz0040 ".repeat(200);
        Shown shown = Shown.of("render(String)", BLOCKS.render("---\n" + prose + "\n"));
        assertThat(shown.pdf().replaceAll("\\s+", " ")).contains("word qz0040 word qz0040");
        assertThat(shown.docx()).contains("qz0040");
    }

    // ------------------------------------------------------------------ read back

    private record Shown(String path, List<MarkdownNode> blocks, String pdf, String docx) {
        static Shown of(String path, MarkdownComposer.Rendered rendered) {
            try {
                return new Shown(path, rendered.document().blocks(), pdfText(rendered.toPdfBytes()),
                        docxText(rendered.toDocxBytes()));
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
    }

    private static List<Node> descendants(Node node) {
        List<Node> all = new java.util.ArrayList<>();
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            all.add(child);
            all.addAll(descendants(child));
        }
        return all;
    }

    private static String pdfText(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document).strip();
        }
    }

    private static String docxText(byte[] docx) throws IOException {
        String xml = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    xml = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        assertThat(xml).isNotNull();
        Matcher run = Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>").matcher(xml);
        StringBuilder text = new StringBuilder();
        while (run.find()) {
            text.append(run.group(1).replace("&amp;", "&").replace('\u00A0', ' ')).append(' ');
        }
        return text.toString();
    }
}
