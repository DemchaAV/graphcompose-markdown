package io.github.demchaav.markdown.linebreaks;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.geom.Point2D;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Supplier;
import java.util.stream.Stream;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A hard line break takes the face and size of the text around it: in the DOCX the run that
 * holds its {@code w:br} has the font, size, bold and italic of the words beside it (never the
 * engine's default Helvetica at 14 pt), and with embedded fonts the document names no font it
 * does not embed. The break draws nothing, so it carries no link underline, strikethrough or
 * inline-code shading in the DOCX, and adds no line, chip or link area to the PDF.
 */
class HardBreakStyleTest {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    enum Theme {
        DEFAULT(DefaultMarkdownTheme::light), EMBEDDED_FONTS(EmbeddedFontsTheme::light);

        final Supplier<MarkdownTheme> theme;

        Theme(Supplier<MarkdownTheme> theme) {
            this.theme = theme;
        }
    }

    /**
     * A block holding one hard break, and the word whose look the break must take: {@code FIRST},
     * or {@code PLAIN} where the words beside the break are inline code (a break is never code).
     */
    record Case(String name, String markdown, String reference) {
        @Override
        public String toString() {
            return name;
        }
    }

    static Stream<Case> cases() {
        return Stream.of(
                new Case("two spaces in a paragraph", "FIRST  \nSECOND\n", "FIRST"),
                new Case("backslash in a paragraph", "FIRST\\\nSECOND\n", "FIRST"),
                new Case("<br> in a paragraph", "FIRST<br>SECOND\n", "FIRST"),
                new Case("<br> in a table cell", "| H | K |\n|---|---|\n| FIRST<br>SECOND | x |\n", "FIRST"),
                new Case("backslash in a list item", "- FIRST\\\n  SECOND\n", "FIRST"),
                new Case("backslash in a bold list item", "- **FIRST\\\n  SECOND**\n", "FIRST"),
                new Case("two spaces in a quote", "> FIRST  \n> SECOND\n", "FIRST"),
                new Case("<br> in a heading", "## FIRST<br>SECOND\n", "FIRST"),
                new Case("backslash in a footnote", "Note[^n].\n\n[^n]: FIRST\\\n    SECOND\n", "FIRST"),
                new Case("two spaces in bold text", "**FIRST  \nSECOND**\n", "FIRST"),
                new Case("backslash in italic text", "*FIRST\\\nSECOND*\n", "FIRST"),
                new Case("<br> in bold italic text", "***FIRST<br>SECOND***\n", "FIRST"),
                new Case("<br> in a bold table cell", "| H | K |\n|---|---|\n| **FIRST<br>SECOND** | x |\n", "FIRST"),
                new Case("backslash in a link", "[FIRST\\\nSECOND](https://example.org)\n", "FIRST"),
                new Case("two spaces in struck text", "~~FIRST  \nSECOND~~\n", "FIRST"),
                new Case("two spaces in bold struck text", "**~~FIRST  \nSECOND~~**\n", "FIRST"),
                new Case("backslash in a bold link", "[**FIRST\\\nSECOND**](https://example.org)\n", "FIRST"),
                new Case("<br> in an italic in-document link", "# Top\n\n[*FIRST<br>SECOND*](#top)\n", "FIRST"),
                new Case("<br> between inline code", "PLAIN `FIRST`<br>`SECOND`\n", "PLAIN"),
                new Case("<br> after inline code", "PLAIN `FIRST`<br>SECOND\n", "PLAIN"));
    }

    static Stream<Object[]> themedCases() {
        List<Object[]> out = new ArrayList<>();
        for (Theme theme : Theme.values()) {
            cases().forEach(c -> out.add(new Object[] {theme, c}));
        }
        return out.stream();
    }

    @ParameterizedTest(name = "{1}, {0} theme")
    @MethodSource("themedCases")
    void theBreakRunHasTheFaceAndSizeOfTheTextAroundItInDocx(Theme theme, Case c) {
        Docx docx = Docx.of(render(theme, "Lead paragraph.\n\n" + c.markdown()).toDocxBytes());
        Element paragraph = docx.paragraphWith("SECOND");
        Element breakRun = docx.onlyBreakRun(paragraph);
        Element reference = docx.runWith(paragraph, c.reference());

        List<String> properties = c.markdown().contains("](")
                ? List.of("font", "size", "bold", "italic")
                : List.of("font", "size", "bold", "italic", "color");
        for (String property : properties) {
            assertThat(docx.effective(breakRun, paragraph, property))
                    .as("%s of the break run %s beside %s", property, Docx.xml(breakRun), Docx.xml(reference))
                    .isEqualTo(docx.effective(reference, paragraph, property));
        }
        assertThat(docx.effective(breakRun, paragraph, "size")).as("size").isNotNull();
        assertThat(docx.effective(breakRun, paragraph, "font")).as("font").isNotNull();
        assertThat(breakRun.getParentNode().getLocalName()).as("the break run is not part of a link")
                .isNotEqualTo("hyperlink");
        for (String drawn : List.of("u", "strike", "dstrike", "shd", "highlight", "bdr")) {
            assertThat(Docx.runProperty(breakRun, drawn)).as("w:%s on the break run %s", drawn, Docx.xml(breakRun))
                    .isNull();
        }
    }

    @ParameterizedTest(name = "{1}")
    @MethodSource("cases")
    void withEmbeddedFontsTheDocxNamesOnlyFontsItEmbeds(Case c) {
        Docx docx = Docx.of(render(Theme.EMBEDDED_FONTS, "Lead paragraph.\n\n" + c.markdown()).toDocxBytes());

        Set<String> named = new TreeSet<>(docx.namedFonts());
        assertThat(named).as("fonts named in %s", Docx.xml(docx.document())).isNotEmpty().doesNotContain("Helvetica");
        assertThat(docx.embeddedFonts()).as("fonts embedded").containsAll(named);
    }

    /**
     * The break draws nothing: a block broken inside struck text, a link or between code spans
     * draws the same lines, chips and link areas as the same words in two blocks.
     */
    @ParameterizedTest(name = "{0}, {1} theme")
    @MethodSource("decoratedBreaks")
    void theBreakAddsNoLineChipOrLinkAreaInPdf(String broken, Theme theme, String apart) {
        Painted withBreak = Painted.of(render(theme, broken).toPdfBytes());
        Painted inTwoBlocks = Painted.of(render(theme, apart).toPdfBytes());

        assertThat(withBreak.fills()).as("filled shapes").isEqualTo(inTwoBlocks.fills());
        assertThat(withBreak.strokes()).as("stroked lines").isEqualTo(inTwoBlocks.strokes());
        assertThat(withBreak.links()).as("link areas").isEqualTo(inTwoBlocks.links());
        assertThat(withBreak.fills() + withBreak.strokes() + withBreak.links()).as("something is drawn").isPositive();
    }

    static Stream<Object[]> decoratedBreaks() {
        List<Object[]> out = new ArrayList<>();
        for (Theme theme : Theme.values()) {
            out.add(new Object[] {"~~FIRST<br>SECOND~~\n", theme, "~~FIRST~~\n\n~~SECOND~~\n"});
            out.add(new Object[] {"[FIRST<br>SECOND](https://example.org)\n", theme,
                    "[FIRST](https://example.org)\n\n[SECOND](https://example.org)\n"});
            out.add(new Object[] {"`FIRST`<br>`SECOND`\n", theme, "`FIRST`\n\n`SECOND`\n"});
            out.add(new Object[] {"| H |\n|---|\n| `FIRST`<br>`SECOND` |\n", theme,
                    "| H |\n|---|\n| `FIRST` `SECOND` |\n"});
        }
        return out.stream();
    }

    private static MarkdownComposer.Rendered render(Theme theme, String markdown) {
        return MarkdownComposer.create(theme.theme.get()).render(markdown);
    }

    // --- PDF ---------------------------------------------------------------------------------

    /** How many filled and stroked paths and link annotations the pages hold. */
    record Painted(int fills, int strokes, int links) {

        static Painted of(byte[] pdf) {
            int[] counts = new int[3];
            try (PDDocument document = Loader.loadPDF(pdf)) {
                for (PDPage page : document.getPages()) {
                    new PDFGraphicsStreamEngine(page) {
                        @Override
                        public void fillPath(int windingRule) {
                            counts[0]++;
                        }

                        @Override
                        public void fillAndStrokePath(int windingRule) {
                            counts[0]++;
                            counts[1]++;
                        }

                        @Override
                        public void strokePath() {
                            counts[1]++;
                        }

                        @Override
                        public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
                        }

                        @Override
                        public void drawImage(PDImage pdImage) {
                        }

                        @Override
                        public void clip(int windingRule) {
                        }

                        @Override
                        public void moveTo(float x, float y) {
                        }

                        @Override
                        public void lineTo(float x, float y) {
                        }

                        @Override
                        public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
                        }

                        @Override
                        public Point2D getCurrentPoint() {
                            return new Point2D.Float();
                        }

                        @Override
                        public void closePath() {
                        }

                        @Override
                        public void endPath() {
                        }

                        @Override
                        public void shadingFill(COSName shadingName) {
                            counts[0]++;
                        }

                        void run() throws IOException {
                            processPage(page);
                        }
                    }.run();
                    counts[2] += (int) page.getAnnotations().stream().filter(a -> a instanceof PDAnnotationLink).count();
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new Painted(counts[0], counts[1], counts[2]);
        }
    }

    // --- DOCX --------------------------------------------------------------------------------

    /** The parts of a DOCX this test reads, parsed. */
    record Docx(Document document, Document styles, Document fontTable) {

        static Docx of(byte[] docx) {
            Map<String, byte[]> parts = new HashMap<>();
            try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
                for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                    parts.put(entry.getName(), zip.readAllBytes());
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return new Docx(parse(parts.get("word/document.xml")), parse(parts.get("word/styles.xml")),
                    parts.containsKey("word/fontTable.xml") ? parse(parts.get("word/fontTable.xml")) : null);
        }

        private static Document parse(byte[] xml) {
            assertThat(xml).as("DOCX part").isNotNull();
            try {
                DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                factory.setNamespaceAware(true);
                return factory.newDocumentBuilder().parse(new ByteArrayInputStream(xml));
            } catch (Exception e) {
                throw new IllegalStateException("not readable", e);
            }
        }

        Element paragraphWith(String text) {
            NodeList paragraphs = document.getElementsByTagNameNS(W, "p");
            Element found = null;
            for (int i = 0; i < paragraphs.getLength(); i++) {
                if (paragraphs.item(i).getTextContent().contains(text)) {
                    assertThat(found).as("one paragraph holds %s", text).isNull();
                    found = (Element) paragraphs.item(i);
                }
            }
            assertThat(found).as("a paragraph holds %s", text).isNotNull();
            return found;
        }

        Element onlyBreakRun(Element paragraph) {
            NodeList breaks = paragraph.getElementsByTagNameNS(W, "br");
            assertThat(breaks.getLength()).as("line breaks in %s", xml(paragraph)).isEqualTo(1);
            Node run = breaks.item(0).getParentNode();
            assertThat(run.getLocalName()).isEqualTo("r");
            assertThat(run.getTextContent()).as("text of the break run").isEmpty();
            return (Element) run;
        }

        /** The run whose text is {@code word}. */
        Element runWith(Element paragraph, String word) {
            NodeList runs = paragraph.getElementsByTagNameNS(W, "r");
            for (int i = 0; i < runs.getLength(); i++) {
                String text = runs.item(i).getTextContent();
                if (text.strip().equals(word)) {
                    return (Element) runs.item(i);
                }
            }
            throw new AssertionError("no run of " + word + " in " + xml(paragraph));
        }

        /**
         * A run property as Word resolves it: the run's own, else the paragraph style's (through
         * its {@code basedOn} chain; the default paragraph style when none is named), else the
         * document defaults'. Fonts are the {@code w:ascii} name, sizes the half-point value,
         * bold and italic {@code "on"} or {@code "off"}.
         */
        String effective(Element run, Element paragraph, String property) {
            String own = property(properties(run), property);
            if (own != null) {
                return own;
            }
            for (Element style = paragraphStyle(paragraph); style != null; style = basedOn(style)) {
                String value = property(child(style, "rPr"), property);
                if (value != null) {
                    return value;
                }
            }
            NodeList defaults = styles.getElementsByTagNameNS(W, "rPrDefault");
            String value = defaults.getLength() == 0 ? null : property(child((Element) defaults.item(0), "rPr"), property);
            if (value == null && (property.equals("bold") || property.equals("italic"))) {
                return "off";
            }
            return value;
        }

        private static String property(Element rPr, String property) {
            if (rPr == null) {
                return null;
            }
            return switch (property) {
                case "font" -> attribute(child(rPr, "rFonts"), "ascii");
                case "size" -> attribute(child(rPr, "sz"), "val");
                case "bold" -> toggle(child(rPr, "b"));
                case "italic" -> toggle(child(rPr, "i"));
                case "color" -> attribute(child(rPr, "color"), "val");
                default -> throw new IllegalArgumentException(property);
            };
        }

        private static String toggle(Element element) {
            if (element == null) {
                return null;
            }
            String value = element.getAttributeNS(W, "val");
            return value.isEmpty() || value.equals("on") || value.equals("true") || value.equals("1") ? "on" : "off";
        }

        private Element paragraphStyle(Element paragraph) {
            String id = attribute(child(child(paragraph, "pPr"), "pStyle"), "val");
            NodeList all = styles.getElementsByTagNameNS(W, "style");
            for (int i = 0; i < all.getLength(); i++) {
                Element style = (Element) all.item(i);
                if (!"paragraph".equals(style.getAttributeNS(W, "type"))) {
                    continue;
                }
                boolean isDefault = Set.of("1", "true", "on").contains(style.getAttributeNS(W, "default"));
                if (id == null ? isDefault : id.equals(style.getAttributeNS(W, "styleId"))) {
                    return style;
                }
            }
            return null;
        }

        private Element basedOn(Element style) {
            String id = attribute(child(style, "basedOn"), "val");
            if (id == null) {
                return null;
            }
            NodeList all = styles.getElementsByTagNameNS(W, "style");
            for (int i = 0; i < all.getLength(); i++) {
                if (id.equals(((Element) all.item(i)).getAttributeNS(W, "styleId"))) {
                    return (Element) all.item(i);
                }
            }
            return null;
        }

        /**
         * Every font name the runs, the styles, the defaults and the paragraph marks of the
         * document name, except the mark of a paragraph that ends in an inline-code chip: that
         * mark is styled from the paragraph's own text style, not from any run, so it is not a
         * break's to fix.
         */
        List<String> namedFonts() {
            List<String> names = new ArrayList<>();
            for (Document part : List.of(document, styles)) {
                NodeList fonts = part.getElementsByTagNameNS(W, "rFonts");
                for (int i = 0; i < fonts.getLength(); i++) {
                    Element font = (Element) fonts.item(i);
                    Node holder = font.getParentNode().getParentNode();
                    if ("pPr".equals(holder.getLocalName()) && endsInChip((Element) holder.getParentNode())) {
                        continue;
                    }
                    for (String slot : List.of("ascii", "hAnsi", "cs", "eastAsia")) {
                        String name = font.getAttributeNS(W, slot);
                        if (!name.isEmpty()) {
                            names.add(name);
                        }
                    }
                }
            }
            return names;
        }

        /** Whether the paragraph's last run is shaded: an inline-code chip. */
        private static boolean endsInChip(Element paragraph) {
            NodeList runs = paragraph.getElementsByTagNameNS(W, "r");
            return runs.getLength() > 0 && runProperty((Element) runs.item(runs.getLength() - 1), "shd") != null;
        }

        /** The fonts the font table lists with an embedded regular face. */
        Set<String> embeddedFonts() {
            Set<String> names = new TreeSet<>();
            if (fontTable == null) {
                return names;
            }
            NodeList fonts = fontTable.getElementsByTagNameNS(W, "font");
            for (int i = 0; i < fonts.getLength(); i++) {
                Element font = (Element) fonts.item(i);
                if (child(font, "embedRegular") != null) {
                    names.add(font.getAttributeNS(W, "name"));
                }
            }
            return names;
        }

        static Element runProperty(Element run, String name) {
            return child(properties(run), name);
        }

        private static Element properties(Element run) {
            return child(run, "rPr");
        }

        private static Element child(Element parent, String name) {
            if (parent == null) {
                return null;
            }
            for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
                if (node instanceof Element element && W.equals(element.getNamespaceURI())
                        && name.equals(element.getLocalName())) {
                    return element;
                }
            }
            return null;
        }

        private static String attribute(Element element, String name) {
            if (element == null) {
                return null;
            }
            String value = element.getAttributeNS(W, name);
            return value.isEmpty() ? null : value;
        }

        static String xml(Node node) {
            try {
                var transformer = javax.xml.transform.TransformerFactory.newInstance().newTransformer();
                transformer.setOutputProperty(javax.xml.transform.OutputKeys.OMIT_XML_DECLARATION, "yes");
                var writer = new java.io.StringWriter();
                transformer.transform(new javax.xml.transform.dom.DOMSource(node),
                        new javax.xml.transform.stream.StreamResult(writer));
                return writer.toString();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        }
    }
}
