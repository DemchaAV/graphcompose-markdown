package io.github.demchaav.markdown.composer;

import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.layout.LayoutGraph;
import com.demcha.compose.document.layout.PlacedFragment;
import com.demcha.compose.document.layout.payloads.ParagraphFragmentPayload;
import com.demcha.compose.document.layout.payloads.TableRowFragmentPayload;
import io.github.demchaav.markdown.diagnostics.ClippedContent;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.function.UnaryOperator;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The reader of the layout, on layouts the engine made for real documents, moved or changed one
 * way at a time: where the edge lies, what counts as content, how fragments group into one
 * finding, and when a line can be named.
 */
class ClippedRowsTest {

    private static String words(int count) {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < count; i++) {
            text.append(String.format("word%04d ", i));
        }
        return text.toString().strip();
    }

    /** One table whose tall row runs past the edge of page 2 by one line (see ClippedContentTest). */
    private static final String ONE_LINE_PAST = "| A | B |\n|---|---|\n| " + words(425) + " | s |\n";
    private static final String FAR_PAST = "| A | B |\n|---|---|\n| " + words(1500) + " | s |\n";
    private static final String NOTHING_PAST = "| A | B |\n|---|---|\n| " + words(424) + " | s |\n";

    private static LayoutGraph layout(String markdown) {
        try (DocumentSession session = MarkdownComposer.builder().build().render(markdown).pdfSession()) {
            return session.layoutGraph();
        }
    }

    private static ClippedRows.Tables tables(String markdown) {
        FlexmarkAstMapper mapper = new FlexmarkAstMapper();
        com.vladsch.flexmark.util.ast.Document tree = new FlexmarkMarkdownParser().parse(markdown);
        return ClippedRows.Tables.of(mapper.map(tree), SourceTrees.of(tree), mapper);
    }

    private static PlacedFragment moved(PlacedFragment f, double dy) {
        return new PlacedFragment(f.path(), f.fragmentIndex(), f.pageIndex(), f.x(), f.y() + dy, f.width(),
                f.height(), f.margin(), f.padding(), f.payload());
    }

    private static LayoutGraph changed(LayoutGraph graph, UnaryOperator<PlacedFragment> change) {
        List<PlacedFragment> fragments = new ArrayList<>();
        graph.fragments().forEach(f -> fragments.add(change.apply(f)));
        return graph.withFragments(fragments);
    }

    /**
     * The lowest bottom of a fragment on {@code page} (0-based): of any fragment, or of the text
     * alone, leaving out the table rows' frames.
     */
    private static double lowest(LayoutGraph graph, int page, boolean textOnly) {
        return graph.fragments().stream()
                .filter(f -> f.pageIndex() == page && !(textOnly && f.payload() instanceof TableRowFragmentPayload))
                .mapToDouble(PlacedFragment::y).min().orElseThrow();
    }

    /** The layout with every fragment of page 2 moved so that its lowest fragment ends at {@code bottom}. */
    private static LayoutGraph endingAt(double bottom, boolean textOnly) {
        LayoutGraph graph = layout(ONE_LINE_PAST);
        double dy = bottom - lowest(graph, 1, textOnly);
        return changed(graph, f -> f.pageIndex() == 1 ? moved(f, dy) : f);
    }

    @Test
    void aRowWithinTheToleranceOfTheEdgeIsNotCutAndARowPastItIs() {
        double tolerance = ClippedRows.EDGE_TOLERANCE;

        assertThat(ClippedRows.find(endingAt(-tolerance / 2, false), tables(ONE_LINE_PAST)))
                .as("a rounding error below the edge").isEmpty();
        assertThat(ClippedRows.find(endingAt(0, false), tables(ONE_LINE_PAST))).as("on the edge").isEmpty();
        assertThat(ClippedRows.find(endingAt(-2 * tolerance, false), tables(ONE_LINE_PAST)))
                .as("past the tolerance").singleElement()
                .extracting(ClippedContent::page).isEqualTo(2);
    }

    /** All the text fits; the row's bottom padding and border do not, and are reported, without words. */
    @Test
    void aRowCutOnlyInItsBottomPaddingIsReportedWithoutAnExcerpt() {
        LayoutGraph graph = endingAt(1, true);
        double frame = graph.fragments().stream()
                .filter(f -> f.pageIndex() == 1 && f.payload() instanceof TableRowFragmentPayload)
                .mapToDouble(PlacedFragment::y).min().orElseThrow();
        assertThat(frame).as("the row's padding runs past the edge").isLessThan(-ClippedRows.EDGE_TOLERANCE);

        assertThat(ClippedRows.find(graph, tables(ONE_LINE_PAST))).singleElement()
                .satisfies(cut -> {
                    assertThat(cut.page()).isEqualTo(2);
                    assertThat(cut.line()).hasValue(3);
                    assertThat(cut.excerpt()).isEmpty();
                });
    }

    @Test
    void everythingATableLosesOnAPageIsOneFinding() {
        LayoutGraph graph = layout(FAR_PAST);
        long past = graph.fragments().stream()
                .filter(f -> f.y() < -ClippedRows.EDGE_TOLERANCE && !(f.payload() instanceof TableRowFragmentPayload))
                .count();
        assertThat(past).as("the tall cell and the centred short cell both run past").isGreaterThanOrEqualTo(2);

        assertThat(ClippedRows.find(graph, tables(FAR_PAST))).singleElement()
                .satisfies(cut -> {
                    assertThat(cut.page()).isEqualTo(2);
                    assertThat(cut.line()).hasValue(3);
                    assertThat(cut.excerpt()).startsWith("word0000");
                });
    }

    /** Nothing but a table row is found past the edge in Markdown; anything else is still reported. */
    @Test
    void contentPastTheEdgeOutsideATableIsReportedWithoutALine() {
        LayoutGraph graph = layout(NOTHING_PAST);
        assertThat(ClippedRows.find(graph, tables(NOTHING_PAST))).as("premise: nothing is cut").isEmpty();
        PlacedFragment paragraph = graph.fragments().stream()
                .filter(f -> f.payload() instanceof ParagraphFragmentPayload p && p.lines().size() > 1)
                .findFirst().orElseThrow();
        PlacedFragment outside = new PlacedFragment("ContainerNode[0]/Body[0]/ParagraphNode[1]", 0,
                paragraph.pageIndex(), paragraph.x(), -5, paragraph.width(), paragraph.height(),
                paragraph.margin(), paragraph.padding(), paragraph.payload());
        List<PlacedFragment> fragments = new ArrayList<>(graph.fragments());
        fragments.add(outside);

        assertThat(ClippedRows.find(graph.withFragments(fragments), tables(NOTHING_PAST))).singleElement()
                .satisfies(cut -> {
                    assertThat(cut.page()).isEqualTo(paragraph.pageIndex() + 1);
                    assertThat(cut.line()).isEmpty();
                    assertThat(cut.excerpt()).startsWith("word0000");
                    assertThat(cut.message()).doesNotContain("table row");
                });
    }

    @Test
    void rowsLaidOutOtherwiseThanTheSourceCountsThemGiveTheTablesLine() {
        String markdown = "Intro.\n\n" + FAR_PAST;
        String oneRowMore = "Intro.\n\n| A | B |\n|---|---|\n| a | b |\n| " + words(1500) + " | s |\n";

        assertThat(ClippedRows.find(layout(markdown), tables(markdown))).singleElement()
                .extracting(cut -> cut.line().orElse(-1)).as("premise: the row's line").isEqualTo(5);
        assertThat(ClippedRows.find(layout(markdown), tables(oneRowMore))).singleElement()
                .extracting(cut -> cut.line().orElse(-1)).as("the table's line").isEqualTo(3);
    }

    /** A header row drawn again at the top of each page the table continues on is one row. */
    @Test
    void aHeaderRepeatedOnLaterPagesIsCountedOnce() {
        StringBuilder markdown = new StringBuilder("| A | B |\n|---|---|\n");
        for (int r = 0; r < 80; r++) {
            markdown.append("| a").append(r).append(" | b |\n");
        }
        markdown.append("| ").append(words(1500)).append(" | s |\n");
        LayoutGraph graph = layout(markdown.toString());
        long rowFragments = graph.fragments().stream()
                .filter(f -> f.payload() instanceof TableRowFragmentPayload).count();
        assertThat(rowFragments).as("premise: the header is drawn again on a later page").isGreaterThan(82);

        assertThat(ClippedRows.find(graph, tables(markdown.toString())))
                .extracting(cut -> cut.line().orElse(-1)).containsExactly(83);
    }

    @Test
    void aLayoutWhoseTablesAreNotTheDocumentsNamesNoLine() {
        String twoTables = "| X |\n|---|\n| x |\n\n" + FAR_PAST;
        String otherColumns = "| A | B | C |\n|---|---|---|\n| a | b | c |\n";

        assertThat(ClippedRows.find(layout(FAR_PAST), tables(twoTables))).singleElement()
                .satisfies(cut -> assertThat(cut.line()).as("one table laid out, two in the document").isEmpty());
        assertThat(ClippedRows.find(layout(FAR_PAST), tables(otherColumns))).singleElement()
                .satisfies(cut -> assertThat(cut.line()).as("two columns laid out, three in the document").isEmpty());
        assertThat(ClippedRows.find(layout(FAR_PAST), ClippedRows.Tables.NONE)).singleElement()
                .satisfies(cut -> assertThat(cut.line()).as("no source").isEmpty());
    }

    /** The source's tables, which may take a parse of the whole text, are read only for a cut. */
    @Test
    void theDocumentsTablesAreAskedForOnlyWhenSomethingIsCut() {
        int[] asked = {0};
        java.util.function.Supplier<ClippedRows.Tables> counting = () -> {
            asked[0]++;
            return tables(FAR_PAST);
        };

        assertThat(ClippedRows.find(layout(NOTHING_PAST), counting)).isEmpty();
        assertThat(asked[0]).as("nothing cut").isZero();
        assertThat(ClippedRows.find(layout(FAR_PAST), counting)).hasSize(1);
        assertThat(asked[0]).as("a cut row").isEqualTo(1);
    }

    @Test
    void theExcerptIsTheFirstWholeWordsWithinFortyCharacters() {
        assertThat(ClippedRows.firstWords("  one\u00A0two\n three  ")).isEqualTo("one two three");
        assertThat(ClippedRows.firstWords(words(10))).isEqualTo("word0000 word0001 word0002 word0003");
        assertThat(ClippedRows.firstWords("x".repeat(50))).as("one long word").isEqualTo("x".repeat(40));
        assertThat(ClippedRows.firstWords("a".repeat(19) + " " + "b".repeat(20) + " ccc"))
                .as("the limit between two words").isEqualTo("a".repeat(19) + " " + "b".repeat(20));
        assertThat(ClippedRows.firstWords("")).isEmpty();
    }
}
