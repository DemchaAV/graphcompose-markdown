package io.github.demchaav.markdown.navigation;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.TocNode;
import io.github.demchaav.markdown.render.BookTocRenderer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.action.PDAction;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.apache.pdfbox.text.PDFTextStripperByArea;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Headings, links and navigation, read back from the PDF and the DOCX: Word's heading styles
 * and outline levels, the PDF outline, and where every internal, external and mail link leads.
 */
class DocumentNavigationTest {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** Six levels, a repeated heading, Unicode headings, headings holding code and a link. */
    private static final String HEADINGS = """
            [TOC]

            # Navigation

            Go to [part two](#part-two), [the second repeat](#repeat-1), [Привет](#привет-мир),
            [the code heading](#the-run-method) and [the link heading](#see-the-docs).

            ## Part two

            ### Repeat

            #### Level four

            ##### Level five

            ###### Level six

            ### Repeat

            ## Привет мир

            ## The `run()` method

            ## See [the docs](https://example.com/docs)

            ## Ünïcödé — Straße
            """;

    private static final List<String> TITLES = List.of("Navigation", "Part two", "Repeat", "Level four",
            "Level five", "Level six", "Repeat", "Привет мир", "The run() method", "See the docs",
            "Ünïcödé — Straße");
    private static final List<Integer> LEVELS = List.of(1, 2, 3, 4, 5, 6, 3, 2, 2, 2, 2);

    // ---- DOCX: Word's headings ----

    @Test
    void docxHeadingStylesAndOutlineLevelsMatchTheMarkdownLevels() throws Exception {
        Docx docx = Docx.read(composer().render(HEADINGS).toDocxBytes());

        List<String> titles = new ArrayList<>();
        List<String> styles = new ArrayList<>();
        List<Integer> outlineLevels = new ArrayList<>();
        for (Element p : docx.headings()) {
            titles.add(Docx.text(p));
            String style = docx.styleOf(p);
            styles.add(docx.styleName(style));
            outlineLevels.add(docx.outlineLevel(style));
        }

        assertThat(titles).containsExactlyElementsOf(TITLES);
        // Word's built-in "heading N" at the Markdown level: the Navigation Pane nests by it.
        assertThat(styles).containsExactlyElementsOf(LEVELS.stream().map(l -> "heading " + l).toList());
        // w:outlineLvl is zero-based: H1 is 0, H6 is 5.
        assertThat(outlineLevels).containsExactlyElementsOf(LEVELS.stream().map(l -> l - 1).toList());
    }

    @Test
    void docxDefinesOnlyTheHeadingStylesInUseFromHeadingOne() throws Exception {
        Docx docx = Docx.read(composer().render("# One\n\n## Two\n\nBody.\n").toDocxBytes());

        assertThat(docx.headingStyleIds()).containsExactly("Heading1", "Heading2");
    }

    // ---- DOCX: links ----

    @Test
    void docxInternalLinksPointAtTheBookmarkOfTheirHeading() throws Exception {
        Docx docx = Docx.read(composer().render(HEADINGS).toDocxBytes());
        Map<String, String> headingOf = docx.headingByBookmark();

        Map<String, String> links = docx.internalLinks();
        assertThat(links).containsEntry("part two", "Part two")
                .containsEntry("the second repeat", "Repeat")
                .containsEntry("Привет", "Привет мир")
                .containsEntry("the code heading", "The run() method")
                .containsEntry("the link heading", "See the docs");
        // The second "Repeat" is its own target, not the first one.
        String second = docx.anchorOf("the second repeat");
        assertThat(headingOf.get(second)).isEqualTo("Repeat");
        assertThat(docx.headingBookmarks()).element(6).isEqualTo(second);
        // Every [TOC] entry leads to its own heading.
        assertThat(docx.tocTargets()).containsExactlyElementsOf(TITLES);
    }

    @Test
    void docxExternalAndMailLinksKeepTheirAddresses() throws Exception {
        Docx docx = Docx.read(composer().render("""
                [site](https://example.com/page?q=1), [write](mailto:team@example.com),
                <https://example.org> and <dev@example.com>.
                """).toDocxBytes());

        assertThat(docx.externalLinks())
                .containsEntry("site", "https://example.com/page?q=1")
                .containsEntry("write", "mailto:team@example.com")
                .containsEntry("https://example.org", "https://example.org")
                .containsEntry("dev@example.com", "mailto:dev@example.com");
    }

    @Test
    void docxBookTocPageNumbersReferToTheHeadingBookmarks() throws Exception {
        MarkdownTheme book = MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .renderer(TocNode.class, new BookTocRenderer("Contents")).build();
        Docx docx = Docx.read(MarkdownComposer.create(book)
                .render("[TOC]\n\n# Chapter one\n\n## Section A\n\n# Chapter two\n").toDocxBytes());

        assertThat(docx.pageRefs()).containsExactlyElementsOf(docx.headingBookmarks());
        assertThat(docx.tocTargets()).containsExactly("Chapter one", "Section A", "Chapter two");
    }

    // ---- PDF: outline and links ----

    @Test
    void pdfOutlineNestsEveryHeadingAtItsLevelAndLandsOnIt() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(composer().render(HEADINGS).toPdfBytes())) {
            List<String> titles = new ArrayList<>();
            List<Integer> depths = new ArrayList<>();
            List<String> landing = new ArrayList<>();
            walk(pdf, pdf.getDocumentCatalog().getDocumentOutline(), 0, titles, depths, landing);

            assertThat(titles).containsExactlyElementsOf(TITLES);
            assertThat(depths).containsExactlyElementsOf(LEVELS.stream().map(l -> l - 1).toList());
            // The text right under each destination is that heading. The default PDF font has no
            // Cyrillic glyphs, so the text extracted under the Cyrillic heading is not its title.
            for (int i = 0; i < TITLES.size(); i++) {
                if (!TITLES.get(i).startsWith("Привет")) {
                    assertThat(landing.get(i)).as("under the outline entry " + TITLES.get(i))
                            .startsWith(TITLES.get(i));
                }
            }
        }
    }

    @Test
    void pdfInternalLinksJumpToTheirHeading() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(composer().render(HEADINGS).toPdfBytes())) {
            List<String> titles = new ArrayList<>();
            List<Landing> landings = new ArrayList<>();
            collect(pdf, pdf.getDocumentCatalog().getDocumentOutline(), titles, landings);
            // Compared by position, so the two "Repeat" headings stay apart. A link drawn in
            // several pieces has one annotation per piece, all with the same target.
            List<Landing> goTo = new ArrayList<>();
            for (PDAnnotationLink link : links(pdf)) {
                Landing target = goToTarget(pdf, link);
                if (target != null && (goTo.isEmpty() || !goTo.get(goTo.size() - 1).equals(target))) {
                    goTo.add(target);
                }
            }
            // [TOC] entries first: one per heading, in order, each landing exactly where the outline does.
            assertThat(goTo.subList(0, TITLES.size())).containsExactlyElementsOf(landings);
            // Then the five body links.
            assertThat(goTo.subList(TITLES.size(), goTo.size())).containsExactly(
                    landings.get(1), landings.get(6), landings.get(7), landings.get(8), landings.get(9));
        }
    }

    @Test
    void pdfExternalAndMailLinksKeepTheirAddresses() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(composer().render("""
                [site](https://example.com/page?q=1), [write](mailto:team@example.com),
                <https://example.org> and <dev@example.com>.
                """).toPdfBytes())) {
            List<String> uris = new ArrayList<>();
            for (PDAnnotationLink link : links(pdf)) {
                if (link.getAction() instanceof PDActionURI uri && !uris.contains(uri.getURI())) {
                    uris.add(uri.getURI());
                }
            }
            assertThat(uris).containsExactly("https://example.com/page?q=1", "mailto:team@example.com",
                    "https://example.org", "mailto:dev@example.com");
        }
    }

    // ---- links written for GitHub ----

    /**
     * GitHub turns every space of a heading into a hyphen after dropping punctuation, so a heading
     * with punctuation between words gets a doubled hyphen, and a link copied from the browser is
     * percent-encoded. Both kinds of link must land on the heading in PDF and DOCX. "Install Run"
     * has the single-hyphen anchor, so {@code #install-run} lands there and not on "Install & Run".
     */
    private static final String GITHUB_LINKS = """
            [a](#install--run), [b](#c--java), [c](#q--a-session),
            [d](#%D0%BF%D1%80%D0%B8%D0%B2%D0%B5%D1%82-%D0%BC%D0%B8%D1%80), [e](#install-run).

            ## Install & Run

            ## C++ / Java

            ## Q & A: session

            ## Привет мир

            ## Install Run
            """;

    @Test
    void pdfLinksWrittenForGitHubJumpToTheirHeading() throws Exception {
        try (PDDocument pdf = Loader.loadPDF(composer().render(GITHUB_LINKS).toPdfBytes())) {
            List<String> titles = new ArrayList<>();
            List<Landing> landings = new ArrayList<>();
            collect(pdf, pdf.getDocumentCatalog().getDocumentOutline(), titles, landings);
            List<Landing> goTo = new ArrayList<>();
            for (PDAnnotationLink link : links(pdf)) {
                Landing target = goToTarget(pdf, link);
                if (target != null && !goTo.contains(target)) {
                    goTo.add(target);
                }
            }
            assertThat(goTo).containsExactlyElementsOf(landings);
        }
    }

    @Test
    void docxLinksWrittenForGitHubPointAtTheirHeading() throws Exception {
        Docx docx = Docx.read(composer().render(GITHUB_LINKS).toDocxBytes());

        assertThat(docx.internalLinks())
                .containsEntry("a", "Install & Run")
                .containsEntry("b", "C++ / Java")
                .containsEntry("c", "Q & A: session")
                .containsEntry("d", "Привет мир")
                .containsEntry("e", "Install Run");
    }

    // ---- helpers ----

    private static MarkdownComposer composer() {
        return MarkdownComposer.create(DefaultMarkdownTheme.light());
    }

    /** Where a destination puts the reader: page index and top. */
    private record Landing(int page, float top) {
    }

    private static void walk(PDDocument pdf, PDOutlineNode node, int depth, List<String> titles,
                             List<Integer> depths, List<String> landing) throws IOException {
        for (PDOutlineItem item : node.children()) {
            titles.add(item.getTitle());
            depths.add(depth);
            landing.add(textUnder(pdf, landing(pdf, item)));
            walk(pdf, item, depth + 1, titles, depths, landing);
        }
    }

    private static void collect(PDDocument pdf, PDOutlineNode node, List<String> titles, List<Landing> landings)
            throws IOException {
        for (PDOutlineItem item : node.children()) {
            titles.add(item.getTitle());
            landings.add(landing(pdf, item));
            collect(pdf, item, titles, landings);
        }
    }

    private static Landing landing(PDDocument pdf, PDOutlineItem item) throws IOException {
        PDDestination destination = item.getDestination();
        if (destination == null && item.getAction() instanceof PDActionGoTo goTo) {
            destination = goTo.getDestination();
        }
        return resolve(pdf, destination);
    }

    private static Landing goToTarget(PDDocument pdf, PDAnnotationLink link) throws IOException {
        PDAction action = link.getAction();
        if (action instanceof PDActionGoTo goTo) {
            return resolve(pdf, goTo.getDestination());
        }
        return link.getDestination() == null ? null : resolve(pdf, link.getDestination());
    }

    private static Landing resolve(PDDocument pdf, PDDestination destination) throws IOException {
        PDPageDestination page = destination instanceof PDNamedDestination named
                ? pdf.getDocumentCatalog().findNamedDestinationPage(named)
                : (PDPageDestination) destination;
        assertThat(page).as("a destination that resolves to a page").isNotNull();
        float top = page instanceof PDPageXYZDestination xyz ? xyz.getTop() : Float.NaN;
        return new Landing(page.retrievePageNumber(), top);
    }

    private static String textUnder(PDDocument pdf, Landing landing) throws IOException {
        PDPage page = pdf.getPage(landing.page());
        float height = page.getMediaBox().getHeight();
        PDFTextStripperByArea area = new PDFTextStripperByArea();
        area.addRegion("r", new Rectangle2D.Float(0, height - landing.top(), page.getMediaBox().getWidth(), 30));
        area.extractRegions(page);
        return area.getTextForRegion("r").strip().replaceAll("\\s+", " ");
    }

    private static List<PDAnnotationLink> links(PDDocument pdf) throws IOException {
        List<PDAnnotationLink> out = new ArrayList<>();
        for (PDPage page : pdf.getPages()) {
            for (PDAnnotation annotation : page.getAnnotations()) {
                if (annotation instanceof PDAnnotationLink link) {
                    out.add(link);
                }
            }
        }
        return out;
    }

    /** The parts of a DOCX this test reads: the body, the styles and the relationships. */
    private static final class Docx {
        private final Document body;
        private final Document styles;
        private final Map<String, String> relationships = new HashMap<>();

        private Docx(Document body, Document styles, Document rels) {
            this.body = body;
            this.styles = styles;
            NodeList list = rels.getElementsByTagName("Relationship");
            for (int i = 0; i < list.getLength(); i++) {
                Element r = (Element) list.item(i);
                if ("External".equals(r.getAttribute("TargetMode"))) {
                    relationships.put(r.getAttribute("Id"), r.getAttribute("Target"));
                }
            }
        }

        static Docx read(byte[] bytes) throws Exception {
            Map<String, byte[]> parts = new HashMap<>();
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(bytes))) {
                for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                    parts.put(e.getName(), zip.readAllBytes());
                }
            }
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            return new Docx(
                    factory.newDocumentBuilder().parse(new ByteArrayInputStream(parts.get("word/document.xml"))),
                    factory.newDocumentBuilder().parse(new ByteArrayInputStream(parts.get("word/styles.xml"))),
                    factory.newDocumentBuilder().parse(
                            new ByteArrayInputStream(parts.get("word/_rels/document.xml.rels"))));
        }

        /** Paragraphs whose style is one of Word's headings, in order. */
        List<Element> headings() {
            List<Element> out = new ArrayList<>();
            NodeList ps = body.getElementsByTagNameNS(W, "p");
            for (int i = 0; i < ps.getLength(); i++) {
                Element p = (Element) ps.item(i);
                String style = styleOf(p);
                if (style != null && styleName(style).startsWith("heading ")) {
                    out.add(p);
                }
            }
            return out;
        }

        List<String> headingStyleIds() {
            List<String> out = new ArrayList<>();
            NodeList list = styles.getElementsByTagNameNS(W, "style");
            for (int i = 0; i < list.getLength(); i++) {
                Element style = (Element) list.item(i);
                if (value(style, "name").startsWith("heading ")) {
                    out.add(style.getAttributeNS(W, "styleId"));
                }
            }
            return out;
        }

        String styleOf(Element paragraph) {
            NodeList pStyle = paragraph.getElementsByTagNameNS(W, "pStyle");
            return pStyle.getLength() == 0 ? null : ((Element) pStyle.item(0)).getAttributeNS(W, "val");
        }

        String styleName(String id) {
            Element style = style(id);
            return style == null ? "" : value(style, "name");
        }

        int outlineLevel(String id) {
            String level = value(style(id), "outlineLvl");
            return level.isEmpty() ? -1 : Integer.parseInt(level);
        }

        private Element style(String id) {
            NodeList list = styles.getElementsByTagNameNS(W, "style");
            for (int i = 0; i < list.getLength(); i++) {
                Element style = (Element) list.item(i);
                if (style.getAttributeNS(W, "styleId").equals(id)) {
                    return style;
                }
            }
            return null;
        }

        /** The bookmark each heading paragraph declares, in order. */
        List<String> headingBookmarks() {
            return headings().stream().map(Docx::bookmarkIn).toList();
        }

        Map<String, String> headingByBookmark() {
            Map<String, String> out = new HashMap<>();
            for (Element p : headings()) {
                out.put(bookmarkIn(p), text(p));
            }
            return out;
        }

        /** Internal hyperlinks: link text to the text of the heading whose bookmark it names. */
        Map<String, String> internalLinks() {
            Map<String, String> headingOf = headingByBookmark();
            Map<String, String> out = new LinkedHashMap<>();
            for (Element h : hyperlinks()) {
                String anchor = h.getAttributeNS(W, "anchor");
                if (!anchor.isEmpty()) {
                    out.put(text(h), headingOf.getOrDefault(anchor, "<no heading: " + anchor + ">"));
                }
            }
            return out;
        }

        String anchorOf(String linkText) {
            for (Element h : hyperlinks()) {
                if (text(h).equals(linkText)) {
                    return h.getAttributeNS(W, "anchor");
                }
            }
            return null;
        }

        /** The heading each internal link that is a table-of-contents entry (it precedes the headings) leads to. */
        List<String> tocTargets() {
            Map<String, String> headingOf = headingByBookmark();
            List<String> out = new ArrayList<>();
            Element firstHeading = headings().get(0);
            for (Element h : hyperlinks()) {
                if ((h.compareDocumentPosition(firstHeading) & org.w3c.dom.Node.DOCUMENT_POSITION_FOLLOWING) == 0) {
                    break;
                }
                String anchor = h.getAttributeNS(W, "anchor");
                if (!anchor.isEmpty()) {
                    out.add(headingOf.get(anchor));
                }
            }
            return out;
        }

        Map<String, String> externalLinks() {
            Map<String, String> out = new LinkedHashMap<>();
            for (Element h : hyperlinks()) {
                String id = h.getAttributeNS(R, "id");
                if (!id.isEmpty()) {
                    out.put(text(h), relationships.get(id));
                }
            }
            return out;
        }

        /** The bookmark named by every PAGEREF field. */
        List<String> pageRefs() {
            List<String> out = new ArrayList<>();
            NodeList list = body.getElementsByTagNameNS(W, "instrText");
            for (int i = 0; i < list.getLength(); i++) {
                String[] words = list.item(i).getTextContent().strip().split("\\s+");
                if (words.length > 1 && words[0].equals("PAGEREF")) {
                    out.add(words[1]);
                }
            }
            return out;
        }

        private List<Element> hyperlinks() {
            List<Element> out = new ArrayList<>();
            NodeList list = body.getElementsByTagNameNS(W, "hyperlink");
            for (int i = 0; i < list.getLength(); i++) {
                out.add((Element) list.item(i));
            }
            return out;
        }

        private static String bookmarkIn(Element paragraph) {
            NodeList list = paragraph.getElementsByTagNameNS(W, "bookmarkStart");
            return list.getLength() == 0 ? null : ((Element) list.item(0)).getAttributeNS(W, "name");
        }

        static String text(Element element) {
            NodeList list = element.getElementsByTagNameNS(W, "t");
            StringBuilder out = new StringBuilder();
            for (int i = 0; i < list.getLength(); i++) {
                out.append(list.item(i).getTextContent());
            }
            return out.toString();
        }

        private static String value(Element parent, String child) {
            if (parent == null) {
                return "";
            }
            NodeList list = parent.getElementsByTagNameNS(W, child);
            return list.getLength() == 0 ? "" : ((Element) list.item(0)).getAttributeNS(W, "val");
        }
    }
}
