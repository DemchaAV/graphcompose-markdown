package io.github.demchaav.markdown.engine;

import com.demcha.compose.GraphCompose;
import com.demcha.compose.document.api.DocumentPageSize;
import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.dsl.TableBuilder;
import com.demcha.compose.document.table.DocumentTableCell;
import com.demcha.compose.document.table.DocumentTableColumn;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Pins the GraphCompose behaviour this library relies on, with the engine's own API and no
 * Markdown, so that a change in the engine shows up here rather than as a wrong document.
 *
 * <p>A hard line break is written as a {@code "\n"} run of rich text, and a table repeats its
 * header with {@code repeatHeader()}; both are checked as the engine draws them.</p>
 */
class EngineFixesTest {

    /** Lines in a tall cell: over half the page's height, and under a whole one. */
    private static final int LINES = 40;

    private static final Offset<Double> HALF_POINT = Offset.offset(0.5);

    @Test
    void aNewlineRunBreaksTheLineInPdf() {
        List<Line> lines = Line.read(pdf(s -> s.dsl().pageFlow(f -> f.addParagraph(p -> p.rich(r -> r
                .plain("First.").plain("\n").plain("Second."))))));

        Line first = Line.of(lines, "First.");
        Line second = Line.of(lines, "Second.");
        assertThat(second.baseline()).as("the second line is below the first").isGreaterThan(first.baseline() + 1);
        assertThat(second.x()).as("the second line starts where the first does").isCloseTo(first.x(), HALF_POINT);
    }

    @Test
    void aNewlineInsideARunBreaksTheLineInPdf() {
        List<Line> lines = Line.read(pdf(s -> s.dsl().pageFlow(f -> f.addParagraph(p -> p.rich(r -> r
                .plain("First.\nSecond."))))));

        assertThat(Line.of(lines, "Second.").baseline()).isGreaterThan(Line.of(lines, "First.").baseline() + 1);
    }

    @Test
    void runsWithoutANewlineStayOnOneLine() {
        List<Line> lines = Line.read(pdf(s -> s.dsl().pageFlow(f -> f.addParagraph(p -> p.rich(r -> r
                .plain("First.").plain(" ").plain("Second."))))));

        assertThat(Line.of(lines, "Second.").baseline()).isCloseTo(Line.of(lines, "First.").baseline(), HALF_POINT);
    }

    @Test
    void aNewlineRunIsOneLineBreakInDocx() {
        String xml = documentXml(docx(s -> s.dsl().pageFlow(f -> f.addParagraph(p -> p.rich(r -> r
                .plain("First.").plain("\n").plain("Second."))))));

        assertThat(xml.split("<w:br/>", -1)).as("one line break").hasSize(2);
        assertThat(xml.indexOf("First.")).isLessThan(xml.indexOf("<w:br/>"));
        assertThat(xml.indexOf("<w:br/>")).isLessThan(xml.indexOf("Second."));
    }

    /**
     * A table that repeats its header, whose header row and first body row cannot share a page,
     * is split like a table without a repeated header: the header ends the first page by itself
     * and the rows follow in order.
     */
    @Test
    void aRepeatedHeaderThatCannotShareAPageWithTheNextRowSplits() {
        List<Line> lines = Line.read(pdf(s -> s.dsl().pageFlow(f -> f.addTable(t -> tallHeaderAndFirstRow()
                .accept(t.repeatHeader())))));

        Line headerStart = Line.of(lines, "HSTART");
        Line headerEnd = Line.of(lines, "HEND");
        Line firstRow = Line.of(lines, "R001");
        assertThat(headerEnd.page()).as("the header row is not split").isEqualTo(headerStart.page());
        assertThat(firstRow.page()).as("the first row starts on the page after the header").isEqualTo(headerEnd.page() + 1);
        assertThat(Line.of(lines, "REND").page()).as("the first row is not split").isEqualTo(firstRow.page());
        assertThat(Line.of(lines, "R002").page()).as("the second row follows the first").isEqualTo(firstRow.page());
    }

    /** Each tall row of that table fits on a page with a short one, so only together are they too tall. */
    @Test
    void eachTallRowOfThatTableFitsOnAPage() {
        List<Line> tallHeader = Line.read(pdf(s -> s.dsl().pageFlow(f -> f.addTable(t -> columns(t.repeatHeader())
                .headerCells(tall("HSTART", "HEND"), DocumentTableCell.text("Value"))
                .rowCells(DocumentTableCell.text("R001"), DocumentTableCell.text("v"))))));
        List<Line> tallRow = Line.read(pdf(s -> s.dsl().pageFlow(f -> f.addTable(t -> columns(t.repeatHeader())
                .headerCells(DocumentTableCell.text("HSTART"), DocumentTableCell.text("Value"))
                .rowCells(tall("R001", "REND"), DocumentTableCell.text("v"))))));

        assertThat(Line.of(tallHeader, "R001").page()).isEqualTo(Line.of(tallHeader, "HSTART").page());
        assertThat(Line.of(tallRow, "REND").page()).isEqualTo(Line.of(tallRow, "HSTART").page());
    }

    private static Consumer<TableBuilder> tallHeaderAndFirstRow() {
        return t -> columns(t)
                .headerCells(tall("HSTART", "HEND"), DocumentTableCell.text("Value"))
                .rowCells(tall("R001", "REND"), DocumentTableCell.text("v"))
                .rowCells(DocumentTableCell.text("R002"), DocumentTableCell.text("v"));
    }

    private static TableBuilder columns(TableBuilder table) {
        return table.columns(DocumentTableColumn.fixed(200), DocumentTableColumn.fixed(100));
    }

    private static DocumentTableCell tall(String first, String last) {
        String[] lines = new String[LINES];
        Arrays.fill(lines, "x");
        lines[0] = first;
        lines[LINES - 1] = last;
        return DocumentTableCell.lines(lines);
    }

    private static byte[] pdf(Consumer<DocumentSession> content) {
        try (DocumentSession session = GraphCompose.document().pageSize(DocumentPageSize.A4).create()) {
            content.accept(session);
            return session.toPdfBytes();
        } catch (Exception e) {
            throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
        }
    }

    private static byte[] docx(Consumer<DocumentSession> content) {
        try (DocumentSession session = GraphCompose.document().pageSize(DocumentPageSize.A4).create()) {
            content.accept(session);
            return session.toDocxBytes();
        } catch (Exception e) {
            throw e instanceof RuntimeException r ? r : new IllegalStateException(e);
        }
    }

    private static String documentXml(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("no word/document.xml");
    }

    /**
     * One piece of text as PDFBox's text extractor writes it, which is one word at a time: its
     * page (from 1), start and baseline. Two words are on one line when their baselines match.
     */
    record Line(int page, String text, double x, double baseline) {

        static Line of(List<Line> lines, String word) {
            return lines.stream().filter(l -> l.text().contains(word)).findFirst()
                    .orElseThrow(() -> new AssertionError("no line with " + word + " in " + lines));
        }

        static List<Line> read(byte[] pdf) {
            List<Line> out = new ArrayList<>();
            try (PDDocument document = Loader.loadPDF(pdf)) {
                PDFTextStripper stripper = new PDFTextStripper() {
                    @Override
                    protected void writeString(String text, List<TextPosition> positions) {
                        if (!positions.isEmpty()) {
                            TextPosition first = positions.get(0);
                            out.add(new Line(getCurrentPageNo(), text, first.getXDirAdj(), first.getYDirAdj()));
                        }
                    }
                };
                stripper.setSortByPosition(true);
                stripper.getText(document);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            return out;
        }
    }
}
