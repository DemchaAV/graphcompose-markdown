package io.github.demchaav.markdown.tables;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A table's header row repeats at the top of every page the table continues on: in PDF the
 * header is drawn again above the first row of each page, and in DOCX the header row, and only
 * that row, is marked {@code w:tblHeader} so that Word repeats it. Every data row is drawn
 * exactly once and in order, so the repeat neither loses nor duplicates rows.
 *
 * <p>Each table's header starts with {@code HSTART} and ends with {@code HEND}, so a header that
 * wraps over many lines can still be found whole; each data row starts with a numbered key
 * {@code R001}, {@code R002}, and so on.
 */
class RepeatedTableHeaderTest {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final Pattern ROW_KEY = Pattern.compile("\\bR(\\d{3})\\b");

    /** A two-column table of {@code rows} numbered rows; {@code header} is the first header cell. */
    private static String table(String header, int rows) {
        StringBuilder out = new StringBuilder("| HSTART " + header + " HEND | Value |\n|---|---|\n");
        for (int i = 1; i <= rows; i++) {
            out.append(String.format(Locale.ROOT, "| R%03d | value of row %d |%n", i, i));
        }
        return out.toString();
    }

    private static String table(int rows) {
        return table("Key", rows);
    }

    /** Every line of {@code text} with {@code prefix} in front, as Markdown nests a block. */
    private static String nest(String text, String prefix) {
        StringBuilder out = new StringBuilder();
        for (String line : text.stripTrailing().split("\n", -1)) {
            out.append(line.isEmpty() ? prefix.stripTrailing() : prefix + line).append('\n');
        }
        return out.toString();
    }

    private static MarkdownComposer composer() {
        return MarkdownComposer.builder().theme(DefaultMarkdownTheme.light()).build();
    }

    @Test
    void oneTablePageHasOneHeaderInPdf() {
        Pages pages = Pages.read(composer().render(table(5)).toPdfBytes());

        assertThat(pages.tablePages()).as("pages the table is on").isEqualTo(1);
        assertThat(pages.headers()).as("headers drawn").isEqualTo(1);
        pages.assertRowsInOrder(5);
    }

    @Test
    void headerRepeatsOnTheSecondPageInPdf() {
        Pages pages = Pages.read(composer().render(table(60)).toPdfBytes());

        assertThat(pages.tablePages()).as("pages the table is on").isEqualTo(2);
        pages.assertHeaderAboveRowsOnEveryPage();
        pages.assertRowsInOrder(60);
    }

    @Test
    void headerRepeatsOnThreeAndMorePagesInPdf() {
        Pages pages = Pages.read(composer().render(table(150)).toPdfBytes());

        assertThat(pages.tablePages()).as("pages the table is on").isGreaterThanOrEqualTo(3);
        pages.assertHeaderAboveRowsOnEveryPage();
        pages.assertRowsInOrder(150);
    }

    @Test
    void tallHeaderRepeatsWholeInPdf() {
        String words = "tall header text ".repeat(60).strip();
        Pages pages = Pages.read(composer().render(table(words, 80)).toPdfBytes());

        assertThat(pages.headerLines()).as("lines of one header").isGreaterThanOrEqualTo(10);
        assertThat(pages.tablePages()).as("pages the table is on").isGreaterThanOrEqualTo(2);
        pages.assertHeaderAboveRowsOnEveryPage();
        pages.assertRowsInOrder(80);
    }

    @Test
    void headerRepeatsForATableInAListItemInPdf() {
        String markdown = "- An item with a long table\n\n" + nest(table(60), "  ");
        Pages pages = Pages.read(composer().render(markdown).toPdfBytes());

        assertThat(pages.tablePages()).as("pages the table is on").isGreaterThanOrEqualTo(2);
        pages.assertHeaderAboveRowsOnEveryPage();
        pages.assertRowsInOrder(60);
    }

    @Test
    void headerRepeatsForATableInAQuoteInPdf() {
        String markdown = "> A quote with a long table\n>\n" + nest(table(60), "> ");
        Pages pages = Pages.read(composer().render(markdown).toPdfBytes());

        assertThat(pages.tablePages()).as("pages the table is on").isGreaterThanOrEqualTo(2);
        pages.assertHeaderAboveRowsOnEveryPage();
        pages.assertRowsInOrder(60);
    }

    /**
     * A header row and a first row that each fit on a page, but not on one page together. The
     * table is split between them: the header ends a page by itself and the rows continue on the
     * next page. The header is not drawn again above the first row, where it would not fit, and
     * every word of both rows is kept. The DOCX still marks only the header row to repeat.
     */
    @Test
    void headerPlusFirstRowTallerThanAPageSplitsBetweenThemAndKeepsEveryWordInPdf() {
        // Columns share the width by content, so the long column gets most of it: 600 words
        // keep the header and the first row each under a page, and the two together over one.
        String words = "word ".repeat(600).strip();
        String markdown = "| HSTART " + words + " HEND | Value |\n|---|---|\n"
                + "| R001 " + words + " | v |\n| R002 | v |\n";

        Pages pages = Pages.read(composer().render(markdown).toPdfBytes());
        Pattern word = Pattern.compile("\\bword\\b");
        int headerPage = -1;
        int firstRowPage = -1;
        int[] wordsOnPage = new int[pages.lines().size()];
        for (int p = 0; p < pages.lines().size(); p++) {
            for (String line : pages.lines().get(p)) {
                headerPage = headerPage < 0 && line.contains("HSTART") ? p : headerPage;
                firstRowPage = firstRowPage < 0 && line.contains("R001") ? p : firstRowPage;
                Matcher m = word.matcher(line);
                while (m.find()) {
                    wordsOnPage[p]++;
                }
            }
        }

        assertThat(headerPage).as("the header is drawn").isGreaterThanOrEqualTo(0);
        assertThat(pages.lines().get(headerPage)).as("the whole header is on one page")
                .anySatisfy(l -> assertThat(l).contains("HEND"));
        assertThat(pages.headers()).as("headers drawn: none fits above the first row").isEqualTo(1);
        assertThat(firstRowPage).as("the first row is on the page after the header").isEqualTo(headerPage + 1);
        assertThat(wordsOnPage[headerPage]).as("header words on the header's page").isEqualTo(600);
        assertThat(wordsOnPage[firstRowPage]).as("first-row words on the first row's page").isEqualTo(600);
        assertThat(Arrays.stream(wordsOnPage).sum()).as("words in the whole PDF").isEqualTo(1200);
        pages.assertRowsInOrder(2);
        assertOnlyHeaderMarked(composer().render(markdown).toDocxBytes(), 2, true);
    }

    @Test
    void onlyTheHeaderRowIsMarkedToRepeatInDocx() {
        assertOnlyHeaderMarked(composer().render(table(60)).toDocxBytes(), 60, true);
    }

    @Test
    void shortTableHeaderIsMarkedToRepeatInDocx() {
        assertOnlyHeaderMarked(composer().render(table(5)).toDocxBytes(), 5, true);
    }

    @Test
    void headerIsMarkedForATableInAListItemInDocx() {
        String markdown = "- An item with a long table\n\n" + nest(table(60), "  ");
        assertOnlyHeaderMarked(composer().render(markdown).toDocxBytes(), 60, true);
    }

    @Test
    void headerIsMarkedForATableInAQuoteInDocx() {
        String markdown = "> A quote with a long table\n>\n" + nest(table(60), "> ");
        assertOnlyHeaderMarked(composer().render(markdown).toDocxBytes(), 60, false);
    }

    /**
     * Each DOCX table holding {@code HSTART} starts with the header row, which is marked
     * {@code w:tblHeader}, and no other row is marked; together their data rows are
     * {@code R001} to {@code rows}, each once and in order. A table directly in the body or in a
     * list is one DOCX table. A quote is written as a panel the engine splits where the PDF page
     * breaks, so its table is written as one DOCX table per piece, each with its own header row.
     *
     * @param oneTable whether the table must stay one DOCX table (not in a quote)
     */
    private static void assertOnlyHeaderMarked(byte[] docx, int rows, boolean oneTable) {
        List<Element> tables = tablesWith(read(docx), "HSTART");
        assertThat(tables).as("the table is in the DOCX").isNotEmpty();
        if (oneTable) {
            assertThat(tables).as("the table is one DOCX table").hasSize(1);
        }
        List<String> keys = new ArrayList<>();
        for (Element table : tables) {
            List<Element> trs = children(table, "tr");
            assertThat(trs.get(0).getTextContent()).as("the first row is the header").contains("HSTART");
            for (int i = 0; i < trs.size(); i++) {
                Element trPr = child(trs.get(i), "trPr");
                Element mark = trPr == null ? null : child(trPr, "tblHeader");
                boolean marked = mark != null && !"0".equals(mark.getAttributeNS(W, "val"))
                        && !"false".equals(mark.getAttributeNS(W, "val"));
                assertThat(marked).as("row %d is marked to repeat", i).isEqualTo(i == 0);
                if (i > 0) {
                    keys.add(trs.get(i).getTextContent().substring(0, 4));
                }
            }
        }
        List<String> expected = new ArrayList<>();
        for (int i = 1; i <= rows; i++) {
            expected.add(String.format(Locale.ROOT, "R%03d", i));
        }
        assertThat(keys).as("data rows in document order").isEqualTo(expected);
    }

    private static Document read(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(true);
                    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(zip.readAllBytes()));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("not a readable DOCX", e);
        }
        throw new IllegalStateException("no word/document.xml");
    }

    /** The innermost table around each run holding {@code text}, in document order. */
    private static List<Element> tablesWith(Document document, String text) {
        List<Element> out = new ArrayList<>();
        NodeList runs = document.getElementsByTagNameNS(W, "t");
        for (int i = 0; i < runs.getLength(); i++) {
            if (runs.item(i).getTextContent().contains(text)) {
                for (Node at = runs.item(i).getParentNode(); at != null; at = at.getParentNode()) {
                    if (at instanceof Element e && W.equals(e.getNamespaceURI()) && "tbl".equals(e.getLocalName())) {
                        out.add(e);
                        break;
                    }
                }
            }
        }
        return out;
    }

    private static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        for (Node at = parent.getFirstChild(); at != null; at = at.getNextSibling()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) {
                out.add(e);
            }
        }
        return out;
    }

    private static Element child(Element parent, String name) {
        List<Element> found = children(parent, name);
        return found.isEmpty() ? null : found.get(0);
    }

    /** The text of each PDF page, line by line from the top, as PDFBox reads it in position order. */
    private record Pages(List<List<String>> lines) {

        static Pages read(byte[] pdf) {
            try (PDDocument document = Loader.loadPDF(pdf)) {
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setSortByPosition(true);
                List<List<String>> out = new ArrayList<>();
                for (int page = 1; page <= document.getNumberOfPages(); page++) {
                    stripper.setStartPage(page);
                    stripper.setEndPage(page);
                    out.add(stripper.getText(document).lines().toList());
                }
                return new Pages(out);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }

        /** How many pages hold at least one data row. */
        int tablePages() {
            int count = 0;
            for (List<String> page : lines) {
                count += page.stream().anyMatch(l -> ROW_KEY.matcher(l).find()) ? 1 : 0;
            }
            return count;
        }

        /** How many times the header's first word is drawn in the whole document. */
        int headers() {
            int count = 0;
            for (List<String> page : lines) {
                count += (int) page.stream().filter(l -> l.contains("HSTART")).count();
            }
            return count;
        }

        /** How many lines the first header takes, from {@code HSTART} to {@code HEND}. */
        int headerLines() {
            for (List<String> page : lines) {
                int start = indexOf(page, "HSTART", 0);
                if (start >= 0) {
                    return indexOf(page, "HEND", start) - start + 1;
                }
            }
            return 0;
        }

        /**
         * On every page with a data row, the whole header ({@code HSTART} to {@code HEND}) is
         * drawn exactly once and above that page's first row.
         */
        void assertHeaderAboveRowsOnEveryPage() {
            for (int p = 0; p < lines.size(); p++) {
                List<String> page = lines.get(p);
                int firstRow = -1;
                for (int i = 0; i < page.size() && firstRow < 0; i++) {
                    firstRow = ROW_KEY.matcher(page.get(i)).find() ? i : -1;
                }
                if (firstRow < 0) {
                    continue;
                }
                int start = indexOf(page, "HSTART", 0);
                assertThat(start).as("the header starts on page %d", p + 1).isGreaterThanOrEqualTo(0);
                assertThat(start).as("the header starts above the first row on page %d", p + 1)
                        .isLessThan(firstRow);
                int end = indexOf(page, "HEND", start);
                assertThat(end).as("the header ends above the first row on page %d", p + 1)
                        .isBetween(start, firstRow - 1);
                assertThat(page.stream().filter(l -> l.contains("HSTART")).count())
                        .as("headers on page %d", p + 1).isEqualTo(1);
            }
            assertThat(headers()).as("headers drawn, one per page with rows").isEqualTo(tablePages());
        }

        /** The data rows are {@code R001} to {@code rows}, each once, in reading order across pages. */
        void assertRowsInOrder(int rows) {
            List<Integer> keys = new ArrayList<>();
            for (List<String> page : lines) {
                for (String line : page) {
                    Matcher m = ROW_KEY.matcher(line);
                    while (m.find()) {
                        keys.add(Integer.parseInt(m.group(1)));
                    }
                }
            }
            List<Integer> expected = new ArrayList<>();
            for (int i = 1; i <= rows; i++) {
                expected.add(i);
            }
            assertThat(keys).as("row keys in reading order").isEqualTo(expected);
        }

        private static int indexOf(List<String> page, String word, int from) {
            for (int i = Math.max(0, from); i < page.size(); i++) {
                if (page.get(i).contains(word)) {
                    return i;
                }
            }
            return -1;
        }
    }
}
