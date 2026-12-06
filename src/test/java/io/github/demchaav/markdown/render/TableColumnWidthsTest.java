package io.github.demchaav.markdown.render;

import com.demcha.compose.GraphCompose;
import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.node.DocumentLinkOptions;
import com.demcha.compose.document.node.InlineRun;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentInsets;
import com.demcha.compose.document.style.DocumentTextStyle;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import org.assertj.core.data.Offset;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Function;
import java.util.function.Supplier;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The probe session's lifetime, and the rule that shares a table's width between its columns. */
class TableColumnWidthsTest {

    private static final DocumentTextStyle BODY = DocumentTextStyle.builder().fontName(FontName.HELVETICA).size(10)
            .build();

    /** Hands out probe sessions as the renderer opens them, and keeps them to look at afterwards. */
    private static final class Sessions implements Supplier<DocumentSession> {
        final List<DocumentSession> opened = new ArrayList<>();

        @Override
        public DocumentSession get() {
            DocumentSession session = GraphCompose.document().pageSize(14_400, 14_400).margin(0, 0, 0, 0).create();
            opened.add(session);
            return session;
        }
    }

    private static RichText text(String text) {
        return RichText.empty().style(text, BODY);
    }

    @Test
    void theProbeSessionIsClosedAfterMeasuring() {
        Sessions sessions = new Sessions();
        TableColumnWidths.Content content = TableColumnWidths.measure(
                List.of(List.of(text("ID"), text("001")), List.of(text("Description"), text("two words"))),
                List.of(), sessions);
        assertThat(content.natural()[0]).isPositive();
        assertThat(sessions.opened).hasSize(1);
        assertThat(sessions.opened.get(0).isClosed()).isTrue();
    }

    @Test
    void theProbeSessionIsClosedWhenMeasuringFails() {
        Sessions sessions = new Sessions();
        FontFamilyDefinition missing = FontFamilyDefinition.classpath(FontName.HELVETICA, "no/such/font.ttf").build();
        assertThatThrownBy(() -> TableColumnWidths.measure(List.of(List.of(text("ID"))), List.of(missing), sessions))
                .isInstanceOf(RuntimeException.class);
        assertThat(sessions.opened).hasSize(1);
        assertThat(sessions.opened.get(0).isClosed()).isTrue();
    }

    @Test
    void aTableOfEmptyCellsOpensNoSession() {
        Sessions sessions = new Sessions();
        TableColumnWidths.Content content = TableColumnWidths.measure(
                List.of(List.of(RichText.empty()), List.of(RichText.empty())), List.of(), sessions);
        assertThat(sessions.opened).isEmpty();
        assertThat(content.natural()).containsExactly(0, 0);
        assertThat(content.word()).containsExactly(0, 0);
    }

    @Test
    void aCellOfSeveralWordsIsAsWideAsItsLineAndItsWidestWord() {
        TableColumnWidths.Content both = TableColumnWidths.measure(
                List.of(List.of(text("tiny enormousword"))), List.of(), new Sessions());
        TableColumnWidths.Content word = TableColumnWidths.measure(
                List.of(List.of(text("enormousword"))), List.of(), new Sessions());
        assertThat(both.word()[0]).isCloseTo(word.natural()[0], Offset.offset(1e-9));
        assertThat(both.natural()[0]).isGreaterThan(both.word()[0]);
    }

    // ------------------------------------------------------------ widths kept by the probe

    /** A layOut that gives each paragraph a made-up width and records what it was asked. */
    private static final class CountingLayOut implements Function<Map<List<InlineRun>, String>, Map<String, Double>> {
        final List<List<List<InlineRun>>> calls = new ArrayList<>();
        private double next = 10;

        @Override
        public Map<String, Double> apply(Map<List<InlineRun>, String> names) {
            calls.add(List.copyOf(names.keySet()));
            Map<String, Double> widths = new HashMap<>();
            names.values().forEach(name -> widths.put(name, next++));
            return widths;
        }
    }

    @Test
    void aCellMeasuredBeforeIsNotLaidOutAgain() {
        CountingLayOut layOut = new CountingLayOut();
        Map<List<InlineRun>, Double> known = new HashMap<>();
        List<List<RichText>> table = List.of(List.of(text("ID"), text("two words")));

        TableColumnWidths.Content first = TableColumnWidths.measure(table, layOut, known);
        TableColumnWidths.Content again = TableColumnWidths.measure(table, layOut, known);

        assertThat(layOut.calls).hasSize(1);
        assertThat(again.natural()).containsExactly(first.natural());
        assertThat(again.word()).containsExactly(first.word());
    }

    @Test
    void onlyTheCellsNotMeasuredBeforeAreLaidOutInOneCall() {
        CountingLayOut layOut = new CountingLayOut();
        Map<List<InlineRun>, Double> known = new HashMap<>();
        TableColumnWidths.measure(List.of(List.of(text("ID"))), layOut, known);

        TableColumnWidths.measure(List.of(List.of(text("ID"), text("Name")), List.of(text("ID"))), layOut, known);

        assertThat(layOut.calls).hasSize(2);
        assertThat(layOut.calls.get(1)).containsExactly(text("Name").runs());
    }

    @Test
    void aCellInAnotherStyleIsLaidOutAgain() {
        DocumentTextStyle bold = DocumentTextStyle.builder().fontName(FontName.HELVETICA_BOLD).size(10).build();
        List<RichText> others = List.of(
                RichText.empty().style("Total", bold),
                RichText.empty().style("Total", BODY.withSize(12)),
                RichText.empty().highlight("Total", BODY, DocumentColor.rgb(240, 240, 240), 2, DocumentInsets.of(2)),
                RichText.empty().with("Total", BODY, new DocumentLinkOptions("https://example.com")));
        for (RichText other : others) {
            CountingLayOut layOut = new CountingLayOut();
            Map<List<InlineRun>, Double> known = new HashMap<>();
            TableColumnWidths.measure(List.of(List.of(text("Total"))), layOut, known);

            TableColumnWidths.measure(List.of(List.of(other)), layOut, known);

            assertThat(layOut.calls).as(other.runs().toString()).hasSize(2);
            assertThat(layOut.calls.get(1)).as(other.runs().toString()).containsExactly(other.runs());
        }
    }

    @Test
    void aChipWithAnotherBackgroundIsLaidOutAgain() {
        DocumentColor grey = DocumentColor.rgb(240, 240, 240);
        RichText chip = RichText.empty().highlight("Total", BODY, grey, 2, DocumentInsets.of(2));
        RichText wider = RichText.empty().highlight("Total", BODY, grey, 2, DocumentInsets.of(6));
        CountingLayOut layOut = new CountingLayOut();
        Map<List<InlineRun>, Double> known = new HashMap<>();
        TableColumnWidths.measure(List.of(List.of(chip)), layOut, known);

        TableColumnWidths.measure(List.of(List.of(wider)), layOut, known);

        assertThat(layOut.calls).hasSize(2);
        assertThat(layOut.calls.get(1)).containsExactly(wider.runs());
    }

    @Test
    void theProbeGivesTheWidthsANewMeasurementGives() {
        // the second table repeats cells of the first, some in another style, and adds new ones
        List<List<RichText>> first = List.of(List.of(text("ID"), text("001"), text("Total")),
                List.of(text("Description"), text("two words"), RichText.empty().code("chip")));
        List<List<RichText>> second = List.of(List.of(text("ID"), RichText.empty().bold("Total"), text("002")),
                List.of(text("two words"), RichText.empty().code("chip"), text("three more words")));
        try (TableColumnWidths.Probe probe = new TableColumnWidths.Probe(List.of(), new Sessions())) {
            probe.measure(first);
            TableColumnWidths.Content kept = probe.measure(second);
            TableColumnWidths.Content fresh = TableColumnWidths.measure(second, List.of(), new Sessions());

            assertThat(kept.natural()).containsExactly(fresh.natural());
            assertThat(kept.word()).containsExactly(fresh.word());
        }
    }

    @Test
    void contentThatFitsGetsItsNeedAndTheRestByThatNeed() {
        double[] widths = TableColumnWidths.share(200, new double[]{10, 50}, new double[]{10, 20}, 4);
        // needs: 10 + 8 + 1 = 19 and 50 + 8 + 1 = 59; 122 left, shared 19:59.
        assertThat(widths[0]).isCloseTo(19 + 122 * 19 / 78.0, Offset.offset(1e-9));
        assertThat(widths[1]).isCloseTo(59 + 122 * 59 / 78.0, Offset.offset(1e-9));
    }

    @Test
    void contentThatDoesNotFitKeepsEachWordAndSharesTheRestByWhatIsMissing() {
        double[] widths = TableColumnWidths.share(200, new double[]{60, 300, 500}, new double[]{20, 40, 30}, 4);
        // needs 69, 309, 509; least 29, 49, 39. An even share (66.7) holds none of the needs, so
        // each column gets its widest word and the 83 left go 40:260:470.
        assertThat(widths[0]).isCloseTo(29 + 83 * 40 / 770.0, Offset.offset(1e-9));
        assertThat(widths[1]).isCloseTo(49 + 83 * 260 / 770.0, Offset.offset(1e-9));
        assertThat(widths[2]).isCloseTo(39 + 83 * 470 / 770.0, Offset.offset(1e-9));
    }

    @Test
    void aColumnThatNeedsLessThanAnEvenShareKeepsItsLine() {
        double[] widths = TableColumnWidths.share(200, new double[]{21, 500}, new double[]{12, 40}, 4);
        // needs 30 and 509; 30 is within an even share (100), so the first column keeps its line.
        assertThat(widths[0]).isCloseTo(30, Offset.offset(1e-9));
        assertThat(widths[1]).isCloseTo(170, Offset.offset(1e-9));
    }

    @Test
    void aColumnKeepsItsLineOnlyWhileTheOthersCanHoldTheirWords() {
        double[] widths = TableColumnWidths.share(100, new double[]{31, 300}, new double[]{1, 61}, 4);
        // needs 40 and 309, least 10 and 70: 40 is within an even share (50), but would leave the
        // second column 60 of the 70 its word needs, so both get their word and share the 20 left.
        assertThat(widths[0]).isCloseTo(10 + 20 * 30 / 269.0, Offset.offset(1e-9));
        assertThat(widths[1]).isCloseTo(70 + 20 * 239 / 269.0, Offset.offset(1e-9));
    }

    @Test
    void wordsWiderThanTheTableKeepTheNarrowColumnsWhole() {
        double[] widths = TableColumnWidths.share(100, new double[]{10, 300, 400}, new double[]{10, 300, 400}, 4);
        // The first column keeps its 19; the other two share 81 equally and wrap.
        assertThat(widths[0]).isCloseTo(19, Offset.offset(1e-9));
        assertThat(widths[1]).isCloseTo(40.5, Offset.offset(1e-9));
        assertThat(widths[2]).isCloseTo(40.5, Offset.offset(1e-9));
    }

    @Test
    void anEmptyColumnGetsOnlyItsPaddingWhenTheRestIsShort() {
        double[] widths = TableColumnWidths.share(100, new double[]{0, 300}, new double[]{0, 40}, 4);
        assertThat(widths[0]).isCloseTo(8, Offset.offset(1e-9));
        assertThat(widths[1]).isCloseTo(92, Offset.offset(1e-9));
    }

    @Test
    void theWidthsAlwaysAddUpToTheTableAndAreEachAboveZero() {
        Random random = new Random(42);
        for (int run = 0; run < 2_000; run++) {
            int count = 1 + random.nextInt(12);
            double[] natural = new double[count];
            double[] word = new double[count];
            for (int c = 0; c < count; c++) {
                natural[c] = random.nextInt(4) == 0 || run % 10 == 0 ? 0 : random.nextDouble() * 900;
                word[c] = natural[c] * random.nextDouble();
            }
            double total = 1 + random.nextDouble() * 600;
            double padding = run % 3 == 0 ? 0 : random.nextDouble() * 10;
            double[] widths = TableColumnWidths.share(total, natural, word, padding);
            assertThat(Arrays.stream(widths).sum()).isCloseTo(total, Offset.offset(1e-9));
            assertThat(Arrays.stream(widths).min().orElse(0)).isPositive();
            assertThat(TableColumnWidths.share(total, natural, word, padding)).containsExactly(widths);
        }
    }
}
