package io.github.demchaav.markdown.linebreaks;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A hard line break — two trailing spaces, a backslash or {@code <br>} — starts a new line in the
 * same block: in the PDF the next word starts one wrapped line lower, at the left edge wrapped
 * lines of the block start from, and in the DOCX the block's paragraph holds exactly one
 * {@code w:br} for it. A soft break (a plain source newline) stays a space of the text around it.
 */
class LineBreaksTest {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final Offset<Double> HALF_POINT = Offset.offset(0.5);
    private static final String WORDS = "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu "
            + "nu xi omicron pi rho sigma tau upsilon phi chi psi omega";

    /** One way of writing a hard break, as the source between the two words. */
    enum Kind {
        SPACES("  \n"), BACKSLASH("\\\n"), HTML("<br>");

        final String source;

        Kind(String source) {
            this.source = source;
        }
    }

    /** A block that can hold a hard break, as Markdown around {@code FIRST<break>SECOND}. */
    enum Place {
        PARAGRAPH("", ""),
        LIST_ITEM("- ", "  "),
        QUOTE("> ", "> "),
        HEADING("## ", null),
        SETEXT_HEADING("", "", "\n===\n"),
        TABLE_CELL("| H | K |\n|---|---|\n| ", null, " | x |\n"),
        FOOTNOTE("Note[^n].\n\n[^n]: ", "    ");

        final String start;
        /** What the second source line starts with, or {@code null} when the block is one source line. */
        final String continuation;
        /** What closes the block after its text. */
        final String end;

        Place(String start, String continuation) {
            this(start, continuation, "\n");
        }

        Place(String start, String continuation, String end) {
            this.start = start;
            this.continuation = continuation;
            this.end = end;
        }

        String markdown(Kind kind) {
            String breakSource = continuation == null || kind == Kind.HTML ? "<br>" : kind.source + continuation;
            return "Lead paragraph.\n\n" + block("FIRST" + breakSource + "SECOND");
        }

        /**
         * The same document with a second block of this kind whose text the page wraps: the
         * place and distance of a wrapped line, to compare a hard-broken one with.
         */
        String withWrappedBlock(Kind kind) {
            String wrapped = switch (this) {
                case TABLE_CELL -> "| WA " + WORDS + " " + WORDS + " WZ | x |\n";
                case FOOTNOTE -> "Other[^w].\n\n[^w]: WA " + WORDS + " " + WORDS + " WZ\n";
                default -> block("WA " + WORDS + " " + WORDS + " WZ");
            };
            return markdown(kind) + (this == TABLE_CELL ? wrapped : "\n" + wrapped);
        }

        private String block(String text) {
            return start + text + end;
        }

        /**
         * Whether the block can write a hard break this way; one-line blocks (an ATX heading, a
         * table cell) only take {@code <br>}.
         */
        boolean takes(Kind kind) {
            return continuation != null || kind == Kind.HTML;
        }
    }

    static Stream<Object[]> breaks() {
        List<Object[]> out = new ArrayList<>();
        for (Place place : Place.values()) {
            for (Kind kind : Kind.values()) {
                if (place.takes(kind)) {
                    out.add(new Object[] {place, kind});
                }
            }
        }
        return out.stream();
    }

    /**
     * The line a hard break starts is placed like the line the page wraps to in a block of the
     * same kind: one wrapped line's distance below, at the left edge wrapped lines start from.
     * (Where that edge is in a list item or a footnote is the hanging indent's business, not the
     * break's; this checks only that a break and a wrap agree.)
     */
    @ParameterizedTest(name = "{1} in a {0}")
    @MethodSource("breaks")
    void aHardBreakStartsALineLikeAWrappedOneInPdf(Place place, Kind kind) {
        List<Glyph> glyphs = glyphs(pdf(place.withWrappedBlock(kind)));
        Glyph first = first(glyphs, "FIRST");
        Glyph second = first(glyphs, "SECOND");
        Glyph wrapStart = first(glyphs, "WA");
        Glyph wrapped = lineStart(glyphs, glyphs.indexOf(wrapStart));

        assertThat(second.page()).isEqualTo(first.page());
        assertThat(second.baseline() - first.baseline()).as("SECOND is one wrapped line below FIRST")
                .isCloseTo(wrapped.baseline() - wrapStart.baseline(), HALF_POINT);
        assertThat(second.x()).as("SECOND starts where a wrapped line does").isCloseTo(wrapped.x(), HALF_POINT);
    }

    /** The first glyph of the line after the one {@code from} is on. */
    private static Glyph lineStart(List<Glyph> glyphs, int from) {
        double baseline = glyphs.get(from).baseline();
        for (int i = from + 1; i < glyphs.size(); i++) {
            if (glyphs.get(i).baseline() > baseline + 1 && !glyphs.get(i).text().isBlank()) {
                return glyphs.get(i);
            }
        }
        throw new AssertionError("no line after " + glyphs.get(from));
    }

    @ParameterizedTest(name = "{1} in a {0}")
    @MethodSource("breaks")
    void aHardBreakIsOneLineBreakInOneDocxParagraph(Place place, Kind kind) {
        Element paragraph = paragraphWith(docx(place.markdown(kind)), "FIRST");

        assertThat(paragraph.getTextContent()).as("one paragraph holds both lines").contains("SECOND");
        assertThat(paragraph.getElementsByTagNameNS(W, "br").getLength()).as("line breaks").isEqualTo(1);
        String xml = paragraphXml(paragraph);
        assertThat(xml.indexOf("FIRST")).isLessThan(xml.indexOf("<w:br"));
        assertThat(xml.indexOf("<w:br")).isLessThan(xml.indexOf("SECOND"));
    }

    /** Two breaks in a row are two lines, each one wrapped line below the last. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("kinds")
    void consecutiveHardBreaksAreEvenlySpaced(Kind kind) {
        List<Glyph> glyphs = glyphs(pdf("WA " + WORDS + " WZ\n\nFIRST" + kind.source + "SECOND"
                + kind.source + "THIRD\n"));

        double wrapped = first(glyphs, "WZ").baseline() - first(glyphs, "WA").baseline();
        assertThat(wrapped).as("the long paragraph wraps once").isGreaterThan(5);
        assertThat(first(glyphs, "SECOND").baseline() - first(glyphs, "FIRST").baseline()).isCloseTo(wrapped, HALF_POINT);
        assertThat(first(glyphs, "THIRD").baseline() - first(glyphs, "SECOND").baseline()).isCloseTo(wrapped, HALF_POINT);
    }

    static Stream<Kind> kinds() {
        return Stream.of(Kind.values());
    }

    @Test
    void aSoftBreakStaysASpaceOnTheSameLine() {
        String markdown = "FIRST\nSECOND\n";
        List<Glyph> glyphs = glyphs(pdf(markdown));
        Element paragraph = paragraphWith(docx(markdown), "FIRST");

        assertThat(first(glyphs, "SECOND").baseline()).isCloseTo(first(glyphs, "FIRST").baseline(), HALF_POINT);
        assertThat(paragraph.getElementsByTagNameNS(W, "br").getLength()).as("line breaks").isZero();
        assertThat(paragraph.getTextContent()).isEqualTo("FIRST SECOND");
    }

    /** The space a soft break becomes is as wide as a typed space of the body text. */
    @Test
    void aSoftBreakIsABodySpaceInPdf() {
        List<Glyph> glyphs = glyphs(pdf("TYPED SPACE\n\nSOFT\nSPACE\n"));

        assertThat(spaceAfter(glyphs, "SOFT").width()).isCloseTo(spaceAfter(glyphs, "TYPED").width(), Offset.offset(0.01));
        assertThat(spaceAfter(glyphs, "SOFT").size()).isCloseTo(spaceAfter(glyphs, "TYPED").size(), Offset.offset(0.01));
    }

    /**
     * A paragraph wrapped by soft breaks in the source has the line spacing of one wrapped by the
     * page: every line of it is one wrapped line below the one before.
     */
    @Test
    void softWrappedLinesAreSpacedLikeWrappedLinesInPdf() {
        String soft = WORDS.replace(" gamma ", " gamma\n").replace(" kappa ", " kappa\n").replace(" rho ", " rho\n");
        List<Glyph> glyphs = glyphs(pdf("WA " + WORDS + " WZ\n\nVA " + soft + " " + soft + " VZ\n"));

        double wrapped = first(glyphs, "WZ").baseline() - first(glyphs, "WA").baseline();
        assertThat(wrapped).as("the reference paragraph wraps once").isGreaterThan(5);
        Glyph line = first(glyphs, "VA");
        double last = first(glyphs, "VZ").baseline();
        int lines = 0;
        while (line.baseline() < last - 1) {
            Glyph next = lineStart(glyphs, glyphs.indexOf(line));
            assertThat(next.baseline() - line.baseline()).as("pitch after line %d", lines + 1)
                    .isCloseTo(wrapped, HALF_POINT);
            line = next;
            lines++;
        }
        assertThat(lines).as("line pitches checked").isGreaterThanOrEqualTo(1);
    }

    /** In Word, the soft-wrapped paragraph sets the exact line height of the page-wrapped one. */
    @Test
    void softWrappedLinesAreSpacedLikeWrappedLinesInDocx() {
        String soft = WORDS.replace(" gamma ", " gamma\n").replace(" kappa ", " kappa\n").replace(" rho ", " rho\n");
        byte[] docx = docx("Lead paragraph.\n\nWA " + WORDS + " WZ\n\nVA " + soft + " VZ\n");

        assertThat(exactLine(paragraphWith(docx, "VA"))).isEqualTo(exactLine(paragraphWith(docx, "WA")));
    }

    /**
     * The space a soft break becomes takes the style of the text around it: in DOCX every run of
     * the paragraph has the same run properties, the space's included (no stray default-size run),
     * and inside a link the space is part of the link.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("softBreaksInStyledText")
    void aSoftBreakSpaceTakesTheSurroundingStyleInDocx(String markdown) {
        Element paragraph = paragraphWith(docx(markdown), "SOFT");
        NodeList runs = paragraph.getElementsByTagNameNS(W, "r");
        assertThat(paragraph.getTextContent()).isEqualTo("SOFT SPACE");
        assertThat(runs.getLength()).as("runs").isPositive();
        String style = runProperties((Element) runs.item(0));
        for (int i = 1; i < runs.getLength(); i++) {
            assertThat(runProperties((Element) runs.item(i))).as("run %d of %s", i, paragraphXml(paragraph))
                    .isEqualTo(style);
        }
        if (markdown.contains("](https:") || markdown.contains("](#")) {
            NodeList links = paragraph.getElementsByTagNameNS(W, "hyperlink");
            int linked = 0;
            for (int i = 0; i < links.getLength(); i++) {
                linked += links.item(i).getTextContent().length();
            }
            assertThat(linked).as("linked characters of %s", paragraphXml(paragraph)).isEqualTo("SOFT SPACE".length());
        }
    }

    static Stream<String> softBreaksInStyledText() {
        return Stream.of(
                "SOFT\nSPACE\n",
                "**SOFT\nSPACE**\n",
                "*SOFT\nSPACE*\n",
                "~~SOFT\nSPACE~~\n",
                "[SOFT\nSPACE](https://example.org)\n",
                "# Target\n\n[SOFT\nSPACE](#target)\n",
                "[SOFT\nSPACE](page.md)\n");
    }

    /** A hard break next to bold text, a link and inline code still breaks the line, once. */
    @ParameterizedTest(name = "{0}")
    @MethodSource("neighbours")
    void aHardBreakNextToStyledTextBreaksOnce(String markdown) {
        List<Glyph> glyphs = glyphs(pdf(markdown));
        Element paragraph = paragraphWith(docx(markdown), "FIRST");

        assertThat(first(glyphs, "SECOND").baseline()).isGreaterThan(first(glyphs, "FIRST").baseline() + 5);
        assertThat(paragraph.getElementsByTagNameNS(W, "br").getLength()).isEqualTo(1);
    }

    static Stream<String> neighbours() {
        return Stream.of(
                "**FIRST**  \n**SECOND**\n",
                "[FIRST](https://example.org)\\\n[SECOND](https://example.org)\n",
                "`FIRST`<br>`SECOND`\n",
                "*FIRST*\\\nSECOND\n");
    }

    // --- PDF ---------------------------------------------------------------------------------

    /** One drawn character: page (from 1), text, left edge, baseline (y grows down), width and size. */
    record Glyph(int page, String text, double x, double baseline, double width, double size) {
    }

    private static Glyph first(List<Glyph> glyphs, String word) {
        StringBuilder text = new StringBuilder();
        glyphs.forEach(g -> text.append(g.text()));
        int at = text.indexOf(word);
        assertThat(at).as("drawn: %s", word).isNotNegative();
        return glyphs.get(at);
    }

    private static Glyph spaceAfter(List<Glyph> glyphs, String word) {
        Glyph space = glyphs.get(glyphs.indexOf(first(glyphs, word)) + word.length());
        assertThat(space.text()).as("a space after %s", word).isEqualTo(" ");
        return space;
    }

    private static List<Glyph> glyphs(byte[] pdf) {
        List<Glyph> out = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    out.add(new Glyph(getCurrentPageNo(), p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(),
                            p.getWidthDirAdj(), p.getFontSizeInPt()));
                }
            };
            stripper.getText(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    // --- DOCX --------------------------------------------------------------------------------

    private static Element paragraphWith(byte[] docx, String text) {
        Document document;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(
                    documentXml(docx).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("not readable: word/document.xml", e);
        }
        NodeList paragraphs = document.getElementsByTagNameNS(W, "p");
        Element found = null;
        for (int i = 0; i < paragraphs.getLength(); i++) {
            if (paragraphs.item(i).getTextContent().contains(text)) {
                assertThat(found).as("one DOCX paragraph holds %s", text).isNull();
                found = (Element) paragraphs.item(i);
            }
        }
        assertThat(found).as("a DOCX paragraph holds %s", text).isNotNull();
        return found;
    }

    private static int exactLine(Element paragraph) {
        NodeList spacing = paragraph.getElementsByTagNameNS(W, "spacing");
        assertThat(spacing.getLength()).as("paragraph spacing").isPositive();
        Element first = (Element) spacing.item(0);
        assertThat(first.getAttributeNS(W, "lineRule")).isEqualTo("exact");
        return Integer.parseInt(first.getAttributeNS(W, "line"));
    }

    /** A run's properties as XML, or an empty string when it has none. */
    private static String runProperties(Element run) {
        NodeList properties = run.getElementsByTagNameNS(W, "rPr");
        return properties.getLength() == 0 ? "" : paragraphXml((Element) properties.item(0));
    }

    private static String paragraphXml(Element paragraph) {
        try {
            Transformer transformer = TransformerFactory.newInstance().newTransformer();
            StringWriter writer = new StringWriter();
            transformer.transform(new DOMSource(paragraph), new StreamResult(writer));
            return writer.toString().replaceAll("<(/?)\\w+:", "<$1w:");
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String documentXml(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        throw new AssertionError("no word/document.xml");
    }

    private static byte[] pdf(String markdown) {
        return MarkdownComposer.builder().build().render(markdown).toPdfBytes();
    }

    private static byte[] docx(String markdown) {
        return MarkdownComposer.builder().build().render(markdown).toDocxBytes();
    }
}
