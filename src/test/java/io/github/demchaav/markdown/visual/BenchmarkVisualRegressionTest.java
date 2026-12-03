package io.github.demchaav.markdown.visual;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.PDPageContentStream.AppendMode;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Compares every page of the rendering benchmark, in the default light and dark themes, with the PNG
 * baselines in {@code src/test/resources/visual-baselines/}; see {@link PageImageBaselines} for the
 * settings and for how to accept a changed page.
 *
 * <p>The baselines are today's output, not a picture of correct output. They hold the benchmark's known
 * defects as they render now (for example {@code ?} in place of the Cyrillic, Arabic, Japanese and
 * hryvnia characters, and the table row lines that the benchmark harness lists), and those stay listed
 * as known failures by {@code BenchmarkCorpusTest}. Fixing one of them changes pages here too: that is a
 * reviewed baseline update, made with the approve switch.</p>
 *
 * <p>The planted-defect tests change one page of the rendered PDF, never the library or the benchmark,
 * and require the comparison to fail on that page only.</p>
 */
class BenchmarkVisualRegressionTest {

    private static final Map<String, byte[]> PDF = new HashMap<>();

    @TempDir
    Path diffs;

    private static byte[] pdf(String theme) {
        return PDF.computeIfAbsent(theme, BenchmarkPdf::render).clone();
    }

    private static String name(String theme) {
        return "benchmark-" + theme;
    }

    /**
     * The repository's baselines, writing the review images into a temporary folder. Skipped while
     * baselines are being approved: the planted tests compare against the baselines being replaced.
     */
    private PageImageBaselines planted() {
        Assumptions.assumeFalse(PageImageBaselines.approveRequested(), "baselines are being approved");
        return new PageImageBaselines(PageImageBaselines.inRepository().baselines(), diffs, false);
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void everyBenchmarkPageMatchesItsBaseline(String theme) throws IOException {
        PageImageBaselines baselines = PageImageBaselines.inRepository();
        List<BufferedImage> pages = baselines.render(pdf(theme));

        assertThat(baselines.lastFonts().served()).as("the base-14 faces the benchmark draws come from pinned files")
                .containsOnlyKeys("Helvetica", "Helvetica-Bold", "Helvetica-Oblique", "Helvetica-BoldOblique",
                        "Courier", "Courier-Bold");
        baselines.assertMatches(name(theme), pages);
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void aShiftedPageIsCaught(String theme) throws IOException {
        byte[] shifted = edit(pdf(theme), 1, (document, page) -> wrap(document, page,
                stream -> transform(stream, Matrix.getTranslateInstance(0.5f, 0))));

        assertFailsOnPage(theme, planted().render(shifted), 2);
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void aClippedLineIsCaught(String theme) throws IOException {
        byte[] original = pdf(theme);
        Located line = find(original, "Mixed formatting");
        float pageHeight = pageHeight(original, line.page());
        float baselineFromBottom = pageHeight - line.first().getYDirAdj();
        float left = line.first().getXDirAdj();
        float right = line.last().getXDirAdj() + line.last().getWidthDirAdj();
        // Hides a 1 pt strip at x-height across the words, as a too-tight clip would.
        byte[] clipped = edit(original, line.page(), (document, page) -> wrap(document, page, stream -> {
            PDRectangle box = page.getMediaBox();
            stream.addRect(box.getLowerLeftX(), box.getLowerLeftY(), box.getWidth(), box.getHeight());
            stream.addRect(left, baselineFromBottom + 3, right - left, 1);
            stream.clipEvenOdd();
        }));

        assertFailsOnPage(theme, planted().render(clipped), line.page() + 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void aMissingGlyphIsCaught(String theme) throws IOException {
        byte[] original = pdf(theme);
        Located price = find(original, "£100.50");
        TextPosition stop = price.positions().get(4);
        assertThat(stop.getUnicode()).isEqualTo(".");
        float baselineFromBottom = pageHeight(original, price.page()) - stop.getYDirAdj();
        // Clips away the full stop's box only, so that one glyph is not drawn and nothing else moves.
        byte[] missing = edit(original, price.page(), (document, page) -> wrap(document, page, stream -> {
            PDRectangle box = page.getMediaBox();
            stream.addRect(box.getLowerLeftX(), box.getLowerLeftY(), box.getWidth(), box.getHeight());
            stream.addRect(stop.getXDirAdj(), baselineFromBottom - 1, stop.getWidthDirAdj(), stop.getHeightDir() + 1);
            stream.clipEvenOdd();
        }));

        assertFailsOnPage(theme, planted().render(missing), price.page() + 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"light", "dark"})
    void aLostTrailingPageIsCaught(String theme) throws IOException {
        byte[] original = pdf(theme);
        int pages = pageCount(original);
        byte[] shorter = edit(original, -1, (document, page) -> document.removePage(document.getNumberOfPages() - 1));

        PageImageBaselines baselines = planted();
        List<BufferedImage> rendered = baselines.render(shorter);

        assertThatThrownBy(() -> baselines.assertMatches(name(theme), rendered))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(name(theme) + " has " + pages + " baseline page(s) but " + (pages - 1)
                        + " page(s) were rendered")
                .hasMessageContaining("page " + pages + " (" + name(theme) + "-page-" + (pages - 1)
                        + ".png): not rendered");
    }

    @Test
    void anExtraPageIsCaught() throws IOException {
        byte[] original = pdf("light");
        int pages = pageCount(original);
        byte[] longer = edit(original, -1, (document, page) ->
                document.addPage(new PDPage(document.getPage(0).getMediaBox())));

        PageImageBaselines baselines = planted();
        List<BufferedImage> rendered = baselines.render(longer);

        assertThatThrownBy(() -> baselines.assertMatches(name("light"), rendered))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(name("light") + " has " + pages + " baseline page(s) but " + (pages + 1)
                        + " page(s) were rendered")
                .hasMessageContaining("page " + (pages + 1) + " (" + name("light") + "-page-" + pages
                        + ".png): no baseline");
    }

    private static int pageCount(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        }
    }

    private void assertFailsOnPage(String theme, List<BufferedImage> pages, int pageNumber) {
        String file = name(theme) + "-page-" + (pageNumber - 1);
        assertThatThrownBy(() -> planted().assertMatches(name(theme), pages))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("page " + pageNumber + " (" + file + ".png): size=")
                .hasMessageContaining("tolerance 6, budget 0")
                .satisfies(e -> assertThat(e.getMessage().split("\n  page ", -1))
                        .as("only the planted page differs").hasSize(2));
        assertThat(diffs.resolve(name(theme)))
                .isDirectoryContaining("glob:**/" + file + ".expected.png")
                .isDirectoryContaining("glob:**/" + file + ".actual.png")
                .isDirectoryContaining("glob:**/" + file + ".diff.png");
    }

    // ---------------------------------------------------------------- planting

    @FunctionalInterface
    private interface PageEdit {
        void apply(PDDocument document, PDPage page) throws IOException;
    }

    @FunctionalInterface
    private interface StreamEdit {
        void apply(PDPageContentStream stream) throws IOException;
    }

    /** Applies {@code edit} to page {@code index} (or to the document, for -1) and saves the result. */
    private static byte[] edit(byte[] pdf, int index, PageEdit edit) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            edit.apply(document, index < 0 ? null : document.getPage(index));
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            document.save(out);
            return out.toByteArray();
        }
    }

    /** Runs {@code before} ahead of the page's own content, inside a saved graphics state. */
    private static void wrap(PDDocument document, PDPage page, StreamEdit before) throws IOException {
        try (PDPageContentStream pre = new PDPageContentStream(document, page, AppendMode.PREPEND, true)) {
            pre.saveGraphicsState();
            before.apply(pre);
        }
        try (PDPageContentStream post = new PDPageContentStream(document, page, AppendMode.APPEND, true)) {
            post.restoreGraphicsState();
        }
    }

    private static void transform(PDPageContentStream stream, Matrix matrix) throws IOException {
        stream.transform(matrix);
    }

    private static float pageHeight(byte[] pdf, int index) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDRectangle box = document.getPage(index).getMediaBox();
            return box.getLowerLeftY() + box.getHeight();
        }
    }


    /** Where some text is drawn: its page and the position of each of its characters. */
    private record Located(int page, List<TextPosition> positions) {
        TextPosition first() {
            return positions.get(0);
        }

        TextPosition last() {
            return positions.get(positions.size() - 1);
        }
    }

    /** The first place {@code text} is drawn, in reading order. */
    private static Located find(byte[] pdf, String text) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                List<TextPosition> glyphs = new ArrayList<>();
                PDFTextStripper stripper = new PDFTextStripper() {
                    @Override
                    protected void writeString(String line, List<TextPosition> positions) {
                        glyphs.addAll(positions);
                    }
                };
                stripper.setStartPage(page + 1);
                stripper.setEndPage(page + 1);
                stripper.getText(document);
                StringBuilder drawn = new StringBuilder();
                List<TextPosition> byChar = new ArrayList<>();
                for (TextPosition glyph : glyphs) {
                    drawn.append(glyph.getUnicode());
                    for (int i = 0; i < glyph.getUnicode().length(); i++) {
                        byChar.add(glyph);
                    }
                }
                int at = drawn.indexOf(text);
                if (at >= 0) {
                    return new Located(page, byChar.subList(at, at + text.length()));
                }
            }
        }
        throw new IllegalStateException("'" + text + "' is not drawn in the benchmark PDF");
    }
}
