package io.github.demchaav.markdown.docx;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads the parts of a DOCX body that the tests here check: the top-level blocks in order, the keep properties
 * on paragraphs ({@code w:keepNext}) and table rows ({@code w:cantSplit}), the tables at any depth
 * with their grid, rows and cells, the targets of hyperlinks and the page's text width.
 *
 * <p>Other test packages have their own small DOCX readers for what they check; this one
 * serves the tests in this package.</p>
 */
final class DocxBody {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    /** The values with which an OOXML on/off property is switched off. */
    private static final Set<String> OFF = Set.of("0", "false", "off");

    private static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    private static final String PACKAGE_RELATIONSHIPS =
            "http://schemas.openxmlformats.org/package/2006/relationships";

    private final Element body;

    /** The targets of the main document's relationships, by id. */
    private final Map<String, String> relationships;

    private DocxBody(Element body, Map<String, String> relationships) {
        this.body = body;
        this.relationships = relationships;
    }

    static DocxBody read(byte[] docx) {
        Element body = null;
        Map<String, String> relationships = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    body = child(parse(zip.readAllBytes()).getDocumentElement(), "body");
                } else if (entry.getName().equals("word/_rels/document.xml.rels")) {
                    NodeList all = parse(zip.readAllBytes())
                            .getElementsByTagNameNS(PACKAGE_RELATIONSHIPS, "Relationship");
                    for (int i = 0; i < all.getLength(); i++) {
                        Element relationship = (Element) all.item(i);
                        relationships.put(relationship.getAttribute("Id"), relationship.getAttribute("Target"));
                    }
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("not a readable DOCX", e);
        }
        if (body == null) {
            throw new IllegalStateException("no word/document.xml");
        }
        return new DocxBody(body, relationships);
    }

    private static Document parse(byte[] xml) throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
    }

    /** The top-level blocks of the body ({@code w:p}, {@code w:tbl}), in document order. */
    List<Element> blocks() {
        List<Element> out = new ArrayList<>();
        for (Node at = body.getFirstChild(); at != null; at = at.getNextSibling()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI())
                    && (e.getLocalName().equals("p") || e.getLocalName().equals("tbl"))) {
                out.add(e);
            }
        }
        return out;
    }

    /** The top-level paragraph whose whole text is {@code text}. */
    Element paragraph(String text) {
        return blocks().stream()
                .filter(b -> isParagraph(b) && text(b).equals(text))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no top-level DOCX paragraph reads: " + text));
    }

    /** The top-level paragraph whose text starts with {@code prefix}. */
    Element paragraphStarting(String prefix) {
        return blocks().stream()
                .filter(b -> isParagraph(b) && text(b).startsWith(prefix))
                .findFirst()
                .orElseThrow(() -> new AssertionError("no top-level DOCX paragraph starts with: " + prefix));
    }

    /** The top-level blocks after {@code block}, in order. */
    List<Element> after(Element block) {
        List<Element> all = blocks();
        int at = all.indexOf(block);
        if (at < 0) {
            throw new AssertionError("not a top-level block");
        }
        return all.subList(at + 1, all.size());
    }

    /** The rows of {@code table} itself, not of the tables nested in its cells. */
    static List<Element> rows(Element table) {
        return children(table, "tr");
    }

    /** Every table of the body, at any depth, in document order. */
    List<Element> tables() {
        return all(body, "tbl");
    }

    /** The target of a {@code w:hyperlink} with a relationship, or {@code null}. */
    String target(Element hyperlink) {
        return relationships.get(hyperlink.getAttributeNS(R, "id"));
    }

    /**
     * The width the page leaves for text, in twentieths of a point: the page width less the
     * left and right margins of the body's section.
     */
    int textWidth() {
        Element section = child(body, "sectPr");
        return twips(child(section, "pgSz"), "w") - twips(child(section, "pgMar"), "left")
                - twips(child(section, "pgMar"), "right");
    }

    /** The cells of {@code row}. */
    static List<Element> cells(Element row) {
        return children(row, "tc");
    }

    /** The widths of the grid columns of {@code table}, in twentieths of a point. */
    static int[] grid(Element table) {
        return children(child(table, "tblGrid"), "gridCol").stream().mapToInt(c -> twips(c, "w")).toArray();
    }

    /** The {@code w:w} of a property of {@code table}'s {@code w:tblPr}, or 0 when it is not there. */
    static int tableProperty(Element table, String name) {
        Element property = child(child(table, "tblPr"), name);
        return property == null ? 0 : twips(property, "w");
    }

    /** The {@code w:w} of a margin of {@code cell} ({@code w:tcPr/w:tcMar}), or 0. */
    static int cellMargin(Element cell, String side) {
        Element margin = child(child(child(cell, "tcPr"), "tcMar"), side);
        return margin == null ? 0 : twips(margin, "w");
    }

    /** The {@code w:w} of {@code cell}'s own width ({@code w:tcPr/w:tcW}), or 0. */
    static int cellWidth(Element cell) {
        Element width = child(child(cell, "tcPr"), "tcW");
        return width == null ? 0 : twips(width, "w");
    }

    /** Whether the table row is marked as a header row ({@code w:trPr/w:tblHeader}). */
    static boolean header(Element row) {
        return on(child(row, "trPr"), "tblHeader");
    }

    /** The {@code w:val} of a paragraph's {@code w:pPr/w:jc}, or {@code null}. */
    static String alignment(Element paragraph) {
        Element jc = child(child(paragraph, "pPr"), "jc");
        return jc == null ? null : jc.getAttributeNS(W, "val");
    }

    /** The paragraphs that are direct children of {@code cell}. */
    static List<Element> paragraphs(Element cell) {
        return children(cell, "p");
    }

    /**
     * The run properties ({@code w:rPr}) of the first run whose whole text is {@code text}. A text
     * split over several runs, as wrapped inline code is, is not found and fails the test.
     */
    static Element runProperties(Element element, String text) {
        for (Element run : all(element, "r")) {
            if (text(run).equals(text)) {
                return child(run, "rPr");
            }
        }
        throw new AssertionError("no run reads: " + text);
    }

    /** The {@code w:name} elements inside {@code element}, at any depth, in document order. */
    static List<Element> all(Element element, String name) {
        List<Element> out = new ArrayList<>();
        NodeList found = element.getElementsByTagNameNS(W, name);
        for (int i = 0; i < found.getLength(); i++) {
            out.add((Element) found.item(i));
        }
        return out;
    }

    /** The child {@code w:name} of {@code parent}, or {@code null}. */
    static Element child(Element parent, String name) {
        if (parent == null) {
            return null;
        }
        for (Node at = parent.getFirstChild(); at != null; at = at.getNextSibling()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI()) && e.getLocalName().equals(name)) {
                return e;
            }
        }
        return null;
    }

    /** The children {@code w:name} of {@code parent}, in order; none when it is {@code null}. */
    static List<Element> children(Element parent, String name) {
        List<Element> out = new ArrayList<>();
        if (parent == null) {
            return out;
        }
        for (Node at = parent.getFirstChild(); at != null; at = at.getNextSibling()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI()) && e.getLocalName().equals(name)) {
                out.add(e);
            }
        }
        return out;
    }

    /** Whether the on/off property {@code w:name} of {@code properties} is on. */
    static boolean on(Element properties, String name) {
        Element property = child(properties, name);
        return property != null && !OFF.contains(property.getAttributeNS(W, "val"));
    }

    private static int twips(Element element, String attribute) {
        if (element == null) {
            throw new AssertionError("missing element for w:" + attribute);
        }
        return Integer.parseInt(element.getAttributeNS(W, attribute));
    }

    /** The paragraphs inside {@code element}, at any depth. */
    static int paragraphCount(Element element) {
        return element.getElementsByTagNameNS(W, "p").getLength();
    }

    /** Whether the paragraph is marked keep-with-next ({@code w:pPr/w:keepNext}). */
    static boolean keepNext(Element paragraph) {
        return on(child(paragraph, "pPr"), "keepNext");
    }

    /** Whether the table row is marked keep-together ({@code w:trPr/w:cantSplit}). */
    static boolean cantSplit(Element row) {
        return on(child(row, "trPr"), "cantSplit");
    }

    static boolean isParagraph(Element block) {
        return block.getLocalName().equals("p");
    }

    static boolean isTable(Element block) {
        return block.getLocalName().equals("tbl");
    }

    /** The text of {@code element}: its {@code w:t} runs joined. */
    static String text(Element element) {
        StringBuilder out = new StringBuilder();
        NodeList runs = element.getElementsByTagNameNS(W, "t");
        for (int i = 0; i < runs.getLength(); i++) {
            out.append(runs.item(i).getTextContent());
        }
        return out.toString();
    }

}
