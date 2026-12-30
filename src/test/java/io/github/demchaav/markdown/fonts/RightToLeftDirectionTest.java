package io.github.demchaav.markdown.fonts;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import io.github.demchaav.markdown.theme.tokens.PageTokens;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/**
 * A paragraph, a heading and a table cell run the way their first strong letter does: one that
 * opens with Arabic is laid out right to left, so it sits at the right edge and its closing full
 * stop is drawn on the reading side, at its left end. A line that opens with Latin, or with a
 * digit before its Latin, stays left to right. The DOCX marks the same paragraphs {@code w:bidi}.
 *
 * <p>A list item's first paragraph is the limit: the engine lays a list out left to right
 * whatever its text, so its marker stays on the left and an Arabic item ends with its full stop
 * on the right; a later paragraph of the item follows its own first letter. The columns of a
 * table keep their order: the first column stays at the left.</p>
 */
class RightToLeftDirectionTest {

    private static final MarkdownTheme THEME = EmbeddedFontsTheme.light();
    private static final PageTokens PAGE = THEME.tokens().page();
    private static final double LEFT = PAGE.margin().left();
    private static final double RIGHT = PAGE.margin().left() + PAGE.contentWidth();

    /**
     * Arabic words of letters that are not repeated, so each glyph is found once. No lam-alef:
     * a ligature reads back as two letters in one glyph, which the letter lookups would miss.
     */
    private static final String FIRST = "كتب";
    private static final String SECOND = "سمع";

    @Test
    void anArabicParagraphSitsAtTheRightWithItsFullStopOnTheLeft() throws Exception {
        List<Line> lines = lines(render(FIRST + " " + SECOND + ".\n"));
        Line paragraph = only(lines);
        assertThat(paragraph.right()).as("the paragraph ends at the right edge").isCloseTo(RIGHT, within(2.0));
        assertThat(paragraph.left()).as("and starts well in from the left").isGreaterThan(LEFT + 200);
        assertThat(paragraph.x(".")).as("the full stop left of every letter")
                .isLessThan(paragraph.minX(FIRST + SECOND));
        assertThat(paragraph.x("ك")).as("the first word rightmost").isGreaterThan(paragraph.x("س"));
    }

    @Test
    void anArabicHeadingSitsAtTheRight() throws Exception {
        Line heading = only(lines(render("# " + FIRST + " " + SECOND + "\n")));
        assertThat(heading.right()).isCloseTo(RIGHT, within(2.0));
        assertThat(heading.left()).isGreaterThan(LEFT + 100);
    }

    @Test
    void aLineThatOpensWithLatinStaysLeftToRight() throws Exception {
        // the benchmark's mixed line: Latin first, so the paragraph runs left to right
        Line mixed = only(lines(render("Arabic: " + FIRST + " " + SECOND + ".\n")));
        assertThat(mixed.left()).as("starts at the left edge").isCloseTo(LEFT, within(1.0));
        assertThat(mixed.x("A")).isLessThan(mixed.minX(FIRST + SECOND));
        assertThat(mixed.x(".")).as("the full stop after the Arabic run, on the right")
                .isGreaterThan(mixed.maxX(FIRST + SECOND) - 0.01);
        assertThat(mixed.right()).isLessThan(RIGHT - 200);
    }

    @Test
    void aLineThatOpensWithADigitThenLatinStaysLeftToRight() throws Exception {
        // a digit is not a strong letter: the first strong one is the Latin, after it
        Line line = only(lines(render("(42) Price " + FIRST + ".\n")));
        assertThat(line.left()).isCloseTo(LEFT, within(1.0));
        assertThat(line.x("P")).isLessThan(line.minX(FIRST));
    }

    @Test
    void anArabicCellSitsAtTheRightOfItsCellAndALatinOneAtTheLeft() throws Exception {
        String md = "| Name | Value |\n|---|---|\n| " + FIRST + ". | Latin |\n";
        List<Line> lines = lines(render(md));
        Line row = lines.stream().filter(l -> l.has("ك")).findFirst().orElseThrow();
        Line header = lines.stream().filter(l -> l.has("N")).findFirst().orElseThrow();
        double secondColumn = header.x("V");
        // the Arabic cell is the first column's: it ends just short of the second column's text
        assertThat(row.maxX(FIRST)).as("right of its cell").isGreaterThan(secondColumn - 30)
                .isLessThan(secondColumn);
        assertThat(row.x(".")).as("its full stop on the left").isLessThan(row.minX(FIRST));
        // the Latin cell keeps the left of its column: the same x as its header
        assertThat(row.x("L")).isCloseTo(secondColumn, within(0.5));
        // the columns keep their order: the first column stays at the left
        assertThat(header.x("N")).isCloseTo(LEFT, within(20.0)).isLessThan(secondColumn);
    }

    @Test
    void anAlignedColumnKeepsItsAlignmentWhateverTheDirection() throws Exception {
        // a column the author aligns left stays left: only an unaligned one takes the direction's side
        String md = "| Name | Value |\n|:---|---|\n| " + FIRST + ". | x |\n";
        Line row = lines(render(md)).stream().filter(l -> l.has("ك")).findFirst().orElseThrow();
        assertThat(row.left()).isCloseTo(LEFT, within(20.0));
        assertThat(row.x(".")).as("still right to left inside").isLessThan(row.minX(FIRST));
    }

    /** The engine has no direction for a list: an Arabic item stays left to right. */
    @Test
    void anArabicListItemStaysLeftToRightEngineLimit() throws Exception {
        Line item = only(lines(render("- " + FIRST + " " + SECOND + ".\n")));
        assertThat(item.left()).as("marker and text at the left").isLessThan(LEFT + 40);
        assertThat(item.x(".")).as("the full stop on the right, as left to right puts it")
                .isGreaterThan(item.maxX(FIRST + SECOND) - 0.01);
    }

    /**
     * Only an item's first paragraph is the engine's list text. A later paragraph of the item is
     * an ordinary paragraph indented to the item's text, so one that opens with Arabic runs right
     * to left and sits at the right, while the first stays left to right beside its marker.
     */
    @Test
    void aLaterParagraphOfAListItemFollowsItsOwnFirstLetter() throws Exception {
        List<Line> lines = lines(render("- " + FIRST + ".\n\n  " + SECOND + ".\n"));
        assertThat(lines).hasSize(2);
        Line first = lines.get(0);
        Line later = lines.get(1);
        assertThat(first.left()).isLessThan(LEFT + 40);
        assertThat(first.x(".")).isGreaterThan(first.maxX(FIRST) - 0.01);
        assertThat(later.right()).isCloseTo(RIGHT, within(2.0));
        assertThat(later.x(".")).isLessThan(later.minX(SECOND));
    }

    @Test
    void theDocxMarksTheRightToLeftParagraphsAndOnlyThem() throws Exception {
        String md = "# " + FIRST + "\n\n" + SECOND + ".\n\nArabic: " + FIRST + ".\n\n- " + SECOND + ".\n\n"
                + "| A | B |\n|---|---|\n| " + FIRST + " | Latin |\n";
        String document = documentXml(MarkdownComposer.create(THEME).render(md).toDocxBytes());
        List<String> bidi = new ArrayList<>();
        List<String> plain = new ArrayList<>();
        Matcher paragraphs = Pattern.compile("<w:p[ >].*?</w:p>").matcher(document);
        while (paragraphs.find()) {
            String p = paragraphs.group();
            StringBuilder text = new StringBuilder();
            Matcher t = Pattern.compile("<w:t(?:\\s[^>]*)?>([^<]*)</w:t>").matcher(p);
            while (t.find()) {
                text.append(t.group(1));
            }
            if (text.isEmpty()) {
                continue;
            }
            if (p.contains("<w:bidi/>")) {
                assertThat(p).as("its runs are marked right to left too").contains("<w:rtl/>");
                bidi.add(text.toString());
            } else {
                plain.add(text.toString());
            }
        }
        assertThat(bidi).containsExactlyInAnyOrder(FIRST, SECOND + ".", FIRST);
        assertThat(plain).contains("Arabic: " + FIRST + ".", SECOND + ".", "A", "B", "Latin");
    }

    @Test
    void aDocumentWithoutARightToLeftParagraphHasNoBidiInItsDocx() throws Exception {
        String md = "# Title\n\nArabic: " + FIRST + ".\n\n42 is " + SECOND + ".\n\n| A | B |\n|---|---|\n| x " + FIRST
                + " | 1 |\n";
        assertThat(documentXml(MarkdownComposer.create(THEME).render(md).toDocxBytes()))
                .doesNotContain("<w:bidi");
    }

    // ------------------------------------------------------------------ helpers

    private static byte[] render(String markdown) {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(THEME).render(markdown);
        assertThat(rendered.diagnostics()).isEmpty();
        return rendered.toPdfBytes();
    }

    private static String documentXml(byte[] docx) throws IOException {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        throw new IllegalStateException("no word/document.xml");
    }

    private static Line only(List<Line> lines) {
        assertThat(lines).as("one line of text").hasSize(1);
        return lines.get(0);
    }

    /** The drawn glyphs of the first page, grouped by baseline, top to bottom. */
    private static List<Line> lines(byte[] pdf) throws IOException {
        List<Glyph> glyphs = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper reader = new PDFTextStripper() {
                @Override
                protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement)
                        throws IOException {
                    RenderingMode mode = getGraphicsState().getTextState().getRenderingMode();
                    String text = font.toUnicode(code);
                    if ((mode.isFill() || mode.isStroke()) && text != null && !text.isBlank()) {
                        glyphs.add(new Glyph(text, matrix.getTranslateX(),
                                displacement.getX() * matrix.getScalingFactorX(), matrix.getTranslateY()));
                    }
                    super.showGlyph(matrix, font, code, displacement);
                }
            };
            reader.setStartPage(1);
            reader.setEndPage(1);
            reader.writeText(document, new StringWriter());
        }
        List<Line> lines = new ArrayList<>();
        for (Glyph glyph : glyphs) {
            Line line = lines.stream().filter(l -> Math.abs(l.y - glyph.y()) < 3).findFirst().orElse(null);
            if (line == null) {
                line = new Line(glyph.y(), new ArrayList<>());
                lines.add(line);
            }
            line.glyphs.add(glyph);
        }
        lines.sort((a, b) -> Double.compare(b.y, a.y));
        return lines;
    }

    private record Glyph(String text, double x, double width, double y) {
    }

    private record Line(double y, List<Glyph> glyphs) {
        boolean has(String letter) {
            return glyphs.stream().anyMatch(g -> g.text().equals(letter));
        }

        double left() {
            return glyphs.stream().mapToDouble(Glyph::x).min().orElseThrow();
        }

        double right() {
            return glyphs.stream().mapToDouble(g -> g.x() + g.width()).max().orElseThrow();
        }

        double x(String letter) {
            List<Glyph> found = glyphs.stream().filter(g -> g.text().equals(letter)).toList();
            assertThat(found).as("glyphs of " + letter).hasSize(1);
            return found.get(0).x();
        }

        double minX(String letters) {
            return of(letters).stream().mapToDouble(Glyph::x).min().orElseThrow();
        }

        double maxX(String letters) {
            return of(letters).stream().mapToDouble(g -> g.x() + g.width()).max().orElseThrow();
        }

        private List<Glyph> of(String letters) {
            List<Glyph> found = glyphs.stream().filter(g -> letters.contains(g.text())).toList();
            assertThat(found).as("glyphs of " + letters).isNotEmpty();
            return found;
        }
    }
}
