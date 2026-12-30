package io.github.demchaav.markdown.features;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.ClippedContent;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.diagnostics.RemovedCharacter;
import io.github.demchaav.markdown.diagnostics.UnavailableImage;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.features.FeatureRenders.Theme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.List;
import java.util.OptionalInt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/**
 * The feature benchmark's diagnostics, compared whole with {@code features/diagnostics-<theme>.txt}
 * and {@code features/tall-row-diagnostics-<theme>.txt}: each line is one diagnostic, by its kind
 * and its own fields (source line, code point, count, excerpt, page), never by its message, which
 * may change wording. Also strict mode over both documents and the page images.
 */
class FeatureDiagnosticsTest {

    @ParameterizedTest
    @EnumSource(Theme.class)
    void theMainDocumentReportsExactlyTheListedDiagnostics(Theme theme) throws Exception {
        List<String> actual = describe(FeatureRenders.rendered(theme, FeatureSource.MAIN, false).diagnostics());

        assertThat(actual).as("diagnostics in the %s theme; the expected list is diagnostics-%s.txt", theme.label, theme.label)
                .containsExactlyElementsOf(FeatureSource.entries("diagnostics-" + theme.label + ".txt"));
    }

    /**
     * Strict mode refuses the main document when it is rendered, listing every place shown as
     * source and every image no output can show, and nothing else: the characters an output loses
     * are refused only by that output.
     */
    @ParameterizedTest
    @EnumSource(Theme.class)
    void strictModeRefusesTheSourceShownAndTheImagesNotShown(Theme theme) throws Exception {
        List<String> lenient = describe(FeatureRenders.rendered(theme, FeatureSource.MAIN, false).diagnostics());

        MarkdownDiagnosticsException refused = catchThrowableOfType(
                () -> FeatureRenders.rendered(theme, FeatureSource.MAIN, true), MarkdownDiagnosticsException.class);

        assertThat(refused).as("strict mode refuses the document").isNotNull();
        assertThat(describe(refused.diagnostics())).containsExactlyElementsOf(lenient.stream()
                .filter(d -> d.startsWith("UnsupportedContent") || d.startsWith("UnavailableImage")).toList());
    }

    @ParameterizedTest
    @EnumSource(Theme.class)
    void theTallRowIsReportedAsClippedContent(Theme theme) throws Exception {
        List<String> actual = describe(FeatureRenders.rendered(theme, FeatureSource.TALL_ROW, false).diagnostics());

        assertThat(actual).as("diagnostics of the tall row in the %s theme", theme.label)
                .containsExactlyElementsOf(FeatureSource.entries("tall-row-diagnostics-" + theme.label + ".txt"));
    }

    /**
     * In strict mode the PDF and the page images refuse the tall row, which they would cut, while
     * the DOCX, which keeps the whole row, is written.
     */
    @ParameterizedTest
    @EnumSource(Theme.class)
    void strictModeRefusesTheTallRowInThePdfAndPageImagesButNotInTheDocx(Theme theme) throws Exception {
        MarkdownComposer.Rendered strict = FeatureRenders.rendered(theme, FeatureSource.TALL_ROW, true);
        List<String> expected = FeatureSource.entries("tall-row-diagnostics-" + theme.label + ".txt");

        MarkdownDiagnosticsException pdf = catchThrowableOfType(strict::toPdfBytes, MarkdownDiagnosticsException.class);
        MarkdownDiagnosticsException images = catchThrowableOfType(() -> strict.toImages(36), MarkdownDiagnosticsException.class);

        assertThat(pdf).as("strict PDF output refuses the tall row").isNotNull();
        assertThat(describe(pdf.diagnostics())).containsExactlyElementsOf(expected);
        assertThat(images).as("strict page images refuse the tall row").isNotNull();
        assertThat(describe(images.diagnostics())).containsExactlyElementsOf(expected);
        String docx = FeatureDocx.read(strict.toDocxBytes()).text();
        assertThat(java.util.stream.IntStream.rangeClosed(1, 300)
                .mapToObj(i -> String.format(java.util.Locale.ROOT, "Sentence %03d keeps the tall cell going.", i)))
                .as("strict DOCX keeps every sentence of the tall row").allMatch(docx::contains);
    }

    /** Page images are the PDF's pages: one image for each page. */
    @ParameterizedTest
    @EnumSource(Theme.class)
    void thereIsOnePageImageForEachPdfPage(Theme theme) throws Exception {
        for (String file : List.of(FeatureSource.MAIN, FeatureSource.TALL_ROW)) {
            MarkdownComposer.Rendered rendered = FeatureRenders.rendered(theme, file, false);
            int pages;
            try (PDDocument pdf = Loader.loadPDF(rendered.toPdfBytes())) {
                pages = pdf.getNumberOfPages();
            }
            assertThat(rendered.toImages(12)).as("page images of %s", file).hasSize(pages);
        }
    }

    /** One line per diagnostic, from its own fields; characters that do not print are named. */
    static List<String> describe(List<? extends MarkdownDiagnostic> diagnostics) {
        return diagnostics.stream().map(FeatureDiagnosticsTest::describe).toList();
    }

    static String describe(MarkdownDiagnostic diagnostic) {
        if (diagnostic instanceof UnsupportedContent content) {
            return "UnsupportedContent " + content.kind() + " " + line(content.line()) + " \""
                    + visible(content.raw().lines().findFirst().orElse("")) + "\"";
        }
        if (diagnostic instanceof UnavailableImage image) {
            return "UnavailableImage " + line(image.line()) + " " + image.source() + " alt \"" + visible(image.alt()) + "\"";
        }
        if (diagnostic instanceof MissingGlyph glyph) {
            return "MissingGlyph " + codePoint(glyph.codePoint()) + " x" + glyph.occurrences()
                    + " near \"" + visible(glyph.excerpt()) + "\"";
        }
        if (diagnostic instanceof RemovedCharacter removed) {
            return "RemovedCharacter " + codePoint(removed.codePoint()) + " x" + removed.occurrences()
                    + " near \"" + visible(removed.excerpt()) + "\"";
        }
        if (diagnostic instanceof ClippedContent clipped) {
            return "ClippedContent page " + clipped.page() + " " + line(clipped.line()) + " \""
                    + visible(clipped.excerpt()) + "\"";
        }
        return diagnostic.getClass().getSimpleName() + " " + line(diagnostic.line());
    }

    private static String line(OptionalInt line) {
        return line.isPresent() ? "line " + line.getAsInt() : "no line";
    }

    private static String codePoint(int codePoint) {
        return String.format("U+%04X", codePoint);
    }

    /**
     * Control, private-use, unassigned and format characters, variation selectors and enclosing
     * marks as {@code <U+XXXX>}, so the list files show them.
     */
    private static String visible(String text) {
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(c -> {
            int type = Character.getType(c);
            if (type == Character.CONTROL || type == Character.PRIVATE_USE || type == Character.UNASSIGNED
                    || type == Character.FORMAT || type == Character.ENCLOSING_MARK || c >= 0xFE00 && c <= 0xFE0F) {
                out.append('<').append(codePoint(c)).append('>');
            } else {
                out.appendCodePoint(c);
            }
        });
        return out.toString();
    }
}
