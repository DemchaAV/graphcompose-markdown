package io.github.demchaav.markdown.composer;

import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.exceptions.AtomicNodeTooLargeException;
import com.demcha.compose.document.layout.LayoutGraph;
import com.demcha.compose.document.layout.PlacedFragment;
import com.demcha.compose.document.layout.payloads.TableRowFragmentPayload;
import io.github.demchaav.markdown.diagnostics.ClippedContent;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.RemovedCharacter;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.AcademicTheme;
import io.github.demchaav.markdown.theme.packs.BusinessReportTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import io.github.demchaav.markdown.theme.packs.GitHubTheme;
import io.github.demchaav.markdown.theme.packs.MinimalTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * Content a page cuts off at its bottom edge, a table row taller than a page, is reported as
 * {@link ClippedContent}: one per cut row, with its page, its source line and its first words;
 * refused in strict mode by PDF and page-image output before anything is written; and never
 * reported for a document that loses nothing.
 */
class ClippedContentTest {

    /** {@code count} words of one width each: {@code word0000 word0001 …}. */
    private static String words(int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(String.format("word%04d ", i));
        }
        return text.toString().strip();
    }

    /** A cell this long is a row taller than a page. */
    private static final String TALL = words(1500);

    /**
     * With the default theme, a row of {@code | <n words> | s |} on its own page: 424 words end
     * it in the bottom margin, above the page's edge; 425 words take one more line, which runs
     * past the edge. Each test checks its premise on the layout.
     */
    private static final int ENDS_IN_THE_MARGIN = 424;
    private static final int ONE_LINE_PAST_THE_EDGE = 425;

    /** A private-use character, which every output removes ({@code RemovedCharacter}). */
    private static final String PRIVATE_USE = Character.toString(0xE000);

    private static MarkdownComposer composer(boolean strict) {
        return MarkdownComposer.builder().strictMode(strict).build();
    }

    private static List<ClippedContent> clipped(List<MarkdownDiagnostic> diagnostics) {
        return diagnostics.stream()
                .filter(ClippedContent.class::isInstance)
                .map(ClippedContent.class::cast)
                .toList();
    }

    private static ClippedContent onlyCut(String markdown) {
        List<MarkdownDiagnostic> found = composer(false).render(markdown).diagnostics();
        assertThat(found).as("only the cut row is reported").hasSize(1);
        return clipped(found).get(0);
    }

    @Test
    void aTallRowIsReportedWithItsPageItsLineAndItsFirstWords() {
        ClippedContent cut = onlyCut("# T\n\nintro\n\n| A | B |\n|---|---|\n| one | two |\n| " + TALL
                + " | short |\n| last | row |\n");

        assertThat(cut.page()).as("the row has page 2 of its own").isEqualTo(2);
        assertThat(cut.line()).as("the line of the tall row").hasValue(8);
        assertThat(cut.excerpt()).isEqualTo("word0000 word0001 word0002 word0003");
        assertThat(cut.message()).isEqualTo("line 8: content cut at the bottom edge of page 2 in the PDF and"
                + " page images, from the paragraph starting \"word0000 word0001 word0002 word0003\"");
    }

    @Test
    void aTallRowInAQuoteGivesTheRowsLine() {
        ClippedContent cut = onlyCut(("# T\n\n| A | B |\n|---|---|\n| one | two |\n| " + TALL + " | short |\n")
                .replaceAll("(?m)^", "> "));

        assertThat(cut.page()).isEqualTo(2);
        assertThat(cut.line()).hasValue(6);
        assertThat(cut.excerpt()).startsWith("word0000");
    }

    @Test
    void aTallRowInAListGivesTheRowsLine() {
        ClippedContent cut = onlyCut("- item\n\n  | A | B |\n  |---|---|\n  | one | two |\n  | " + TALL + " | s |\n");

        assertThat(cut.page()).isEqualTo(2);
        assertThat(cut.line()).hasValue(6);
        assertThat(cut.excerpt()).startsWith("word0000");
    }

    @Test
    void aTallRowOfInlineCodeIsReported() {
        ClippedContent cut = onlyCut("| A | B |\n|---|---|\n| `" + TALL + "` | s |\n");

        assertThat(cut.page()).isEqualTo(2);
        assertThat(cut.line()).hasValue(3);
        assertThat(cut.excerpt()).startsWith("word0000 word0001");
    }

    @Test
    void aTallRowInAFootnoteOrACustomBlockGivesTheRowsLine() {
        ClippedContent footnote = onlyCut("Text[^1].\n\n| A |\n|---|\n| a |\n\n[^1]: Note.\n\n"
                + "    | A | B |\n    |---|---|\n    | " + TALL + " | s |\n");
        ClippedContent custom = onlyCut("Intro\n\n::: note\n| A | B |\n|---|---|\n| " + TALL + " | s |\n:::\n\nend\n");

        assertThat(footnote.line()).as("the definition's table, after the body's").hasValue(11);
        assertThat(custom.line()).as("inside the fence").hasValue(6);
    }

    /**
     * The first column's text is centred in the tall row, far below the edge, so it is the first
     * paragraph cut: the excerpt names it.
     */
    @Test
    void theExcerptIsTheFirstParagraphThatRunsPastTheEdge() {
        ClippedContent cut = onlyCut("| ID | Description |\n|---|---|\n| tallRowStart | " + TALL + " |\n");

        assertThat(cut.excerpt()).isEqualTo("tallRowStart");
        assertThat(cut.line()).hasValue(3);
    }

    @Test
    void severalCutRowsAreOneFindingEach() {
        List<MarkdownDiagnostic> found = composer(false).render("| A | B |\n|---|---|\n| " + TALL + " | s |\n| "
                + TALL.replace("word", "other") + " | s |\n\nBetween.\n\n| C |\n|---|\n| " + TALL + " |\n")
                .diagnostics();

        assertThat(found).hasSize(3).allMatch(ClippedContent.class::isInstance);
        List<ClippedContent> cuts = clipped(found);
        // page 4 holds "Between." and the third table's header; its tall row takes page 5
        assertThat(cuts).extracting(ClippedContent::page).containsExactly(2, 3, 5);
        assertThat(cuts).extracting(c -> c.line().orElse(-1)).containsExactly(3, 4, 10);
        assertThat(cuts).extracting(ClippedContent::excerpt)
                .allMatch(e -> e.startsWith("word0000") || e.startsWith("other0000"));
    }

    @Test
    void aDocumentBuiltAsAModelHasNoLineToGive() {
        MarkdownComposer composer = composer(false);
        String markdown = "| A | B |\n|---|---|\n| " + TALL + " | s |\n";
        List<MarkdownDiagnostic> found = composer.render(composer.render(markdown).document()).diagnostics();

        assertThat(found).singleElement().isInstanceOf(ClippedContent.class);
        ClippedContent cut = clipped(found).get(0);
        assertThat(cut.line()).isEmpty();
        assertThat(cut.page()).isEqualTo(2);
        assertThat(cut.excerpt()).startsWith("word0000");
    }

    /** The lowest bottom among the fragments of the last page that carry text, and the row's. */
    private record Edge(double rowBottom, double textBottom, double bottomMargin) {
    }

    private static Edge edge(MarkdownComposer.Rendered rendered) {
        try (DocumentSession session = rendered.pdfSession()) {
            LayoutGraph layout = session.layoutGraph();
            double row = Double.MAX_VALUE;
            double text = Double.MAX_VALUE;
            for (PlacedFragment fragment : layout.fragments()) {
                if (fragment.pageIndex() != layout.totalPages() - 1) {
                    continue;
                }
                if (fragment.payload() instanceof TableRowFragmentPayload) {
                    row = Math.min(row, fragment.y());
                } else {
                    text = Math.min(text, fragment.y());
                }
            }
            return new Edge(row, text, layout.canvas().margin().bottom());
        }
    }

    /** How many glyphs of the PDF lie past the bottom edge of their page. */
    private static int glyphsPastTheEdge(byte[] pdf) throws IOException {
        int[] past = {0};
        try (PDDocument document = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void writeString(String text, List<TextPosition> positions) {
                    for (TextPosition p : positions) {
                        if (p.getYDirAdj() > p.getPageHeight() && !p.getUnicode().isBlank()) {
                            past[0]++;
                        }
                    }
                }
            }.getText(document);
        }
        return past[0];
    }

    @Test
    void aRowThatEndsInTheBottomMarginLosesNothingAndIsNotReported() throws IOException {
        MarkdownComposer.Rendered rendered = composer(true)
                .render("| A | B |\n|---|---|\n| " + words(ENDS_IN_THE_MARGIN) + " | s |\n");

        Edge edge = edge(rendered);
        assertThat(edge.rowBottom()).as("the row ends in the bottom margin, above the edge")
                .isBetween(0.0, edge.bottomMargin());
        byte[] pdf = rendered.toPdfBytes();
        assertThat(glyphsPastTheEdge(pdf)).as("every glyph is on its page").isZero();
        assertThat(rendered.diagnostics()).isEmpty();
    }

    @Test
    void aRowOneLinePastTheEdgeIsReported() throws IOException {
        MarkdownComposer.Rendered rendered = composer(false)
                .render("| A | B |\n|---|---|\n| " + words(ONE_LINE_PAST_THE_EDGE) + " | s |\n");

        Edge edge = edge(rendered);
        assertThat(edge.textBottom()).as("the last line runs a little past the edge").isBetween(-14.0, -0.5);
        assertThat(glyphsPastTheEdge(rendered.toPdfBytes())).as("the PDF draws the last word past the edge")
                .isPositive();
        assertThat(rendered.diagnostics()).singleElement().isInstanceOf(ClippedContent.class);
    }

    @Test
    void documentsThatLoseNothingReportNoCutInAnyTheme() throws IOException {
        List<MarkdownTheme> themes = List.of(DefaultMarkdownTheme.light(), DefaultMarkdownTheme.dark(),
                GitHubTheme.light(), GitHubTheme.dark(), AcademicTheme.light(), MinimalTheme.light(),
                BusinessReportTheme.light(), EmbeddedFontsTheme.light(), EmbeddedFontsTheme.dark());
        Path markdown = Path.of("src/test/resources/markdown");
        List<String> documents = List.of(
                Files.readString(markdown.resolve("benchmark/rendering-benchmark.md")),
                Files.readString(markdown.resolve("master.md")),
                Files.readString(markdown.resolve("table.md")));
        for (MarkdownTheme theme : themes) {
            // The benchmark's remote images are left unresolved: no test needs the network.
            MarkdownTheme offline = MarkdownTheme.builder(theme).imageResolver(source -> Optional.empty()).build();
            for (String document : documents) {
                assertThat(clipped(MarkdownComposer.create(offline).render(document).diagnostics()))
                        .as("a document that loses nothing").isEmpty();
            }
        }
    }

    @Test
    void strictModeRefusesThePdfAndThePageImagesBeforeWritingAnything(@TempDir Path dir) throws IOException {
        MarkdownComposer.Rendered rendered = composer(true).render("| A | B |\n|---|---|\n| " + TALL + " | s |\n");

        MarkdownDiagnosticsException refused = catchThrowableOfType(MarkdownDiagnosticsException.class,
                rendered::toPdfBytes);
        assertThat(refused).as("render() accepts it; the PDF output refuses it").isNotNull();
        assertThat(refused.diagnostics()).singleElement().isInstanceOf(ClippedContent.class);

        Path absent = dir.resolve("new.pdf");
        assertThatThrownBy(() -> rendered.writePdf(absent)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThat(absent).as("no file is created").doesNotExist();

        Path existing = dir.resolve("existing.pdf");
        byte[] before = "an earlier output".getBytes();
        Files.write(existing, before);
        assertThatThrownBy(() -> rendered.writePdf(existing)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThat(Files.readAllBytes(existing)).as("an existing file is left as it was").isEqualTo(before);

        ByteArrayOutputStream stream = new ByteArrayOutputStream();
        assertThatThrownBy(() -> rendered.writePdf(stream)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThat(stream.size()).as("nothing is written to the stream").isZero();

        assertThatThrownBy(() -> rendered.toImages(36)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> rendered.toImage(0, 36)).isInstanceOf(MarkdownDiagnosticsException.class);
    }

    @Test
    void strictModeWritesTheDocxWhichKeepsTheWholeRow(@TempDir Path dir) throws IOException {
        MarkdownComposer.Rendered rendered = composer(true).render("| A | B |\n|---|---|\n| " + TALL + " | s |\n");

        assertThat(rendered.toDocxBytes()).isNotEmpty();
        Path file = dir.resolve("tall.docx");
        rendered.writeDocx(file);
        assertThat(Files.size(file)).isPositive();
        assertThat(clipped(rendered.diagnostics())).as("listed for the PDF and page images").hasSize(1);
    }

    @Test
    void pageImagesAreCutAsThePdfIs() {
        MarkdownComposer.Rendered rendered = composer(false).render("| A | B |\n|---|---|\n| " + TALL + " | s |\n");

        assertThat(rendered.toImages(36)).as("one image per PDF page").hasSize(2);
        assertThat(rendered.toImage(1, 36)).isNotNull();
        assertThat(clipped(rendered.diagnostics())).singleElement()
                .extracting(ClippedContent::page).isEqualTo(2);
    }

    /**
     * The check lays the PDF session out, and the export draws the layout the session keeps: the
     * same layout object before and after the export, and the PDF has its pages.
     */
    @Test
    void anExportLaysTheDocumentOutOnce() throws IOException {
        MarkdownComposer.Rendered alone = composer(false).render("| A | B |\n|---|---|\n| " + TALL + " | s |\n");
        assertLaidOutOnce(alone);

        MarkdownComposer.Rendered afterDiagnostics = composer(false)
                .render("| A | B |\n|---|---|\n| " + TALL + " | s |\n");
        assertThat(afterDiagnostics.diagnostics()).hasSize(1);
        assertLaidOutOnce(afterDiagnostics);
    }

    private static void assertLaidOutOnce(MarkdownComposer.Rendered rendered) throws IOException {
        try (DocumentSession session = rendered.pdfSession()) {
            LayoutGraph layout = session.layoutGraph();
            byte[] pdf = session.toPdfBytes();
            assertThat(session.layoutGraph()).as("the export kept the layout it drew").isSameAs(layout);
            try (PDDocument document = Loader.loadPDF(pdf)) {
                assertThat(document.getNumberOfPages()).isEqualTo(layout.totalPages());
            }
        }
    }

    /**
     * A document that cannot be laid out gets the diagnostics it got before the layout was read:
     * no cut is reported and no new exception is thrown; its PDF output fails as it did.
     */
    @Test
    void aDocumentThatCannotBeLaidOutKeepsItsOtherDiagnostics() {
        String tallHeader = "| " + words(3000) + " | B |\n|---|---|\n| a" + PRIVATE_USE + " | b |\n";
        String deepQuotes = "> ".repeat(60) + "deep" + PRIVATE_USE + "\n";

        MarkdownComposer.Rendered header = composer(false).render(tallHeader);
        assertThat(header.diagnostics()).singleElement().isInstanceOf(RemovedCharacter.class);
        assertThatThrownBy(header::toPdfBytes).isInstanceOf(AtomicNodeTooLargeException.class);
        assertThat(header.diagnostics()).singleElement().isInstanceOf(RemovedCharacter.class);

        MarkdownComposer.Rendered quotes = composer(false).render(deepQuotes);
        assertThat(quotes.diagnostics()).singleElement().isInstanceOf(RemovedCharacter.class);
        assertThatThrownBy(quotes::toPdfBytes).isInstanceOf(IllegalStateException.class);

        MarkdownComposer.Rendered strictHeader = composer(true).render(tallHeader.replace(PRIVATE_USE, ""));
        assertThat(strictHeader.diagnostics()).isEmpty();
        assertThatThrownBy(strictHeader::toPdfBytes).as("the layout's own failure, not a strict refusal")
                .isInstanceOf(AtomicNodeTooLargeException.class);
    }
}
