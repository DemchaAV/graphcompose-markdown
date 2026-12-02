package io.github.demchaav.markdown.tables;

import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;
import io.github.demchaav.markdown.theme.tokens.SpacingTokens;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Table columns share the width their container leaves by their content: short values get
 * narrow columns, long text gets the room, a column holds its widest word where that fits, and
 * the table keeps its width. The DOCX grid carries the widths, which the PDF uses too.
 */
class TableColumnWidthTest {

    private static final MarkdownTheme THEME = DefaultMarkdownTheme.light();
    private static final MarkdownTokens TOKENS = THEME.tokens();
    /** The width of a table at the top level: the content width less two points for its borders. */
    private static final double WIDTH = TOKENS.page().contentWidth() - 2;
    private static final double PADDING = TOKENS.spacing().tableCellPadding();
    /** The DOCX grid is in twentieths of a point (twips); a rounded column is off by at most half a twip. */
    private static final double TWIP = 0.025;

    private static final String PROSE = "This description is long enough to need several lines in any column "
            + "it could get, so the columns next to it only get what their own content needs and it takes "
            + "the rest of the width of the table.";

    private static byte[] pdf(MarkdownTheme theme, String markdown) {
        return MarkdownComposer.builder().theme(theme).build().render(markdown).toPdfBytes();
    }

    private static byte[] docx(MarkdownTheme theme, String markdown) {
        return MarkdownComposer.builder().theme(theme).build().render(markdown).toDocxBytes();
    }

    private static double[] columns(String markdown) {
        List<double[]> grids = TableOutput.docxColumns(docx(THEME, markdown));
        assertThat(grids).hasSize(1);
        return grids.get(0);
    }

    private static double sum(double[] widths) {
        return Arrays.stream(widths).sum();
    }

    private static String table(List<String> header, List<List<String>> rows) {
        StringBuilder out = new StringBuilder("| " + String.join(" | ", header) + " |\n");
        out.append("|---".repeat(header.size())).append("|\n");
        for (List<String> row : rows) {
            out.append("| ").append(String.join(" | ", row)).append(" |\n");
        }
        return out.toString();
    }

    @Test
    void shortValuesGetANarrowColumnAndLongTextTheRest() {
        double[] widths = columns(table(List.of("ID", "Description"), List.of(List.of("001", PROSE))));
        assertThat(sum(widths)).isCloseTo(WIDTH, Offset.offset(2 * TWIP));
        assertThat(widths[0]).as("the ID column").isLessThan(WIDTH / 5);
        assertThat(widths[1]).as("the Description column").isGreaterThan(WIDTH * 4 / 5);
    }

    @Test
    void contentThatFitsKeepsItsLinesAndSharesTheRestByItsWidth() {
        String markdown = table(List.of("ID", "Quantity", "Unit price and tax"),
                List.of(List.of("1", "2", "899.00 incl. VAT"), List.of("2", "15", "79.99 incl. VAT")));
        double[] widths = columns(markdown);
        assertThat(sum(widths)).isCloseTo(WIDTH, Offset.offset(3 * TWIP));
        assertThat(widths[0]).isLessThan(widths[1]);
        assertThat(widths[1]).isLessThan(widths[2]);
        List<TableOutput.Glyph> glyphs = TableOutput.glyphs(pdf(THEME, markdown));
        for (String text : List.of("ID", "Quantity", "Unit price and tax", "899.00 incl. VAT", "79.99 incl. VAT")) {
            assertThat(TableOutput.oneLine(glyphs, text)).as("%s on one line", text).isTrue();
        }
    }

    @Test
    void aShortNoteNextToLongTextKeepsItsLine() {
        String markdown = table(List.of("ID", "Description", "Notes"),
                List.of(List.of("001", PROSE, "Normal"), List.of("003", "", "Empty description")));
        assertThat(sum(columns(markdown))).isCloseTo(WIDTH, Offset.offset(3 * TWIP));
        List<TableOutput.Glyph> glyphs = TableOutput.glyphs(pdf(THEME, markdown));
        assertThat(TableOutput.oneLine(glyphs, "Empty description")).isTrue();
        assertThat(TableOutput.oneLine(glyphs, PROSE)).as("the long text wraps").isFalse();
    }

    /**
     * A cell with line breaks is measured as the layout draws it, never wider. GraphCompose 2.5.3
     * drops a line break inside rich text in PDF and draws the lines as one, so today the column
     * is as wide as that one line; the measurement takes the widest line, so once the engine
     * keeps the breaks the column narrows to the widest of them.
     */
    @Test
    void aCellWithLineBreaksIsMeasuredAsItIsLaidOut() {
        double[] broken = columns(table(List.of("Lines", "Description"),
                List.of(List.of("Line one<br>Line two<br>Line three", PROSE))));
        double[] joined = columns(table(List.of("Lines", "Description"),
                List.of(List.of("Line oneLine twoLine three", PROSE))));
        double[] widest = columns(table(List.of("Lines", "Description"), List.of(List.of("Line three", PROSE))));
        assertThat(broken[0]).isLessThanOrEqualTo(joined[0] + 2 * TWIP)
                .isGreaterThanOrEqualTo(widest[0] - 2 * TWIP);
    }

    /** A theme without cell padding still renders a table with an empty column, in PDF and DOCX. */
    @Test
    void anEmptyColumnWithoutCellPaddingStillRenders() {
        var spacing = TOKENS.spacing();
        MarkdownTheme theme = MarkdownTheme.builder(THEME).tokens(TOKENS.withSpacing(new SpacingTokens(
                spacing.blockSpacing(), spacing.headingSpaceAbove(), spacing.headingSpaceBelow(),
                spacing.listItemSpacing(), spacing.listIndent(), spacing.codePadding(), spacing.quotePadding(),
                spacing.quoteAccentWidth(), spacing.calloutPadding(), spacing.calloutAccentWidth(), 0))).build();
        String markdown = table(List.of("Name", ""), List.of(List.of("Alice", "")));
        String drawn = TableOutput.glyphs(pdf(theme, markdown)).stream().map(TableOutput.Glyph::text)
                .collect(Collectors.joining());
        assertThat(drawn).contains("Name", "Alice");
        double[] widths = TableOutput.docxColumns(docx(theme, markdown)).get(0);
        assertThat(sum(widths)).isCloseTo(WIDTH, Offset.offset(2 * TWIP));
        assertThat(widths[1]).isPositive();
    }

    @Test
    void emptyCellsAndAnEmptyColumnKeepOnlyThePadding() {
        String markdown = table(List.of("Name", "", "Notes"),
                List.of(List.of("Alice", "", ""), List.of("Bob", "", PROSE)));
        double[] widths = columns(markdown);
        assertThat(sum(widths)).isCloseTo(WIDTH, Offset.offset(3 * TWIP));
        assertThat(widths[1]).as("the empty column").isCloseTo(2 * PADDING, Offset.offset(TWIP));
        assertThat(widths[0]).isLessThan(widths[2]);
        String drawn = TableOutput.glyphs(pdf(THEME, markdown)).stream().map(TableOutput.Glyph::text)
                .collect(Collectors.joining());
        assertThat(drawn).contains("Name", "Notes", "Alice", "Bob", PROSE.replace(" ", "").substring(0, 40));
    }

    @Test
    void aColumnHoldsItsWidestWordWhole() {
        String word = "Supercalifragilisticexpialidocious";
        String markdown = table(List.of("Word", "First", "Second", "Third"),
                List.of(List.of(word, PROSE, PROSE, PROSE)));
        assertThat(sum(columns(markdown))).isCloseTo(WIDTH, Offset.offset(4 * TWIP));
        assertThat(TableOutput.oneLine(TableOutput.glyphs(pdf(THEME, markdown)), word)).isTrue();
    }

    @Test
    void aWordWiderThanAnyColumnWrapsInsideItsCell() {
        String identifier = "very_long_identifier_" + "without_any_natural_breakpoints_".repeat(4) + "end";
        String markdown = table(List.of("ID", "Value"), List.of(List.of("004", "`" + identifier + "`")));
        double[] widths = columns(markdown);
        assertThat(sum(widths)).isCloseTo(WIDTH, Offset.offset(2 * TWIP));
        assertThat(widths[0]).as("the ID column keeps only what it needs").isLessThan(WIDTH / 5);
        List<TableOutput.Glyph> glyphs = TableOutput.glyphs(pdf(THEME, markdown));
        assertThat(TableOutput.oneLine(glyphs, "004")).isTrue();
        assertThat(TableOutput.oneLine(glyphs, identifier)).as("the identifier wraps").isFalse();
        double tableRight = TOKENS.page().margin().left() + WIDTH;
        assertThat(TableOutput.find(glyphs, identifier)).allSatisfy(glyph ->
                assertThat(glyph.right()).isLessThanOrEqualTo(tableRight));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4, 5, 6, 7, 8, 9, 10})
    void oneToTenColumnsFillTheTableWidth(int count) {
        List<String> header = IntStream.rangeClosed(1, count).mapToObj(i -> "H" + i).toList();
        List<String> row = IntStream.rangeClosed(1, count).mapToObj(i -> i == 1 ? PROSE : String.valueOf(i * 7))
                .toList();
        String markdown = table(header, List.of(row));
        double[] widths = columns(markdown);
        assertThat(widths).hasSize(count);
        assertThat(sum(widths)).isCloseTo(WIDTH, Offset.offset(count * TWIP));
        for (int i = 1; i < count; i++) {
            assertThat(widths[i]).as("short column %d", i + 1).isLessThan(widths[0]);
        }
        List<TableOutput.Glyph> glyphs = TableOutput.glyphs(pdf(THEME, markdown));
        for (String label : header) {
            assertThat(TableOutput.oneLine(glyphs, label)).as("%s on one line", label).isTrue();
        }
    }

    @Test
    void aTableInANarrowContainerSharesTheContainersWidth() {
        int depth = 6;
        String quoted = Stream.of(table(List.of("ID", "Description"), List.of(List.of("001", PROSE))).split("\n"))
                .map(line -> "> ".repeat(depth) + line).collect(Collectors.joining("\n"));
        double expected = TOKENS.page().contentWidth()
                - depth * (2 * TOKENS.spacing().quotePadding() + TOKENS.spacing().quoteAccentWidth()) - 2;
        byte[] docx = docx(THEME, "Before.\n\n" + quoted + "\n");
        double[] widths = TableOutput.docxColumns(docx).stream().filter(grid -> grid.length == 2).findFirst()
                .orElseThrow();
        assertThat(sum(widths)).isCloseTo(expected, Offset.offset(2 * TWIP));
        assertThat(widths[0]).isLessThan(widths[1]);
        String drawn = TableOutput.glyphs(pdf(THEME, "Before.\n\n" + quoted + "\n")).stream()
                .map(TableOutput.Glyph::text).collect(Collectors.joining());
        assertThat(drawn).contains("ID", "Description", "001", PROSE.replace(" ", "").substring(0, 40));
    }

    @Test
    void aSecondRenderGivesTheSameWidths() {
        String markdown = table(List.of("ID", "Description"), List.of(List.of("001", PROSE)));
        double[] first = columns(markdown);
        assertThat(first[0]).isLessThan(first[1]);
        assertThat(columns(markdown)).containsExactly(first);
        assertThat(TableOutput.glyphs(pdf(THEME, markdown))).isEqualTo(TableOutput.glyphs(pdf(THEME, markdown)));
    }

    /** Left-aligned header labels start one padding into their column, so their starts give the PDF columns. */
    @Test
    void pdfAndDocxUseTheSameWidths() {
        List<String> header = List.of("Alpha", "Bravo", "Charlie", "Delta");
        String markdown = table(header, List.of(List.of("1", "a short note", PROSE, "22")));
        double[] widths = columns(markdown);
        assertThat(widths[0]).isLessThan(widths[2]);
        List<TableOutput.Glyph> glyphs = TableOutput.glyphs(pdf(THEME, markdown));
        double first = TableOutput.find(glyphs, header.get(0)).get(0).x();
        double offset = 0;
        for (int i = 1; i < header.size(); i++) {
            offset += widths[i - 1];
            assertThat(TableOutput.find(glyphs, header.get(i)).get(0).x() - first)
                    .as("start of column %d", i + 1).isCloseTo(offset, Offset.offset(i * TWIP + 0.01));
        }
    }

    /**
     * A theme may register its own font under a name the cells use. The cells are measured with
     * the theme's fonts, as they are drawn: here the body font is replaced by a monospaced one, in
     * which this word is almost three times as wide as in Helvetica, and it still fits its column.
     */
    @Test
    void cellsAreMeasuredWithTheThemesRegisteredFonts() {
        FontFamilyDefinition wide = FontFamilyDefinition.classpath(FontName.HELVETICA,
                "fonts/google/jetbrainsmono/JetBrainsMono-Regular.ttf").build();
        MarkdownTheme theme = MarkdownTheme.builder(THEME).fontFamily(wide).build();
        String word = "i".repeat(30);
        String markdown = table(List.of("Word", "First", "Second", "Third"),
                List.of(List.of(word, PROSE, PROSE, PROSE)));
        assertThat(TableOutput.oneLine(TableOutput.glyphs(pdf(theme, markdown)), word)).isTrue();
    }

    @Test
    void productCodeUsesNoEngineInternals() throws IOException {
        try (Stream<Path> files = Files.walk(Path.of(System.getProperty("basedir", "."), "src", "main", "java"))) {
            List<String> offenders = files.filter(file -> file.toString().endsWith(".java"))
                    .filter(file -> {
                        try {
                            return Files.readAllLines(file).stream()
                                    .anyMatch(line -> line.contains("com.demcha.compose.engine."));
                        } catch (IOException e) {
                            throw new IllegalStateException(e);
                        }
                    })
                    .map(Path::toString).toList();
            assertThat(offenders).isEmpty();
        }
    }
}
