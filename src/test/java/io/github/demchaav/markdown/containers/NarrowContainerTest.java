package io.github.demchaav.markdown.containers;

import org.junit.jupiter.api.Test;

import java.util.List;

import static io.github.demchaav.markdown.containers.Containers.assertPdfTableFills;
import static io.github.demchaav.markdown.containers.Containers.docx;
import static io.github.demchaav.markdown.containers.Containers.nest;
import static io.github.demchaav.markdown.containers.Containers.pdf;
import static io.github.demchaav.markdown.containers.Containers.quoteBar;
import static io.github.demchaav.markdown.containers.Containers.quotePadding;
import static io.github.demchaav.markdown.containers.Containers.textLeft;
import static io.github.demchaav.markdown.containers.Containers.textRight;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Very narrow containers. Fifteen nested quotes leave about 137 pt; a twelve-column table there
 * has columns narrower than the theme's cell padding on both sides, which the engine refuses
 * for a fixed column. The table keeps every cell by giving up side padding, never content.
 * Only when a container leaves no more than the 2 pt a table keeps for its borders does the
 * table fail, with a message that says so; one quote deeper the engine cannot lay out a plain
 * paragraph either.
 */
class NarrowContainerTest {

    private static final List<String> CELLS = List.of("HDRA", "Supercalifragilisticexpialidocious",
            "third", "fourth", "fifth", "sixth", "seventh", "eighth", "ninth", "tenth", "eleventh", "HDRZ");

    private static String wideTable() {
        return "| " + String.join(" | ", CELLS) + " |\n" + "|---".repeat(CELLS.size()) + "|\n"
                + "| " + String.join(" | ", CELLS.stream().map(c -> "r" + c.length()).toList()) + " |\n";
    }

    private static String inQuotes(int depth, String block) {
        String prefix = "> ".repeat(depth);
        return nest("Deep quote.\n\n" + block, prefix);
    }

    @Test
    void manyColumnsInADeepQuoteKeepEveryCellInPdf() {
        int depth = 15;
        byte[] pdf = pdf(inQuotes(depth, wideTable()));
        String drawn = PdfMarks.read(pdf).text();
        for (String cell : CELLS) {
            assertThat(drawn).as("cell %s is drawn", cell).contains(cell);
        }
        assertPdfTableFills(pdf, textLeft() + depth * (quotePadding() + quoteBar()),
                textRight() - depth * quotePadding());
    }

    @Test
    void manyColumnsInADeepQuoteKeepEveryCellInDocx() {
        DocxTables tables = DocxTables.read(docx("# Heading\n\n" + inQuotes(15, wideTable())));
        String text = tables.allText();
        for (String cell : CELLS) {
            assertThat(text).as("cell %s is written", cell).contains(cell);
        }
        // Laid out, not written as a fallback: the heading is kept with the next paragraph.
        assertThat(tables.count("keepNext")).as("headings kept with the next paragraph").isPositive();
    }

    @Test
    void containerWithNoWidthLeftReportsTheTable() {
        assertThatThrownBy(() -> pdf(inQuotes(21, Containers.TABLE)))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("No room for a table of 2 columns");
    }

    @Test
    void ruleInAContainerWithNoWidthLeftKeepsTheText() {
        byte[] pdf = pdf(inQuotes(21, "---\n\nAfter the rule."));
        assertThat(PdfMarks.read(pdf).text()).contains("Deepquote.").contains("Aftertherule.");
    }

    @Test
    void engineCannotLayOutTextOneQuoteDeeper() {
        // Why a table that finds no width is reported rather than drawn: 21 quotes leave the engine
        // a fraction of a point, which a paragraph still accepts one glyph per line, and one quote
        // more leaves the engine nothing to lay out at all. This documents the engine (2.5.3), not
        // a promise of this library: if the engine ever lays out text here, revisit the guard.
        assertThatCode(() -> pdf(inQuotes(21, "Text."))).doesNotThrowAnyException();
        assertThatThrownBy(() -> pdf(inQuotes(22, "Text.")))
                .hasMessageContaining("has no horizontal layout space");
    }
}
