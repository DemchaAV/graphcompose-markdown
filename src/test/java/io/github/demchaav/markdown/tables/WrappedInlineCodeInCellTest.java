package io.github.demchaav.markdown.tables;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;
import org.junit.jupiter.api.Test;

import java.awt.image.BufferedImage;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Inline code that wraps inside a table cell stays readable: the background of each code line is
 * drawn after the line above it, so the lines must be far enough apart that it does not reach
 * into that line. Checked by drawing order and coordinates, and on the page image, where the
 * underscores of every line, which sit lowest, must still show.
 */
class WrappedInlineCodeInCellTest {

    private static final MarkdownTheme THEME = DefaultMarkdownTheme.light();
    /** Wider than any column, so it always wraps, over three lines or more. */
    private static final String IDENTIFIER = "very_long_identifier_without_any_natural_breakpoints_1234567890"
            + "_and_another_very_long_identifier_without_any_natural_breakpoints_0987654321";
    private static final String TABLE = "| ID | Value | Notes |\n|---|---|---|\n"
            + "| 004 | `" + IDENTIFIER + "` | Overflow test |\n";
    private static final float DPI = 300;

    private static byte[] pdf(MarkdownTheme theme) {
        return MarkdownComposer.builder().theme(theme).build().render(TABLE).toPdfBytes();
    }

    private static List<TableOutput.Painted> identifier(TableOutput.Ink ink) {
        List<TableOutput.Painted> glyphs = ink.find(IDENTIFIER);
        assertThat(glyphs).as("the identifier is drawn in full").isNotNull();
        assertThat(glyphs.stream().map(TableOutput.Painted::baseline).distinct().count())
                .as("lines the identifier wraps over").isGreaterThanOrEqualTo(3);
        return glyphs;
    }

    @Test
    void noBackgroundCoversWrappedCodeInACell() {
        TableOutput.Ink ink = TableOutput.ink(pdf(THEME));

        assertThat(ink.covered(identifier(ink))).as("identifier glyphs under a later background").isEmpty();
    }

    @Test
    void underscoresOfEveryWrappedCodeLineShowOnThePageImage() {
        byte[] pdf = pdf(THEME);
        TableOutput.Ink ink = TableOutput.ink(pdf);
        List<BufferedImage> images = TableOutput.pageImages(pdf, DPI);
        List<TableOutput.Painted> underscores = identifier(ink).stream().filter(g -> g.text().equals("_")).toList();

        assertThat(underscores).as("underscores of the identifier").hasSizeGreaterThan(10);
        assertThat(underscores.stream().filter(g -> !showsInk(images.get(g.page()),
                        ink.pageHeights().get(g.page()), g)).map(g -> "x=" + Math.round(g.x()) + " baseline="
                        + Math.round(g.baseline())).toList())
                .as("underscores with no dark pixel where they are drawn").isEmpty();
    }

    /**
     * Shows the cause, and that the cover check can see a cover at all. With no extra leading (a
     * theme multiplier of 1.0) the lines of code are only the font's height apart, and the
     * background of each line, which is taller than that, is drawn over the bottom of the line
     * above. The theme's leading is what keeps them apart. Unlike the two tests above, this one
     * passed before cells had leading too: there the cover showed at every multiplier.
     */
    @Test
    void withoutLeadingTheNextBackgroundCoversTheLineAbove() {
        MarkdownTokens tokens = THEME.tokens();
        MarkdownTheme single = MarkdownTheme.builder(THEME)
                .tokens(tokens.withTypography(tokens.typography().withLineSpacing(1.0))).build();
        TableOutput.Ink ink = TableOutput.ink(pdf(single));

        assertThat(ink.covered(identifier(ink))).as("identifier glyphs under a later background").isNotEmpty();
    }

    /** Whether the lower part of {@code glyph}'s cell, where an underscore is drawn, has a dark pixel. */
    private static boolean showsInk(BufferedImage image, double pageHeight, TableOutput.Painted glyph) {
        double scale = DPI / 72.0;
        int left = (int) Math.ceil(glyph.x() * scale) + 1;
        int right = (int) Math.floor((glyph.x() + glyph.width()) * scale) - 1;
        int top = (int) Math.floor((pageHeight - glyph.baseline()) * scale);
        int bottom = (int) Math.ceil((pageHeight - glyph.baseline() + 0.25 * glyph.size()) * scale);
        for (int y = top; y <= bottom; y++) {
            for (int x = left; x <= right; x++) {
                int rgb = image.getRGB(x, y);
                if ((rgb >> 16 & 0xFF) < 128 && (rgb >> 8 & 0xFF) < 128 && (rgb & 0xFF) < 128) {
                    return true;
                }
            }
        }
        return false;
    }
}
