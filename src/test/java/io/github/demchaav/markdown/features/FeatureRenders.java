package io.github.demchaav.markdown.features;

import io.github.demchaav.markdown.benchmark.Rendering;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Renders the feature benchmark's documents through {@code renderFile}, once each, and keeps the
 * outputs. Every target is named by its theme and format, so a failure says where it happened.
 */
final class FeatureRenders {

    /** The two themes the feature benchmark is checked in. */
    enum Theme {
        DEFAULT("default", DefaultMarkdownTheme.light()),
        EMBEDDED_FONTS("embedded-fonts", EmbeddedFontsTheme.light());

        final String label;
        final MarkdownTheme theme;

        Theme(String label, MarkdownTheme theme) {
            this.label = label;
            this.theme = theme;
        }
    }

    private final Map<String, Rendering<?>> cache = new HashMap<>();

    /** The main document in each theme. */
    List<Rendering<FeaturePdf>> pdf() {
        return List.of(pdf(Theme.DEFAULT), pdf(Theme.EMBEDDED_FONTS));
    }

    Rendering<FeaturePdf> pdf(Theme theme) {
        return pdf(theme.label + " PDF", theme, composer(theme.theme, false), FeatureSource.MAIN);
    }

    /** The main document as DOCX in the default theme. */
    List<Rendering<FeatureDocx>> docx() {
        return List.of(docx(Theme.DEFAULT));
    }

    Rendering<FeatureDocx> docx(Theme theme) {
        return docx(theme.label + " DOCX", composer(theme.theme, false), FeatureSource.MAIN);
    }

    /** The main document with a page-number footer, in the default theme. */
    List<Rendering<FeaturePdf>> pdfWithFooter() {
        return List.of(pdf("default PDF with a page-number footer", Theme.DEFAULT, composer(withFooter(Theme.DEFAULT.theme), false),
                FeatureSource.MAIN));
    }

    /** The main document with smart punctuation on, in the default theme. */
    List<Rendering<FeaturePdf>> pdfWithSmartPunctuation() {
        return List.of(pdf("default PDF with smart punctuation", Theme.DEFAULT, composer(Theme.DEFAULT.theme, true), FeatureSource.MAIN));
    }

    List<Rendering<FeatureDocx>> docxWithSmartPunctuation() {
        return List.of(docx("default DOCX with smart punctuation", composer(Theme.DEFAULT.theme, true), FeatureSource.MAIN));
    }

    /** The tall-row file in the default theme. */
    List<Rendering<FeaturePdf>> tallRowPdf() {
        return List.of(pdf("tall-row PDF", Theme.DEFAULT, composer(Theme.DEFAULT.theme, false), FeatureSource.TALL_ROW));
    }

    List<Rendering<FeatureDocx>> tallRowDocx() {
        return List.of(docx("tall-row DOCX", composer(Theme.DEFAULT.theme, false), FeatureSource.TALL_ROW));
    }

    /** The main document rendered (not yet written) in a theme, for its diagnostics. */
    static MarkdownComposer.Rendered rendered(Theme theme, String file, boolean strict) throws Exception {
        return MarkdownComposer.builder().theme(theme.theme).strictMode(strict).build()
                .renderFile(FeatureSource.file(file));
    }

    static MarkdownTheme withFooter(MarkdownTheme base) {
        return MarkdownTheme.builder(base).tokens(base.tokens().withFooter(FooterTokens.pageNumbers())).build();
    }

    private static MarkdownComposer composer(MarkdownTheme theme, boolean smartPunctuation) {
        return MarkdownComposer.builder().theme(theme).smartPunctuation(smartPunctuation).build();
    }

    @SuppressWarnings("unchecked")
    private Rendering<FeaturePdf> pdf(String target, Theme theme, MarkdownComposer composer, String file) {
        return (Rendering<FeaturePdf>) cache.computeIfAbsent(target, t -> Rendering.of(t,
                () -> FeaturePdf.read(composer.renderFile(FeatureSource.file(file)).toPdfBytes(), theme.label)));
    }

    @SuppressWarnings("unchecked")
    private Rendering<FeatureDocx> docx(String target, MarkdownComposer composer, String file) {
        return (Rendering<FeatureDocx>) cache.computeIfAbsent(target, t -> Rendering.of(t,
                () -> FeatureDocx.read(composer.renderFile(FeatureSource.file(file)).toDocxBytes())));
    }
}
