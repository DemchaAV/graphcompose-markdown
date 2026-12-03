package io.github.demchaav.markdown.docx;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Each Markdown table is one real Word table in the DOCX: one {@code w:tbl} with a row per
 * Markdown row and a cell per column on a regular grid, its header row marked as a header
 * ({@code w:tblHeader}), each column aligned as the Markdown says, its links and inline
 * formatting kept, its empty cells present, and its width inside its container.
 *
 * <p>The DOCX also uses tables for other blocks: a code block, a quote or an alert is written as
 * a table of one row and one cell. The first test pins that the benchmark's 15 other tables are
 * all such blocks, so its six Markdown tables can be told apart from them. The widths of the columns are
 * pinned by {@code TableColumnWidthTest}; here only that the grid fills the table.</p>
 *
 * <p>Where a table is indented, in a list or a nested list, the DOCX gives its indent
 * ({@code w:tblInd}) to the text of the first cell: the left edge of the table is that indent
 * less the cell's left margin. This is how Word 16 placed the tables of this DOCX, which sets no
 * compatibility mode: the benchmark's table in a list 18 pt in from the margin, where the PDF
 * draws it, and the tables without an indent at the margin. A DOCX that set a newer
 * compatibility mode would place an indented table differently, and {@link #leftEdge} with it.</p>
 */
class NativeDocxTableTest {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    private static final String BENCHMARK = "/markdown/benchmark/rendering-benchmark.md";
    private static final String LANDSCAPE_URL =
            "https://images.unsplash.com/photo-1470071459604-3b5ec3a7fe05?w=800&q=80";
    private static final String SQUARE_URL =
            "https://github.githubassets.com/images/modules/logos_page/GitHub-Mark.png";

    /** A Markdown table of the benchmark: its header, its number of rows with the header, its alignments. */
    private record Expected(List<String> header, int rows, List<String> alignments) {
    }

    private static final List<Expected> BENCHMARK_TABLES = List.of(
            new Expected(List.of("Product", "Quantity", "Unit Price", "Total"), 6,
                    List.of("left", "right", "right", "right")),
            new Expected(List.of("Left aligned", "Center aligned", "Right aligned"), 4,
                    List.of("left", "center", "right")),
            new Expected(List.of("Feature", "Description", "Status"), 6,
                    List.of("left", "left", "left")),
            new Expected(List.of("ID", "Description", "Notes"), 5,
                    List.of("left", "left", "left")),
            new Expected(List.of("ID", "Component", "Module", "Status", "Description"), 41,
                    List.of("right", "left", "left", "left", "left")),
            new Expected(List.of("Parameter", "Value"), 4,
                    List.of("left", "left")));

    /** Tables in a quote, in a list item and in a nested list item. */
    private static final String NESTED = """
            # Nested tables

            > Quote before the table.
            >
            > | QKey | QValue |
            > |:---|---:|
            > | qa | 1 |
            > | qb | |

            - List item with a table:

              | LKey | LCenter |
              |---|:---:|
              | la | lb |

              1. Nested item with a table:

                 | NKey | NValue | NThird |
                 |---|---|---|
                 | na | nb | nc |

            The end.
            """;

    private static DocxBody benchmark;
    private static DocxBody nested;

    @BeforeAll
    static void render() {
        byte[] landscape = resource("/markdown/benchmark/images/landscape.png");
        byte[] square = resource("/markdown/benchmark/images/square.png");
        ImageResolver images = address -> switch (address) {
            case LANDSCAPE_URL -> Optional.of(landscape);
            case SQUARE_URL -> Optional.of(square);
            default -> Optional.empty();
        };
        MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light()).imageResolver(images).build();
        String source = new String(resource(BENCHMARK), StandardCharsets.UTF_8);
        benchmark = DocxBody.read(MarkdownComposer.create(theme).render(source).toDocxBytes());
        nested = DocxBody.read(MarkdownComposer.builder().build().render(NESTED).toDocxBytes());
    }

    private static byte[] resource(String name) {
        try (InputStream in = NativeDocxTableTest.class.getResourceAsStream(name)) {
            if (in == null) {
                throw new IllegalStateException("missing test resource " + name);
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void everyMarkdownTableOfTheBenchmarkIsExactlyOneWordTable() {
        List<Element> tables = benchmark.tables();
        for (Expected expected : BENCHMARK_TABLES) {
            assertThat(tables.stream().filter(t -> headerTexts(t).equals(expected.header())).count())
                    .as("Word tables with the header %s", expected.header())
                    .isEqualTo(1);
        }
        List<Element> others = tables.stream()
                .filter(t -> BENCHMARK_TABLES.stream().noneMatch(e -> headerTexts(t).equals(e.header())))
                .toList();
        assertThat(others).as("the code blocks, quotes and alerts of the benchmark").hasSize(15);
        for (Element panel : others) {
            assertThat(DocxBody.rows(panel)).as("rows of the block %s", start(panel)).hasSize(1);
            assertThat(DocxBody.cells(DocxBody.rows(panel).get(0))).as("cells of the block %s", start(panel))
                    .hasSize(1);
            assertThat(DocxBody.header(DocxBody.rows(panel).get(0))).as("header mark on the block %s", start(panel))
                    .isFalse();
        }
    }

    @Test
    void eachTableHasARowPerMarkdownRowAndACellPerColumnOnARegularGrid() {
        for (Expected expected : BENCHMARK_TABLES) {
            Element table = table(benchmark, expected.header());
            int columns = expected.header().size();
            List<Element> rows = DocxBody.rows(table);
            assertThat(rows).as("rows of %s", expected.header()).hasSize(expected.rows());
            assertThat(DocxBody.grid(table)).as("grid columns of %s", expected.header()).hasSize(columns);
            for (Element row : rows) {
                List<Element> cells = DocxBody.cells(row);
                assertThat(cells).as("cells of a row of %s", expected.header()).hasSize(columns);
                for (Element cell : cells) {
                    Element properties = DocxBody.child(cell, "tcPr");
                    assertThat(DocxBody.child(properties, "gridSpan")).as("a merged cell").isNull();
                    assertThat(DocxBody.child(properties, "vMerge")).as("a merged cell").isNull();
                    assertThat(DocxBody.child(properties, "hMerge")).as("a merged cell").isNull();
                    assertThat(DocxBody.paragraphs(cell)).as("paragraphs of a cell").hasSize(1);
                }
            }
            assertThat(DocxBody.child(DocxBody.child(table, "tblPr"), "tblpPr"))
                    .as("%s floats", expected.header()).isNull();
        }
        assertThat(firstColumn(table(benchmark, List.of("Product", "Quantity", "Unit Price", "Total"))))
                .containsExactly("Product", "Laptop", "Monitor", "Keyboard", "Mouse", "Total");
        List<String> ids = firstColumn(table(benchmark, List.of("ID", "Component", "Module", "Status", "Description")));
        assertThat(ids).hasSize(41);
        assertThat(ids.get(1)).isEqualTo("01");
        assertThat(ids.get(40)).isEqualTo("40");
    }

    @Test
    void theGridFillsTheTableAndTheTableFitsThePage() {
        for (Expected expected : BENCHMARK_TABLES) {
            Element table = table(benchmark, expected.header());
            int[] grid = DocxBody.grid(table);
            int width = DocxBody.tableProperty(table, "tblW");
            assertThat(Arrays.stream(grid).min().orElse(0)).as("narrowest grid column of %s", expected.header())
                    .isPositive();
            // Each column is rounded to whole twentieths of a point on its own.
            assertThat(Arrays.stream(grid).sum()).as("grid of %s against the table width", expected.header())
                    .isBetween(width - grid.length, width + grid.length);
            assertThat(leftEdge(table) + width).as("right edge of %s", expected.header())
                    .isLessThanOrEqualTo(benchmark.textWidth());
            assertThat(DocxBody.child(DocxBody.child(table, "tblPr"), "tblLayout").getAttributeNS(W, "type"))
                    .as("layout of %s", expected.header()).isEqualTo("fixed");
        }
    }

    @Test
    void onlyTheFirstRowIsMarkedAsTheHeaderAndItIsBold() {
        for (Expected expected : BENCHMARK_TABLES) {
            List<Element> rows = DocxBody.rows(table(benchmark, expected.header()));
            assertThat(DocxBody.header(rows.get(0))).as("header mark on the first row of %s", expected.header())
                    .isTrue();
            assertThat(rows.subList(1, rows.size())).as("body rows of %s marked as header", expected.header())
                    .noneMatch(DocxBody::header);
            for (String name : expected.header()) {
                assertThat(DocxBody.on(DocxBody.runProperties(rows.get(0), name), "b"))
                        .as("bold header cell %s", name).isTrue();
            }
            assertThat(DocxBody.on(DocxBody.runProperties(rows.get(1), DocxBody.text(DocxBody.cells(rows.get(1))
                    .get(0))), "b")).as("bold first body cell of %s", expected.header()).isFalse();
        }
    }

    @Test
    void eachCellIsAlignedAsItsMarkdownColumn() {
        for (Expected expected : BENCHMARK_TABLES) {
            for (Element row : DocxBody.rows(table(benchmark, expected.header()))) {
                List<Element> cells = DocxBody.cells(row);
                for (int column = 0; column < cells.size(); column++) {
                    assertThat(DocxBody.alignment(DocxBody.paragraphs(cells.get(column)).get(0)))
                            .as("alignment of column %d of %s", column, expected.header())
                            .isEqualTo(expected.alignments().get(column));
                }
            }
        }
    }

    @Test
    void linksAndInlineFormattingStayInTheirCells() {
        Element features = table(benchmark, List.of("Feature", "Description", "Status"));
        assertThat(DocxBody.on(DocxBody.runProperties(features, "High-quality"), "b")).as("bold").isTrue();
        assertThat(DocxBody.on(DocxBody.runProperties(features, "Editable"), "i")).as("italic").isTrue();
        assertThat(DocxBody.on(DocxBody.runProperties(features, "Legacy renderer"), "strike"))
                .as("struck through").isTrue();

        Element api = cell(features, "API", 1);
        assertThat(DocxBody.text(api).trim()).isEqualTo("Uses POST /api/documents");
        String code = DocxBody.all(api, "r").stream()
                .filter(run -> DocxBody.child(DocxBody.child(run, "rPr"), "shd") != null)
                .map(DocxBody::text)
                .collect(Collectors.joining());
        assertThat(code).as("the shaded inline code of the cell").isEqualTo("POST /api/documents");

        List<Element> links = DocxBody.all(cell(features, "Documentation", 1), "hyperlink");
        assertThat(links).hasSize(1);
        assertThat(DocxBody.text(links.get(0))).isEqualTo("Read more");
        assertThat(benchmark.target(links.get(0))).isEqualTo("https://example.com");

        Element order = table(benchmark, List.of("Product", "Quantity", "Unit Price", "Total"));
        Element row = DocxBody.rows(order).stream()
                .filter(r -> DocxBody.text(DocxBody.cells(r).get(0)).trim().equals("Total"))
                .findFirst()
                .orElseThrow();
        for (String total : List.of("Total", "15", "£3,146.40")) {
            assertThat(DocxBody.on(DocxBody.runProperties(row, total), "b")).as("bold %s", total).isTrue();
        }
    }

    @Test
    void emptyCellsAreThereAsEmptyCells() {
        Element notes = table(benchmark, List.of("ID", "Description", "Notes"));
        assertThat(rowTexts(notes, "002")).containsExactly("002", "Short text", "");
        assertThat(rowTexts(notes, "003")).containsExactly("003", "", "Empty description");
        Element order = table(benchmark, List.of("Product", "Quantity", "Unit Price", "Total"));
        assertThat(rowTexts(order, "Total")).containsExactly("Total", "15", "", "£3,146.40");
        assertThat(rowTexts(table(nested, List.of("QKey", "QValue")), "qb")).containsExactly("qb", "");
    }

    @Test
    void aTableInAListOrAQuoteIsOneWordTableInsideItsContainer() {
        Element quoted = table(nested, List.of("QKey", "QValue"));
        Element quoteCell = enclosingCell(quoted);
        assertThat(quoteCell).as("the quote's cell around the table").isNotNull();
        assertThat(DocxBody.tableProperty(quoted, "tblW")).as("width of the table in the quote").isPositive();
        assertThat(leftEdge(quoted) + DocxBody.tableProperty(quoted, "tblW"))
                .as("right edge of the table in the quote")
                .isLessThanOrEqualTo(DocxBody.cellWidth(quoteCell) - DocxBody.cellMargin(quoteCell, "left")
                        - DocxBody.cellMargin(quoteCell, "right"));
        assertThat(alignments(quoted)).containsExactly("left", "right");

        Element listed = table(nested, List.of("LKey", "LCenter"));
        Element deeper = table(nested, List.of("NKey", "NValue", "NThird"));
        assertThat(alignments(listed)).containsExactly("left", "center");
        for (Element table : List.of(listed, deeper)) {
            assertThat(enclosingCell(table)).as("a table around a table in a list").isNull();
            assertThat(DocxBody.rows(table)).hasSize(2);
        }
        assertThat(leftEdge(listed)).as("indent of the table in a list").isPositive();
        assertThat(leftEdge(deeper)).as("indent of the table in a nested list").isGreaterThan(leftEdge(listed));
        int textWidth = nested.textWidth();
        for (Element table : List.of(listed, deeper)) {
            assertThat(leftEdge(table) + DocxBody.tableProperty(table, "tblW"))
                    .as("right edge of %s", headerTexts(table))
                    .isLessThanOrEqualTo(textWidth);
        }

        Element benchmarkListed = table(benchmark, List.of("Parameter", "Value"));
        assertThat(leftEdge(benchmarkListed)).as("indent of the benchmark's table in a list").isPositive();
        assertThat(leftEdge(benchmarkListed) + DocxBody.tableProperty(benchmarkListed, "tblW"))
                .isLessThanOrEqualTo(benchmark.textWidth());
    }

    /** The one table whose first row reads {@code header}. */
    private static Element table(DocxBody docx, List<String> header) {
        List<Element> found = docx.tables().stream().filter(t -> headerTexts(t).equals(header)).toList();
        assertThat(found).as("Word tables with the header %s", header).hasSize(1);
        return found.get(0);
    }

    private static List<String> headerTexts(Element table) {
        List<Element> rows = DocxBody.rows(table);
        return rows.isEmpty() ? List.of() : texts(rows.get(0));
    }

    private static List<String> texts(Element row) {
        return DocxBody.cells(row).stream().map(c -> DocxBody.text(c).trim()).toList();
    }

    private static List<String> rowTexts(Element table, String first) {
        return DocxBody.rows(table).stream().map(NativeDocxTableTest::texts)
                .filter(t -> t.get(0).equals(first))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no row starts with " + first));
    }

    private static List<String> firstColumn(Element table) {
        return DocxBody.rows(table).stream().map(r -> texts(r).get(0)).toList();
    }

    private static Element cell(Element table, String first, int column) {
        for (Element row : DocxBody.rows(table)) {
            List<Element> cells = DocxBody.cells(row);
            if (DocxBody.text(cells.get(0)).trim().equals(first)) {
                return cells.get(column);
            }
        }
        throw new AssertionError("no row starts with " + first);
    }

    private static List<String> alignments(Element table) {
        return DocxBody.cells(DocxBody.rows(table).get(1)).stream()
                .map(c -> DocxBody.alignment(DocxBody.paragraphs(c).get(0)))
                .toList();
    }

    /**
     * The left edge of a table from the margin, in twentieths of a point: no indent means the
     * margin; an indent is given to the text of the first cell, so the edge is that indent less
     * the first cell's left margin.
     */
    private static int leftEdge(Element table) {
        int indent = DocxBody.tableProperty(table, "tblInd");
        if (indent == 0) {
            return 0;
        }
        return indent - DocxBody.cellMargin(DocxBody.cells(DocxBody.rows(table).get(0)).get(0), "left");
    }

    /** The table cell that holds {@code table}, or {@code null} for a table of the body. */
    private static Element enclosingCell(Element table) {
        for (Node at = table.getParentNode(); at instanceof Element e; at = at.getParentNode()) {
            if (W.equals(e.getNamespaceURI()) && e.getLocalName().equals("tc")) {
                return e;
            }
        }
        return null;
    }

    private static String start(Element table) {
        String text = DocxBody.text(table);
        return text.substring(0, Math.min(30, text.length()));
    }
}
