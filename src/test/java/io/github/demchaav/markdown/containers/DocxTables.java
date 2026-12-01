package io.github.demchaav.markdown.containers;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads where a DOCX table sits, in twentieths of a point (twips), the unit Word stores.
 * A table directly in the body is measured against the page's text area; a table inside a
 * one-cell panel table (how quotes and callouts are written) against that cell's content area.
 */
final class DocxTables {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    /**
     * Where a table's cells start and end, and the area it must stay in, all from the same origin.
     *
     * @param start     the left edge of the cells
     * @param end       the right edge of the cells
     * @param areaStart the left edge of the area the table sits in (for a nested table, the
     *                  panel cell's own edge)
     * @param areaEnd   the right edge of that area
     * @param nested    whether the table sits inside another table's cell
     */
    record Placement(int start, int end, int areaStart, int areaEnd, boolean nested) {
        int width() {
            return end - start;
        }
    }

    private final Document document;

    private DocxTables(Document document) {
        this.document = document;
    }

    static DocxTables read(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(true);
                    return new DocxTables(factory.newDocumentBuilder()
                            .parse(new ByteArrayInputStream(zip.readAllBytes())));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("not a readable DOCX", e);
        }
        throw new IllegalStateException("no word/document.xml");
    }

    /** The innermost table whose text contains {@code text}, or {@code null}. */
    Placement tableWith(String text) {
        NodeList runs = document.getElementsByTagNameNS(W, "t");
        for (int i = 0; i < runs.getLength(); i++) {
            if (runs.item(i).getTextContent().contains(text)) {
                Element table = ancestor(runs.item(i), "tbl");
                return table == null ? null : placement(table);
            }
        }
        return null;
    }

    /** The body-level table that holds {@code text} (a panel, or the table itself), or {@code null}. */
    Placement outermostTableWith(String text) {
        NodeList runs = document.getElementsByTagNameNS(W, "t");
        for (int i = 0; i < runs.getLength(); i++) {
            if (runs.item(i).getTextContent().contains(text)) {
                Element outermost = null;
                for (Element at = ancestor(runs.item(i), "tbl"); at != null; at = ancestor(at, "tbl")) {
                    outermost = at;
                }
                return outermost == null ? null : placement(outermost);
            }
        }
        return null;
    }

    /** All the text in the document body, run after run. */
    String allText() {
        return document.getDocumentElement().getTextContent();
    }

    /** How many elements of this name the document has, e.g. {@code keepNext} or {@code cantSplit}. */
    int count(String name) {
        return document.getElementsByTagNameNS(W, name).getLength();
    }

    private Placement placement(Element table) {
        Element properties = child(table, "tblPr");
        int indent = number(child(properties, "tblInd"), "w");
        int cellMargin = number(child(first(table, "tcMar"), "left"), "w");
        // No compatibility mode is set, so Word measures tblInd to the first cell's text.
        int start = indent - cellMargin;
        int end = start + number(child(properties, "tblW"), "w");
        Element cell = ancestor(table, "tc");
        if (cell == null) {
            Element section = first(document.getDocumentElement(), "sectPr");
            int text = number(child(section, "pgSz"), "w") - number(child(section, "pgMar"), "left")
                    - number(child(section, "pgMar"), "right");
            return new Placement(start, end, 0, text, false);
        }
        // Inside a panel cell the origin is where the cell's text starts. The table's own borders
        // may reach into the cell's left padding (its text lines up with the panel's text), but its
        // right edge must stay before the right padding.
        Element cellProperties = child(cell, "tcPr");
        Element margins = child(cellProperties, "tcMar");
        int width = number(child(cellProperties, "tcW"), "w");
        int left = number(child(margins, "left"), "w");
        return new Placement(start, end, -left, width - left - number(child(margins, "right"), "w"), true);
    }

    private static Element ancestor(Node node, String name) {
        for (Node at = node.getParentNode(); at != null; at = at.getParentNode()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) {
                return e;
            }
        }
        return null;
    }

    private static Element child(Element parent, String name) {
        if (parent == null) {
            return null;
        }
        for (Node at = parent.getFirstChild(); at != null; at = at.getNextSibling()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI()) && name.equals(e.getLocalName())) {
                return e;
            }
        }
        return null;
    }

    private static Element first(Element parent, String name) {
        NodeList found = parent.getElementsByTagNameNS(W, name);
        return found.getLength() == 0 ? null : (Element) found.item(0);
    }

    private static int number(Element element, String attribute) {
        if (element == null) {
            return 0;
        }
        String value = element.getAttributeNS(W, attribute);
        return value.isEmpty() ? 0 : Integer.parseInt(value);
    }
}
