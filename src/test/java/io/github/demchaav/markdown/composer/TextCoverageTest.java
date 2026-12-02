package io.github.demchaav.markdown.composer;

import com.demcha.compose.GraphCompose;
import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.node.ListMarker;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The library builds its lists and table cells out of paragraphs, but a custom renderer may add
 * the engine's own list node and plain-text table cells. Their text is checked too, against what
 * the PDF really draws. (The markers of an engine list node are not checked: the engine chooses
 * and may replace them during layout.)
 */
class TextCoverageTest {

    @Test
    void engineListItemsAndPlainTableCellsAreChecked() throws IOException {
        try (DocumentSession session = GraphCompose.document().create()) {
            session.pageFlow(flow -> flow.addSection("Body", body -> body
                    .addList(list -> list.noMarker().markerFor(1, ListMarker.none()).items("Жук")
                            .addItem("Дом", nested -> nested.noMarker().items("Кот")))
                    .addTable(table -> table.autoColumns(2).headerRow("Ёж", "B").row("Ящик", "ok"))));

            List<MarkdownDiagnostic> diagnostics = TextCoverage.check(session.roots(), DefaultMarkdownTheme.light());

            assertThat(diagnostics).extracting(d -> ((MissingGlyph) d).codePoint())
                    .contains((int) 'Ж', (int) 'Д', (int) 'К', (int) 'Ё', (int) 'Я');
            assertThat(predicted(diagnostics)).isEqualTo(drawn(session.toPdfBytes()));
        }
    }

    private static Map<String, Integer> predicted(List<MarkdownDiagnostic> diagnostics) {
        Map<String, Integer> perFont = new TreeMap<>();
        for (MarkdownDiagnostic d : diagnostics) {
            MissingGlyph g = (MissingGlyph) d;
            perFont.merge(g.font(), g.occurrences(), Integer::sum);
        }
        return perFont;
    }

    private static Map<String, Integer> drawn(byte[] pdf) throws IOException {
        Map<String, Integer> perFont = new TreeMap<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            new PDFTextStripper() {
                @Override
                protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement) throws IOException {
                    if ("?".equals(font.toUnicode(code))) {
                        perFont.merge(font.getName(), 1, Integer::sum);
                    }
                    super.showGlyph(matrix, font, code, displacement);
                }
            }.getText(document);
        }
        return perFont;
    }
}
