package io.github.demchaav.markdown.tables;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Wrapped text in a table cell has the same line spacing as a body paragraph of the same font
 * size: the theme's line-spacing multiplier applies in cells too, in PDF and in DOCX. Without it
 * the lines of a cell sit closer together than the font size.
 */
class TableCellLineSpacingTest {

    private static final MarkdownTheme THEME = DefaultMarkdownTheme.light();
    private static final double BODY_SIZE = THEME.tokens().typography().bodySize();
    /** Wider than any column, so it wraps in a cell and in a paragraph alike. */
    private static final String WORDS = "quiet rivers carry small stones past the old mill while the "
            + "evening light settles over fields of barley and the long road home bends twice before "
            + "the village where lamps are lit one by one along the narrow street";

    private static String document() {
        return "PSTART " + WORDS + " PEND\n\n"
                + "| HSTART " + WORDS + " HEND | Key |\n|---|---|\n"
                + "| CSTART " + WORDS + " CEND | 001 |\n";
    }

    private static MarkdownTheme withMultiplier(double multiplier) {
        MarkdownTokens tokens = THEME.tokens();
        return MarkdownTheme.builder(THEME)
                .tokens(tokens.withTypography(tokens.typography().withLineSpacing(multiplier))).build();
    }

    private static byte[] pdf(MarkdownTheme theme) {
        return MarkdownComposer.builder().theme(theme).build().render(document()).toPdfBytes();
    }

    private static byte[] docx(MarkdownTheme theme) {
        return MarkdownComposer.builder().theme(theme).build().render(document()).toDocxBytes();
    }

    /** The distances between the baselines of the lines {@code text} wraps over, top to bottom. */
    private static List<Double> pitches(TableOutput.Ink ink, String text) {
        List<TableOutput.Painted> glyphs = ink.find(text);
        assertThat(glyphs).as("drawn: %s", text).isNotNull();
        List<Double> baselines = new ArrayList<>();
        for (TableOutput.Painted glyph : glyphs) {
            assertThat(glyph.page()).as("on one page: %s", text).isEqualTo(glyphs.get(0).page());
            if (baselines.isEmpty() || baselines.get(baselines.size() - 1) - glyph.baseline() > 1) {
                baselines.add(glyph.baseline());
            }
        }
        List<Double> out = new ArrayList<>();
        for (int i = 1; i < baselines.size(); i++) {
            out.add(baselines.get(i - 1) - baselines.get(i));
        }
        assertThat(out).as("lines of %s", text).hasSizeGreaterThanOrEqualTo(2);
        return out;
    }

    private static double pitch(TableOutput.Ink ink, String text) {
        List<Double> pitches = pitches(ink, text);
        assertThat(pitches).as("every line of %s is the same distance from the last", text)
                .allSatisfy(p -> assertThat(p).isCloseTo(pitches.get(0), Offset.offset(0.01)));
        return pitches.get(0);
    }

    @Test
    void bodyCellLinesAreSpacedLikeABodyParagraphInPdf() {
        TableOutput.Ink ink = TableOutput.ink(pdf(THEME));
        double paragraph = pitch(ink, "PSTART " + WORDS + " PEND");

        assertThat(pitch(ink, "CSTART " + WORDS + " CEND")).as("line pitch in a body cell")
                .isCloseTo(paragraph, Offset.offset(0.01))
                .isGreaterThanOrEqualTo(BODY_SIZE);
    }

    @Test
    void headerCellLinesAreSpacedLikeABodyParagraphInPdf() {
        TableOutput.Ink ink = TableOutput.ink(pdf(THEME));
        double paragraph = pitch(ink, "PSTART " + WORDS + " PEND");

        assertThat(pitch(ink, "HSTART " + WORDS + " HEND")).as("line pitch in a header cell")
                .isCloseTo(paragraph, Offset.offset(0.01))
                .isGreaterThanOrEqualTo(BODY_SIZE);
    }

    /** The cells follow the theme's multiplier, not a fixed leading: a larger one moves the lines apart. */
    @Test
    void cellLineSpacingFollowsTheThemeMultiplierInPdf() {
        double standard = pitch(TableOutput.ink(pdf(THEME)), "CSTART " + WORDS + " CEND");
        double wider = pitch(TableOutput.ink(pdf(withMultiplier(2.0))), "CSTART " + WORDS + " CEND");
        double expected = (2.0 - THEME.tokens().typography().lineSpacing()) * BODY_SIZE;

        assertThat(wider - standard).as("extra pitch from a multiplier of 2.0")
                .isCloseTo(expected, Offset.offset(0.01));
    }

    /**
     * Word has one exact line height for a paragraph and no gap between its lines, so the engine
     * writes a cell's leading into that height. A body paragraph is not compared here: the
     * engine shares its leading out differently where there is no space above it to take from.
     */
    @Test
    void cellLinesAreAsFarApartAsABodyParagraphsOnThePageInDocx() {
        byte[] docx = docx(THEME);
        double page = pitch(TableOutput.ink(pdf(THEME)), "PSTART " + WORDS + " PEND");

        assertThat(TableOutput.inTableCell(docx, "CSTART")).as("the body cell text is in a table cell").isTrue();
        assertThat(TableOutput.inTableCell(docx, "HSTART")).as("the header cell text is in a table cell").isTrue();
        // DOCX stores the line in twentieths of a point, so it is off by up to half of one.
        assertThat(TableOutput.paragraphLine(docx, "CSTART")).as("w:line of a body cell, in points")
                .isCloseTo(page, Offset.offset(0.05))
                .isGreaterThanOrEqualTo(BODY_SIZE);
        assertThat(TableOutput.paragraphLine(docx, "HSTART")).as("w:line of a header cell, in points")
                .isCloseTo(page, Offset.offset(0.05))
                .isGreaterThanOrEqualTo(BODY_SIZE);
    }

    /**
     * A larger multiplier writes a taller line. Not by the whole difference the page shows:
     * where the space above a cell's text cannot give all of its leading, GraphCompose 2.5.3
     * shares the rest out over the lines (at 2.0, 4.75 pt more in Word, 6.6 pt more on the page).
     */
    @Test
    void cellLineSpacingFollowsTheThemeMultiplierInDocx() {
        double standard = TableOutput.paragraphLine(docx(THEME), "CSTART");
        double wider = TableOutput.paragraphLine(docx(withMultiplier(2.0)), "CSTART");

        assertThat(wider).as("w:line of a body cell with a multiplier of 2.0, in points")
                .isGreaterThan(standard + 1);
    }
}
