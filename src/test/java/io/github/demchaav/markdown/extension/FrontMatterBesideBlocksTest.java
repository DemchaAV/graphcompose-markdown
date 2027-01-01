package io.github.demchaav.markdown.extension;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FrontMatterNode;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.ThematicBreakNode;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Only the text at the start of a document can be YAML front matter. A {@code ---} line after a
 * {@code :::} block, at the start of a block's content, or after a nested block is read as
 * Markdown reads it there, so the text after it is not hidden as front matter.
 */
class FrontMatterBesideBlocksTest {

    private static final String BLOCK = "::: note\nbox ZZBOX\n:::\n";

    private final FlexmarkMarkdownParser flexmark = new FlexmarkMarkdownParser();
    private final FlexmarkAstMapper mapper = new FlexmarkAstMapper();
    private final CustomBlockParser parser = new CustomBlockParser(flexmark, mapper);

    private static final MarkdownComposer COMPOSER = MarkdownComposer.create(DefaultMarkdownTheme.light());
    private static final MarkdownComposer STRICT =
            MarkdownComposer.builder().theme(DefaultMarkdownTheme.light()).strictMode(true).build();

    private List<MarkdownNode> markdown(String text) {
        return mapper.map(flexmark.parse(text)).blocks();
    }

    /** The blocks with every custom block replaced by its content, at any depth. */
    private static List<MarkdownNode> flatten(List<MarkdownNode> blocks) {
        List<MarkdownNode> flat = new ArrayList<>();
        for (MarkdownNode node : blocks) {
            if (node instanceof CustomBlockNode block) {
                flat.addAll(flatten(block.content()));
            } else {
                flat.add(node);
            }
        }
        return flat;
    }

    /** The same text with each {@code :::} line as a blank line: the text the blocks split. */
    private static String unsplit(String markdown) {
        return markdown.replaceAll("(?m)^:::.*$", "");
    }

    private static ParagraphNode text(String text) {
        return new ParagraphNode(List.of(new TextRun(text)));
    }

    /** The cases that hid text as front matter before: each reads as its unsplit text. */
    private static final List<String> SPLIT = List.of(
            "Before ZZA\n\n" + BLOCK + "---\n\nsecret: ZZS\n\n---\n\nAfter ZZC\n",
            "Before ZZA\n\n" + BLOCK + "---\nsecret: ZZS\n---\n\nAfter ZZC\n",
            "Before ZZA\n\n::: note\n---\nsecret: ZZS\n---\ninside ZZI\n:::\n\nAfter ZZC\n",
            "Before ZZA\n\n" + BLOCK + "\n---\n\nAfter ZZC\n",
            "Before ZZA\n\n" + BLOCK + "---\nsecret: ZZS\n...\n\nAfter ZZC\n",
            "::: note\n::: tip\ninner ZZN\n:::\n---\nsecret: ZZS\n---\n:::\n\nAfter ZZC\n",
            BLOCK + "--- ---\nsecret: ZZS\n---\n\nAfter ZZC\n",
            BLOCK + "\n\n  \n---\t\nsecret: ZZS\n");

    @Test
    void aDashesLineBesideABlockIsReadAsInTheUnsplitText() {
        for (String markdown : SPLIT) {
            assertThat(flatten(parser.parse(markdown).blocks())).as(markdown)
                    .isEqualTo(markdown(unsplit(markdown)))
                    .contains(new ThematicBreakNode())
                    .noneMatch(FrontMatterNode.class::isInstance);
        }
    }

    @Test
    void theTextBesideABlockIsInThePdfAndTheDocxAsInTheUnsplitText() throws Exception {
        for (String markdown : SPLIT) {
            MarkdownComposer.Rendered split = COMPOSER.render(markdown);
            MarkdownComposer.Rendered whole = COMPOSER.render(unsplit(markdown));

            String pdf = pdfText(split.toPdfBytes());
            String docx = docxText(split.toDocxBytes());
            assertThat(pdf).as("PDF of %s", markdown).isEqualTo(pdfText(whole.toPdfBytes())).contains("ZZ");
            assertThat(docx).as("DOCX of %s", markdown).isEqualTo(docxText(whole.toDocxBytes()));
            for (String word : List.of("ZZS", "ZZC", "ZZI", "ZZN")) {
                if (markdown.contains(word)) {
                    assertThat(pdf).as("PDF of %s", markdown).contains(word);
                    assertThat(docx).as("DOCX of %s", markdown).contains(word);
                }
            }
            assertThat(split.diagnostics()).isEqualTo(whole.diagnostics());
            assertThat(strictAccepts(markdown)).isEqualTo(strictAccepts(unsplit(markdown)));
        }
    }

    @Test
    void frontMatterAtTheStartOfTheDocumentIsStillRead() {
        List<MarkdownNode> blocks = parser.parse("---\ntitle: ZZT\n---\n\nBefore ZZA\n\n" + BLOCK).blocks();

        assertThat(blocks.get(0)).isInstanceOf(FrontMatterNode.class);
        assertThat(((FrontMatterNode) blocks.get(0)).first("title")).isEqualTo("ZZT");
        assertThat(blocks).hasSize(3);
    }

    @Test
    void aDocumentOfFrontMatterAndABlockKeepsBoth() {
        List<MarkdownNode> blocks = parser.parse("---\ntitle: ZZT\n---\n" + BLOCK).blocks();

        assertThat(blocks).hasSize(2);
        assertThat(((FrontMatterNode) blocks.get(0)).first("title")).isEqualTo("ZZT");
        assertThat(blocks.get(1)).isEqualTo(new CustomBlockNode("note", null, markdown("box ZZBOX\n")));
    }

    @Test
    void frontMatterAfterLeadingBlankLinesIsReadAsWithoutBlocks() {
        // Flexmark opens front matter on the first line that is not blank; pinned as it reads
        String markdown = "\n\n---\ntitle: ZZT\n---\n";

        assertThat(parser.parse(markdown).blocks()).isEqualTo(markdown(markdown));
        assertThat(((FrontMatterNode) parser.parse(markdown).blocks().get(0)).first("title")).isEqualTo("ZZT");
        List<MarkdownNode> withBlock = parser.parse(markdown + BLOCK).blocks();
        assertThat(((FrontMatterNode) withBlock.get(0)).first("title")).isEqualTo("ZZT");
        assertThat(withBlock).hasSize(2);
    }

    @Test
    void aDocumentThatStartsWithABlockHasNoFrontMatterAfterIt() {
        String markdown = BLOCK + "---\ntitle: ZZT\n---\n";

        assertThat(parser.parse(markdown).blocks()).containsExactly(
                new CustomBlockNode("note", null, markdown("box ZZBOX\n")),
                new ThematicBreakNode(), markdown("title: ZZT\n---\n").get(0));
    }

    // ------------------------------------------------------------------- "--- words"

    @Test
    void aDashesLineWithWordsIsAParagraphAsItIsWritten() {
        assertThat(parser.parse(BLOCK + "--- words *here*  \nnext [link](https://x.y)\n").blocks()).containsExactly(
                new CustomBlockNode("note", null, markdown("box ZZBOX\n")),
                text("--- words *here*"), markdown("next [link](https://x.y)\n").get(0));
        assertThat(parser.parse("::: note\n\n--- words\tand tab\nbody\n:::\n").blocks()).containsExactly(
                new CustomBlockNode("note", null, List.of(text("--- words and tab"), markdown("body\n").get(0))));
    }

    @ParameterizedTest
    @ValueSource(strings = {"---\nafter\n", "===\nafter\n", "| a | b |\n|---|---|\n| 1 | 2 |\n", "- item\n- two\n",
            "[link](https://x.y) and *stress*\n", "--- more words\nafter\n", "---\n"})
    void theLineAfterTheWordsStartsTheRestOfTheSegment(String rest) {
        List<MarkdownNode> expected = new ArrayList<>();
        expected.add(new CustomBlockNode("note", null, markdown("box ZZBOX\n")));
        expected.add(text("--- words"));
        List<MarkdownNode> afterBlock = parser.parse(BLOCK + rest).blocks();
        expected.addAll(afterBlock.subList(1, afterBlock.size()));

        assertThat(parser.parse(BLOCK + "--- words\n" + rest).blocks()).isEqualTo(expected);
        assertThat(expected).hasSizeGreaterThan(2);
    }

    @Test
    void theWordsAreShownWithSmartPunctuationOnAsTheyAreWritten() throws Exception {
        MarkdownComposer smart = MarkdownComposer.builder().theme(DefaultMarkdownTheme.light())
                .smartPunctuation(true).build();
        MarkdownComposer.Rendered rendered = smart.render(BLOCK + "--- words ZZW\n\n--- not first ZZX\n");

        assertThat(rendered.document().blocks().get(1)).isEqualTo(text("--- words ZZW"));
        assertThat(pdfText(rendered.toPdfBytes())).contains("--- words ZZW").contains("not first ZZX");
        assertThat(docxText(rendered.toDocxBytes())).contains("--- words ZZW").contains("not first ZZX");
    }

    @Test
    void aDocumentWithoutBlocksReadsDashesWithWordsAsBefore() {
        String markdown = "--- title: x\nbody\n";

        assertThat(parser.parse(markdown).blocks()).isEqualTo(markdown(markdown));
    }

    private static boolean strictAccepts(String markdown) {
        try {
            STRICT.render(markdown).toPdfBytes();
            return true;
        } catch (RuntimeException refused) {
            return false;
        }
    }

    static String pdfText(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document).strip();
        }
    }

    /** The DOCX body's text: each {@code w:t} run's text, XML entities and no-break spaces read, joined by spaces. */
    static String docxText(byte[] docx) throws IOException {
        Matcher run = Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>").matcher(docxXml(docx));
        StringBuilder text = new StringBuilder();
        while (run.find()) {
            text.append(run.group(1).replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
                    .replace("&apos;", "'").replace("&amp;", "&").replace('\u00A0', ' ')).append(' ');
        }
        return text.toString();
    }

    private static String docxXml(byte[] docx) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new AssertionError("no word/document.xml");
    }
}
