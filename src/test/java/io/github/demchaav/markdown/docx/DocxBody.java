package io.github.demchaav.markdown.docx;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads the body of a DOCX the way Word paginates it: the top-level blocks in order, and the
 * keep properties on paragraphs ({@code w:keepNext}) and table rows ({@code w:cantSplit}).
 *
 * <p>Other test packages have their own small DOCX readers for what they check; this one
 * serves only the pagination properties of the tests in this package.</p>
 */
final class DocxBody {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    /** The values with which an OOXML on/off property is switched off. */
    private static final Set<String> OFF = Set.of("0", "false", "off");

    private final Element body;

    private DocxBody(Element body) {
        this.body = body;
    }

    static DocxBody read(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(true);
                    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
                    Document document = factory.newDocumentBuilder()
                            .parse(new ByteArrayInputStream(zip.readAllBytes()));
                    return new DocxBody(child(document.getDocumentElement(), "body"));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException("not a readable DOCX", e);
        }
        throw new IllegalStateException("no word/document.xml");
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

    /**
     * The last table row, in document order, whose text holds {@code text}: for a text that
     * appears once, the innermost row around it.
     */
    Element row(String text) {
        NodeList rows = body.getElementsByTagNameNS(W, "tr");
        Element found = null;
        for (int i = 0; i < rows.getLength(); i++) {
            Element row = (Element) rows.item(i);
            if (text(row).contains(text)) {
                found = row;
            }
        }
        if (found == null) {
            throw new AssertionError("no DOCX table row holds: " + text);
        }
        return found;
    }

    /** The rows of {@code table} itself, not of the tables nested in its cells. */
    static List<Element> rows(Element table) {
        List<Element> out = new ArrayList<>();
        for (Node at = table.getFirstChild(); at != null; at = at.getNextSibling()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI()) && e.getLocalName().equals("tr")) {
                out.add(e);
            }
        }
        return out;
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

    private static boolean on(Element properties, String name) {
        Element property = child(properties, name);
        return property != null && !OFF.contains(property.getAttributeNS(W, "val"));
    }

    private static Element child(Element parent, String name) {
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
}
