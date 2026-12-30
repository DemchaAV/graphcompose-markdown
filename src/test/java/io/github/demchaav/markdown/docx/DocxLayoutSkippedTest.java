package io.github.demchaav.markdown.docx;

import com.demcha.compose.document.exceptions.AtomicNodeTooLargeException;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.ClippedContent;
import io.github.demchaav.markdown.diagnostics.DocxLayoutSkipped;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.RemovedCharacter;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Element;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * A DOCX the engine writes without page layout is reported as {@link DocxLayoutSkipped}: listed by
 * {@code diagnostics()} once a DOCX output is written, refused by strict mode before anything is
 * written, and never reported for a document that lays out or for a document only written to PDF.
 *
 * <p>The case is a table whose header row is taller than a page: the header repeats on every page
 * the table continues on, so it cannot be laid out, PDF output fails and the DOCX is exported
 * without the layout, without the keep-with-next and keep-together marks the layout sets. The same
 * document with a short header lays out and keeps both marks, which pins that the diagnostic fires
 * exactly when the export loses the layout. A body row taller than a page is laid out on a page of
 * its own, so it is not reported as this; the PDF cuts its end, which is {@link ClippedContent}.</p>
 */
class DocxLayoutSkippedTest {

    private static final String TAIL =
            "; Word breaks the pages itself, so a heading can end a page and a table row can split";

    /**
     * A heading, then a one-row table, then a paragraph. The header's second cell holds
     * {@code headerWords} words, or {@code Description} when that is 0; the body row's second
     * cell holds {@code bodyWords} words.
     */
    private static String document(int headerWords, int bodyWords) {
        String header = headerWords == 0 ? "Description" : words(headerWords);
        return "# Rows\n\n### Before the table\n\n| ID | " + header + " |\n|---|---|\n| row | "
                + words(bodyWords) + " |\n\nAfter the table.\n";
    }

    private static String words(int count) {
        return "layout ".repeat(count).strip();
    }

    /** A private-use character, which every output removes ({@code RemovedCharacter}). */
    private static final String PRIVATE_USE = Character.toString(0xE000);

    /** A header row taller than a page, which the engine still refuses to lay out. */
    private static final String TALL_HEADER = document(3000, 50);
    private static final String SHORT_ROW = document(0, 50);
    /** A body row taller than a page, which the engine lays out on a page of its own. */
    private static final String TALL_BODY_ROW = document(0, 3000);

    private static MarkdownComposer composer(boolean strict) {
        return MarkdownComposer.builder().strictMode(strict).build();
    }

    private static List<DocxLayoutSkipped> skipped(List<MarkdownDiagnostic> diagnostics) {
        return diagnostics.stream()
                .filter(DocxLayoutSkipped.class::isInstance)
                .map(DocxLayoutSkipped.class::cast)
                .toList();
    }

    /** The reason the engine gives for the tall header, read from the PDF output's own failure. */
    private static String tallHeaderReason() {
        AtomicNodeTooLargeException failure = catchThrowableOfType(AtomicNodeTooLargeException.class,
                () -> composer(false).render(TALL_HEADER).toPdfBytes());
        assertThat(failure).as("the tall header cannot be laid out").isNotNull();
        return failure.getMessage();
    }

    @Test
    void aTallHeaderDocxIsWrittenAndThenListedWithTheEnginesReason() {
        String reason = tallHeaderReason();
        MarkdownComposer.Rendered rendered = composer(false).render(TALL_HEADER);
        assertThat(rendered.diagnostics()).as("nothing before a DOCX is written").isEmpty();

        byte[] docx = rendered.toDocxBytes();

        assertThat(docx).isNotEmpty();
        List<MarkdownDiagnostic> diagnostics = rendered.diagnostics();
        assertThat(diagnostics).hasSize(1);
        DocxLayoutSkipped found = (DocxLayoutSkipped) diagnostics.get(0);
        assertThat(found.reason()).isEqualTo(reason).startsWith("Node '");
        assertThat(found.line()).isEmpty();
        assertThat(found.message()).isEqualTo("DOCX written without page layout: "
                + reason.substring(0, 77) + "..." + TAIL);
        assertThat(rendered.toDocxBytes()).isNotEmpty();
        assertThat(skipped(rendered.diagnostics())).as("a second DOCX does not list it twice").hasSize(1);
    }

    @Test
    void theDiagnosticFiresExactlyWhenTheExportLosesTheLayout() {
        DocxBody tall = DocxBody.read(composer(false).render(TALL_HEADER).toDocxBytes());
        DocxBody laidOut = DocxBody.read(composer(false).render(SHORT_ROW).toDocxBytes());

        assertThat(DocxBody.keepNext(laidOut.paragraph("Before the table")))
                .as("laid out: the heading is kept with the table").isTrue();
        assertThat(rows(laidOut)).as("laid out: every row is kept whole").allMatch(DocxBody::cantSplit);
        assertThat(DocxBody.keepNext(tall.paragraph("Before the table")))
                .as("without layout: the heading is not kept with the table").isFalse();
        assertThat(rows(tall)).as("without layout: no row is kept whole").noneMatch(DocxBody::cantSplit);

        MarkdownComposer.Rendered shortRow = composer(false).render(SHORT_ROW);
        shortRow.toDocxBytes();
        assertThat(shortRow.diagnostics()).isEmpty();
    }

    @Test
    void aDarkThemeLosesItsPageBackgroundWithTheLayout() throws Exception {
        MarkdownComposer dark = MarkdownComposer.create(DefaultMarkdownTheme.dark());
        String surface = String.format("%06X",
                DefaultMarkdownTheme.dark().tokens().colors().surface().color().getRGB() & 0xFFFFFF);

        assertThat(allParts(dark.render(SHORT_ROW).toDocxBytes()))
                .as("laid out: the page background is written").contains(surface);
        MarkdownComposer.Rendered tall = dark.render(TALL_HEADER);
        assertThat(allParts(tall.toDocxBytes()))
                .as("without layout: no page background").doesNotContain(surface);
        assertThat(tall.diagnostics()).singleElement().isInstanceOf(DocxLayoutSkipped.class);
    }

    /** Every part of a DOCX package, as text, one after another. */
    private static String allParts(byte[] docx) throws Exception {
        StringBuilder text = new StringBuilder();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                text.append(new String(zip.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
            }
        }
        return text.toString();
    }

    @Test
    void inTheDefaultModeItIsListedAfterEveryOtherDiagnostic() {
        MarkdownComposer.Rendered rendered = composer(false)
                .render(TALL_HEADER.replace("After the table.", "After <u>it</u>" + PRIVATE_USE + "."));

        rendered.toDocxBytes();

        List<MarkdownDiagnostic> diagnostics = rendered.diagnostics();
        assertThat(diagnostics).hasSizeGreaterThanOrEqualTo(3);
        assertThat(diagnostics.get(0)).isInstanceOf(UnsupportedContent.class);
        assertThat(diagnostics).filteredOn(RemovedCharacter.class::isInstance).isNotEmpty();
        assertThat(diagnostics.get(diagnostics.size() - 1)).isInstanceOf(DocxLayoutSkipped.class);
        assertThat(skipped(diagnostics)).hasSize(1);
    }

    private static List<Element> rows(DocxBody docx) {
        assertThat(docx.tables()).hasSize(1);
        return DocxBody.rows(docx.tables().get(0));
    }

    @Test
    void writingTheDocxToAFileOrAStreamListsItToo(@TempDir Path dir) throws Exception {
        MarkdownComposer.Rendered toFile = composer(false).render(TALL_HEADER);
        Path file = dir.resolve("tall.docx");
        toFile.writeDocx(file);
        assertThat(file).isNotEmptyFile();
        assertThat(toFile.diagnostics()).singleElement().isInstanceOf(DocxLayoutSkipped.class);

        MarkdownComposer.Rendered toStream = composer(false).render(TALL_HEADER);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        toStream.writeDocx(out);
        assertThat(out.size()).isPositive();
        assertThat(toStream.diagnostics()).singleElement().isInstanceOf(DocxLayoutSkipped.class);
    }

    @Test
    void strictModeRefusesEveryDocxOutputBeforeWriting(@TempDir Path dir) {
        String reason = tallHeaderReason();
        MarkdownComposer.Rendered rendered = composer(true).render(TALL_HEADER);

        MarkdownDiagnosticsException bytes = catchThrowableOfType(MarkdownDiagnosticsException.class,
                rendered::toDocxBytes);
        assertThat(bytes).isNotNull();
        assertThat(bytes.diagnostics()).containsExactly(new DocxLayoutSkipped(reason));

        Path file = dir.resolve("tall.docx");
        assertThatThrownBy(() -> rendered.writeDocx(file)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThat(file).doesNotExist();

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        assertThatThrownBy(() -> rendered.writeDocx(out)).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThat(out.size()).isZero();

        assertThat(rendered.diagnostics()).as("a refused DOCX was never written").isEmpty();
    }

    @Test
    void strictModeListsRemovedCharactersFirstThenTheMissingLayout() {
        MarkdownComposer.Rendered rendered = composer(true).render(TALL_HEADER.replace("After the table.", "After" + PRIVATE_USE + "."));

        MarkdownDiagnosticsException refused = catchThrowableOfType(MarkdownDiagnosticsException.class,
                rendered::toDocxBytes);

        assertThat(refused).isNotNull();
        assertThat(refused.diagnostics()).hasSize(2);
        assertThat(refused.diagnostics().get(0)).isInstanceOf(RemovedCharacter.class);
        assertThat(refused.diagnostics().get(1)).isInstanceOf(DocxLayoutSkipped.class);
    }

    @Test
    void aDocumentOnlyWrittenToPdfNeverReportsIt() {
        MarkdownComposer.Rendered rendered = composer(false).render(TALL_HEADER);

        assertThatThrownBy(rendered::toPdfBytes).isInstanceOf(AtomicNodeTooLargeException.class);
        assertThat(rendered.diagnostics()).isEmpty();
    }

    /**
     * A body row taller than a page is laid out, so the DOCX is written with its layout and is
     * not reported; the PDF cuts the row's end, which is reported as {@link ClippedContent}.
     */
    @Test
    void aBodyRowTallerThanAPageIsLaidOutAndReportedAsCutForThePdf() {
        MarkdownComposer.Rendered lenient = composer(false).render(TALL_BODY_ROW);
        DocxBody docx = DocxBody.read(lenient.toDocxBytes());

        assertThat(lenient.diagnostics()).as("the PDF's cut, and no DOCX without layout")
                .singleElement().isInstanceOf(ClippedContent.class);
        assertThat(DocxBody.keepNext(docx.paragraph("Before the table")))
                .as("laid out: the heading is kept with the table").isTrue();
        assertThat(DocxBody.cantSplit(rows(docx).get(0))).as("laid out: the header row is kept whole").isTrue();
        assertThat(lenient.toPdfBytes()).as("the PDF lays it out too").isNotEmpty();

        MarkdownComposer.Rendered strict = composer(true).render(TALL_BODY_ROW);
        assertThat(strict.toDocxBytes()).as("strict mode writes the DOCX, which keeps the row").isNotEmpty();
        MarkdownDiagnosticsException refused = catchThrowableOfType(MarkdownDiagnosticsException.class,
                strict::toPdfBytes);
        assertThat(refused).as("strict mode refuses the PDF, whose page cuts the end of the row").isNotNull();
        assertThat(refused.diagnostics()).singleElement().isInstanceOf(ClippedContent.class);
        assertThat(strict.diagnostics()).singleElement().isInstanceOf(ClippedContent.class);
    }

    @Test
    void aDocumentThatLaysOutIsWrittenInStrictModeAndReportsNothing(@TempDir Path dir) throws Exception {
        MarkdownComposer.Rendered rendered = composer(true).render(SHORT_ROW);

        assertThat(rendered.toDocxBytes()).isNotEmpty();
        Path file = dir.resolve("short.docx");
        rendered.writeDocx(file);
        assertThat(Files.size(file)).isPositive();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        rendered.writeDocx(out);
        assertThat(out.size()).isPositive();
        assertThat(rendered.diagnostics()).isEmpty();
    }
}
