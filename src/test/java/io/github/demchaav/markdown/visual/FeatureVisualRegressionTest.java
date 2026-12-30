package io.github.demchaav.markdown.visual;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Compares the pages of the feature benchmark ({@code src/test/resources/markdown/features/feature-benchmark.md})
 * where looks matter with PNG baselines in {@code src/test/resources/visual-baselines/features/}, in the
 * default and the embedded-fonts themes, with the settings of {@link PageImageBaselines}: the ::: blocks
 * and alerts, the tables inside other blocks, the emoji, and the hard breaks with the mixed scripts.
 * Each page is found by the heading it holds, so a page that moves fails as a change of that page.
 *
 * <p>The baselines are today's output and hold the known failures listed by {@code FeatureCorpusTest}
 * (for example {@code ?} for the letters the default theme's fonts lack). No baseline page holds a
 * paragraph that starts in a right-to-left script: their direction is not settled yet.</p>
 */
class FeatureVisualRegressionTest {

    private static final Map<String, byte[]> PDF = new HashMap<>();

    @TempDir
    Path diffs;

    /** The theme, a baseline name, and the heading on its page. */
    @ParameterizedTest(name = "{0} {1}")
    @CsvSource(delimiter = '|', value = {
            "default        | custom-blocks | 4. Custom Blocks",
            "default        | alerts        | 5. Alerts",
            "default        | tables        | 6. Quotes, Rules and Tables in Blocks",
            "default        | emoji         | 9. Emoji",
            "default        | scripts       | 12. Mixed Scripts",
            "embedded-fonts | alerts        | 5. Alerts",
            "embedded-fonts | emoji         | 9. Emoji",
            "embedded-fonts | scripts       | 12. Mixed Scripts"})
    void eachPageWhereLooksMatterMatchesItsBaseline(String theme, String page, String heading) throws IOException {
        PageImageBaselines baselines = baselines(PageImageBaselines.approveRequested(), Path.of("target", "visual-diffs"));
        byte[] pdf = pdf(theme);
        List<BufferedImage> pages = baselines.render(pdf);

        baselines.assertMatches(name(theme, page), List.of(pages.get(pageOf(pdf, heading))));
    }

    /** The planted change alters a few pixels of one rendered page, never the library or the document. */
    @Test
    void aFewChangedPixelsAreCaught() throws IOException {
        Assumptions.assumeFalse(PageImageBaselines.approveRequested(), "baselines are being approved");
        PageImageBaselines baselines = baselines(false, diffs);
        byte[] pdf = pdf("default");
        BufferedImage page = baselines.render(pdf).get(pageOf(pdf, "9. Emoji"));
        baselines.assertMatches(name("default", "emoji"), List.of(page)); // untouched, it matches
        for (int x = 100; x < 103; x++) {
            for (int y = 100; y < 103; y++) {
                page.setRGB(x, y, page.getRGB(x, y) ^ 0x00FFFFFF);
            }
        }

        assertThatThrownBy(() -> baselines.assertMatches(name("default", "emoji"), List.of(page)))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining("page 1 (features-default-emoji-page-0.png): size=")
                .hasMessageContaining("tolerance 6, budget 0");
    }

    /** The repository's feature baselines; approving them in CI is refused, as for the benchmark's. */
    private static PageImageBaselines baselines(boolean approve, Path diffRoot) {
        Path root = PageImageBaselines.inRepository().baselines();
        return new PageImageBaselines(root.resolve("features"), diffRoot, approve);
    }

    private static String name(String theme, String page) {
        return "features-" + theme + "-" + page;
    }

    private static byte[] pdf(String theme) {
        return PDF.computeIfAbsent(theme, t -> {
            MarkdownTheme chosen = switch (t) {
                case "default" -> DefaultMarkdownTheme.light();
                case "embedded-fonts" -> EmbeddedFontsTheme.light();
                default -> throw new IllegalArgumentException("no theme " + t);
            };
            Path file = Path.of("src", "test", "resources", "markdown", "features", "feature-benchmark.md");
            if (!Files.isRegularFile(file)) {
                throw new IllegalStateException("not the source folder of the feature benchmark: " + file.toAbsolutePath());
            }
            try {
                return MarkdownComposer.create(chosen).renderFile(file).toPdfBytes();
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }).clone();
    }

    /** The 0-based page that holds {@code heading} as a line of its own, after the contents. */
    private static int pageOf(byte[] pdf, String heading) throws IOException {
        int found = -1;
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (int page = 0; page < document.getNumberOfPages(); page++) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(page + 1);
                stripper.setEndPage(page + 1);
                if (stripper.getText(document).lines().anyMatch(l -> l.strip().equals(heading))) {
                    found = page;
                }
            }
        }
        assertThat(found).as("the page of '%s'", heading).isGreaterThan(0);
        return found;
    }
}
