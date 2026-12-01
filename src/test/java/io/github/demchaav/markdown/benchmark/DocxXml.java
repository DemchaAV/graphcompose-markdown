package io.github.demchaav.markdown.benchmark;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The OOXML of a DOCX file. It shows content, structure and properties, not how Word lays the
 * document out. Elements are matched by local name, for example {@code tblGrid}.
 */
final class DocxXml {

    private final Map<String, byte[]> entries = new HashMap<>();
    private final Element body;
    private final Map<String, Element> styles = new HashMap<>();
    private final Map<String, String> linkTargets = new HashMap<>();

    DocxXml(byte[] docx) throws Exception {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                entries.put(entry.getName(), zip.readAllBytes());
            }
        }
        body = first(root("word/document.xml"), "body");
        for (Element style : all(root("word/styles.xml"), "style")) {
            styles.put(attribute(style, "styleId"), style);
        }
        for (Element relationship : all(root("word/_rels/document.xml.rels"), "Relationship")) {
            linkTargets.put(attribute(relationship, "Id"), attribute(relationship, "Target"));
        }
    }

    Element body() {
        return body;
    }

    /** Every paragraph of the body in document order, including those inside tables. */
    List<Element> paragraphs() {
        return all(body, "p");
    }

    List<Element> tables() {
        return all(body, "tbl");
    }

    /** The text of the body, one line per paragraph. */
    String bodyText() {
        StringBuilder out = new StringBuilder();
        paragraphs().forEach(p -> out.append(text(p)).append('\n'));
        return out.toString();
    }

    /** The first paragraph that contains {@code text}, or {@code null}. */
    Element paragraph(String text) {
        return paragraphs().stream().filter(p -> text(p).contains(text)).findFirst().orElse(null);
    }

    /** The first table whose first row holds exactly these cells, or {@code null}. */
    Element table(List<String> header) {
        for (Element table : tables()) {
            List<Element> rows = children(table, "tr");
            if (!rows.isEmpty() && cells(rows.get(0)).equals(header)) {
                return table;
            }
        }
        return null;
    }

    static List<String> cells(Element row) {
        return children(row, "tc").stream().map(DocxXml::text).toList();
    }

    Element style(Element paragraph) {
        String id = value(first(paragraph, "pPr"), "pStyle");
        return id == null ? null : styles.get(id);
    }

    /** The number in a style named {@code heading 3}, or 0 if the paragraph is not a heading. */
    int headingStyle(Element paragraph) {
        Element style = style(paragraph);
        String name = style == null ? null : value(style, "name");
        return name != null && name.matches("(?i)heading [1-9]") ? name.charAt(name.length() - 1) - '0' : 0;
    }

    /** The level in Word's navigation, where 1 is the top, or 0 if there is none. */
    int outlineLevel(Element paragraph) {
        String level = value(first(paragraph, "pPr"), "outlineLvl");
        if (level == null && style(paragraph) != null) {
            level = value(first(style(paragraph), "pPr"), "outlineLvl");
        }
        return level == null ? 0 : Integer.parseInt(level) + 1;
    }

    String linkTarget(Element hyperlink) {
        return linkTargets.get(attribute(hyperlink, "id"));
    }

    boolean hasEntry(String name) {
        return entries.containsKey(name);
    }

    byte[] media(Element blip) {
        return entries.get("word/" + linkTargets.get(attribute(blip, "embed")));
    }

    Element root(String entry) throws Exception {
        byte[] xml = entries.get(entry);
        if (xml == null) {
            throw new IOException("the DOCX has no " + entry);
        }
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
        return document.getDocumentElement();
    }

    /** Text of an element. A break is a line feed. The paragraphs of a table cell are joined. */
    static String text(Element element) {
        StringBuilder out = new StringBuilder();
        for (Element e : all(element, "*")) {
            switch (e.getLocalName()) {
                case "t" -> out.append(e.getTextContent());
                case "br" -> out.append('\n');
                case "tab" -> out.append(e.getParentNode().getLocalName().equals("r") ? "\t" : "");
                default -> {
                }
            }
        }
        return out.toString();
    }

    /** Every descendant with this local name in document order. */
    static List<Element> all(Element element, String name) {
        List<Element> out = new ArrayList<>();
        if (element != null) {
            NodeList found = element.getElementsByTagNameNS("*", name);
            for (int i = 0; i < found.getLength(); i++) {
                out.add((Element) found.item(i));
            }
        }
        return out;
    }

    static List<Element> children(Element element, String name) {
        List<Element> out = new ArrayList<>();
        for (Node n = element.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child && name.equals(child.getLocalName())) {
                out.add(child);
            }
        }
        return out;
    }

    /** The first descendant with this local name, or {@code null}. */
    static Element first(Element element, String name) {
        List<Element> found = all(element, name);
        return found.isEmpty() ? null : found.get(0);
    }

    /** How many ancestors have this local name. */
    static int depth(Node node, String name) {
        int depth = 0;
        for (Node n = node.getParentNode(); n != null; n = n.getParentNode()) {
            if (name.equals(n.getLocalName())) {
                depth++;
            }
        }
        return depth;
    }

    /** An attribute by its local name, or {@code null}. */
    static String attribute(Element element, String name) {
        for (int i = 0; element != null && i < element.getAttributes().getLength(); i++) {
            Node attribute = element.getAttributes().item(i);
            if (name.equals(attribute.getLocalName())) {
                return attribute.getNodeValue();
            }
        }
        return null;
    }

    /** The {@code val} attribute of the first descendant with this name, or {@code null}. */
    static String value(Element element, String name) {
        return attribute(first(element, name), "val");
    }

    /** A number in an attribute of the first descendant with this name, or 0. */
    static int number(Element element, String name, String attribute) {
        String value = attribute(first(element, name), attribute);
        return value == null ? 0 : Integer.parseInt(value);
    }

    /** Whether an on/off property is present and not switched off. */
    static boolean isOn(Element element, String property) {
        Element found = first(element, property);
        String value = attribute(found, "val");
        return found != null && (value == null || !List.of("0", "false", "off", "none").contains(value));
    }
}
