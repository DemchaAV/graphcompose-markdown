package io.github.demchaav.markdown.features;

import io.github.demchaav.markdown.benchmark.BenchmarkCheck;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.NotReached;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Result;
import io.github.demchaav.markdown.benchmark.BenchmarkVerdict;
import io.github.demchaav.markdown.benchmark.KnownFailure;
import io.github.demchaav.markdown.features.FeatureRenders.Theme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Renders the feature benchmark ({@code src/test/resources/markdown/features/feature-benchmark.md}
 * and {@code tall-row.md}), the features the rendering benchmark leaves out, to PDF in the default
 * and embedded-fonts themes and to DOCX in the default theme (the embedded-fonts DOCX for its
 * embedded fonts only), and accepts exactly the failures listed in
 * {@code features/known-failures/}, by the same rules as the rendering benchmark: a new failure
 * fails the build, and so does a listing whose failure is gone. A listing is numbered by the
 * section of the main document it concerns; {@code 0.x} concerns {@code tall-row.md}.
 *
 * <p>A listing names a check, not a rendering: while one rendering of the check still fails as
 * listed, a fix in another (one theme, or one format) leaves the listing in place.</p>
 *
 * <p>Not checked here: how Microsoft Word shows the DOCX and where Word breaks its pages, and the
 * direction of a right-to-left paragraph ({@link #aParagraphThatStartsWithArabicReadsRightToLeft}).
 * Page images are compared by {@code FeatureVisualRegressionTest}; the diagnostics and strict mode
 * by {@link FeatureDiagnosticsTest}.</p>
 */
class FeatureCorpusTest {

    @Test
    void theDocumentsAreTheAcceptedOnes() {
        assertThat(FeatureSource.sha256(FeatureSource.text(FeatureSource.MAIN)))
                .as("SHA-256 of " + FeatureSource.MAIN).isEqualTo(FeatureSource.MAIN_SHA_256);
        assertThat(FeatureSource.sha256(FeatureSource.text(FeatureSource.TALL_ROW)))
                .as("SHA-256 of " + FeatureSource.TALL_ROW).isEqualTo(FeatureSource.TALL_ROW_SHA_256);
    }

    @Test
    void featureBenchmarkHasExactlyTheKnownFailures() throws Exception {
        List<BenchmarkCheck> checks = FeatureChecks.run(new FeatureRenders());
        List<KnownFailure> known = KnownFailure.load(FeatureSource.folder().resolve("known-failures"));

        System.out.println(summary(checks, known));
        assertThat(BenchmarkVerdict.problems(checks, known)).isEmpty();
    }

    /**
     * A paragraph that starts with Arabic should read from right to left: its lines end at the
     * right margin. Not checked yet: the direction of right-to-left paragraphs is being changed, and
     * this check is turned on with that change.
     */
    @Test
    @Disabled("the direction of right-to-left paragraphs is being changed; turn this on with that change")
    void aParagraphThatStartsWithArabicReadsRightToLeft() throws Exception {
        MarkdownTheme theme = Theme.EMBEDDED_FONTS.theme;
        FeaturePdf pdf = FeaturePdf.read(MarkdownComposer.create(theme)
                .renderFile(FeatureSource.file(FeatureSource.MAIN)).toPdfBytes(), Theme.EMBEDDED_FONTS.label);
        FeaturePdf.Line line = pdf.line("This paragraph starts with Arabic");
        double rightMargin = theme.tokens().page().pageSize().width() - theme.tokens().page().margin().right();
        double end = pdf.glyphs().stream().filter(g -> g.page() == line.page() && Math.abs(g.y() - line.y()) < 0.5)
                .mapToDouble(FeaturePdf.Glyph::x).max().orElseThrow();

        assertThat(end).as("the last glyph of the right-to-left line ends near the right margin")
                .isGreaterThan(rightMargin - 15);
    }

    /** Names what could not be looked at, so that it is not taken for checked. */
    static String summary(List<BenchmarkCheck> checks, List<KnownFailure> known) {
        StringBuilder out = new StringBuilder("Feature benchmark: " + checks.size() + " checks, "
                + known.size() + " known failures");
        for (BenchmarkCheck check : checks) {
            List<String> notReached = check.results().stream()
                    .filter(r -> r instanceof NotReached).map(Result::target).distinct().toList();
            if (!notReached.isEmpty()) {
                out.append("\n  not reached: ").append(check.id()).append(" in ").append(String.join(", ", notReached));
            }
        }
        return out.toString();
    }
}
