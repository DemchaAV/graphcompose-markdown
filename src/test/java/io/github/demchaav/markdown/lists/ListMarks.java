package io.github.demchaav.markdown.lists;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Where a rendered PDF puts its text and its filled areas, in page coordinates, and the
 * paragraphs of a DOCX: enough to say where a list item's lines, panels and tables start.
 */
final class ListMarks {

    /** A drawn glyph: its advance {@code width}, and the width of a blank in its font and size. */
    record Glyph(int page, String text, double x, double baseline, double width, double blank) {
        double right() {
            return x + width;
        }
    }

    record Fill(int page, Rectangle2D bounds) {
    }

    /** One line of text: the glyphs on one baseline of one page. */
    record Line(int page, double baseline, double minX) {
    }

    final List<Glyph> glyphs = new ArrayList<>();
    final List<Fill> fills = new ArrayList<>();
    int pages;

    private ListMarks() {
    }

    static ListMarks read(byte[] pdf) {
        ListMarks marks = new ListMarks();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (PDPage page : document.getPages()) {
                marks.new Reader(page, marks.pages++).processPage(page);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return marks;
    }

    /** The first glyph of the first drawing of {@code word}. */
    Glyph find(String word) {
        return find(word, 0);
    }

    /** The glyph {@code index} of the first drawing of {@code word} (blanks are not counted). */
    Glyph find(String word, int index) {
        List<Glyph> visible = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (Glyph glyph : glyphs) {
            if (!glyph.text().isBlank()) {
                visible.add(glyph);
                text.append(glyph.text());
            }
        }
        int at = text.indexOf(word);
        if (at < 0) {
            throw new AssertionError("not drawn: " + word);
        }
        return visible.get(at + index);
    }

    /** The lines of text, page by page, top to bottom. */
    List<Line> lines() {
        List<Glyph> visible = new ArrayList<>(glyphs.stream().filter(g -> !g.text().isBlank()).toList());
        visible.sort(Comparator.comparingInt(Glyph::page).thenComparingDouble(g -> -g.baseline()));
        List<Line> out = new ArrayList<>();
        Glyph first = null;
        double minX = 0;
        for (Glyph g : visible) {
            if (first == null || first.page() != g.page() || Math.abs(first.baseline() - g.baseline()) > 1.0) {
                if (first != null) {
                    out.add(new Line(first.page(), first.baseline(), minX));
                }
                first = g;
                minX = g.x();
            } else {
                minX = Math.min(minX, g.x());
            }
        }
        if (first != null) {
            out.add(new Line(first.page(), first.baseline(), minX));
        }
        return out;
    }

    /** Where the line below the one holding {@code word} starts, on its page or the next. */
    double nextLineX(String word) {
        Glyph g = find(word);
        List<Line> lines = lines();
        for (int i = 0; i < lines.size() - 1; i++) {
            Line line = lines.get(i);
            if (line.page() == g.page() && Math.abs(line.baseline() - g.baseline()) <= 1.0) {
                return lines.get(i + 1).minX();
            }
        }
        throw new AssertionError("no line after " + word);
    }

    /** The largest fill that holds the start of {@code word}: the panel or the table around it. */
    Rectangle2D largestFillAround(String word) {
        Glyph g = find(word);
        Rectangle2D best = null;
        for (Fill fill : fills) {
            Rectangle2D b = fill.bounds();
            if (fill.page() == g.page() && b.contains(g.x() + 0.1, g.baseline() + 0.5)
                    && (best == null || b.getWidth() * b.getHeight() > best.getWidth() * best.getHeight())) {
                best = b;
            }
        }
        if (best == null) {
            throw new AssertionError("no fill around " + word);
        }
        return best;
    }

    /** The {@code word/document.xml} of a DOCX, without namespaces. */
    static org.w3c.dom.Document docxXml(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry e = zip.getNextEntry(); e != null; e = zip.getNextEntry()) {
                if (e.getName().equals("word/document.xml")) {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(false);
                    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(zip.readAllBytes()));
                }
            }
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("no word/document.xml");
    }

    /** The first DOCX paragraph, in document order, whose text holds {@code word}. */
    static Element docxParagraph(org.w3c.dom.Document document, String word) {
        NodeList paragraphs = document.getElementsByTagName("w:p");
        for (int i = 0; i < paragraphs.getLength(); i++) {
            Element p = (Element) paragraphs.item(i);
            if (p.getTextContent().contains(word)) {
                return p;
            }
        }
        throw new AssertionError("no DOCX paragraph " + word);
    }

    /** An attribute of the paragraph's own {@code w:ind}, in twips; 0 when it is not set. */
    static int indent(Element paragraph, String attribute) {
        Element ind = child(child(paragraph, "w:pPr"), "w:ind");
        String value = ind == null ? "" : ind.getAttribute("w:" + attribute);
        return value.isEmpty() ? 0 : Integer.parseInt(value);
    }

    /** The first tab stop set on the paragraph, in twips; 0 when there is none. */
    static int tabStop(Element paragraph) {
        Element tab = child(child(child(paragraph, "w:pPr"), "w:tabs"), "w:tab");
        return tab == null ? 0 : Integer.parseInt(tab.getAttribute("w:pos"));
    }

    /** The number of tab characters in the paragraph's runs. */
    static int tabCharacters(Element paragraph) {
        int count = 0;
        NodeList runs = paragraph.getElementsByTagName("w:r");
        for (int i = 0; i < runs.getLength(); i++) {
            count += ((Element) runs.item(i)).getElementsByTagName("w:tab").getLength();
        }
        return count;
    }

    private static Element child(Element parent, String name) {
        if (parent == null) {
            return null;
        }
        for (Node c = parent.getFirstChild(); c != null; c = c.getNextSibling()) {
            if (name.equals(c.getNodeName())) {
                return (Element) c;
            }
        }
        return null;
    }

    private final class Reader extends PDFGraphicsStreamEngine {
        private final int page;
        private final GeneralPath path = new GeneralPath();

        Reader(PDPage pdfPage, int page) {
            super(pdfPage);
            this.page = page;
        }

        @Override
        protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement) throws IOException {
            String text = font.toUnicode(code);
            double scale = matrix.getScalingFactorX();
            double blank;
            try {
                blank = font.getStringWidth(" ") / 1000.0 * scale;
            } catch (IllegalArgumentException | IOException e) {
                blank = Double.NaN; // a subset font without a blank
            }
            glyphs.add(new Glyph(page, text == null ? "?" : text, matrix.getTranslateX(), matrix.getTranslateY(),
                    displacement.getX() * scale, blank));
        }

        @Override
        public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) {
            path.moveTo(p0.getX(), p0.getY());
            path.lineTo(p1.getX(), p1.getY());
            path.lineTo(p2.getX(), p2.getY());
            path.lineTo(p3.getX(), p3.getY());
            path.closePath();
        }

        @Override
        public void drawImage(PDImage image) {
        }

        @Override
        public void clip(int windingRule) {
        }

        @Override
        public void moveTo(float x, float y) {
            path.moveTo(x, y);
        }

        @Override
        public void lineTo(float x, float y) {
            path.lineTo(x, y);
        }

        @Override
        public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) {
            path.curveTo(x1, y1, x2, y2, x3, y3);
        }

        @Override
        public Point2D getCurrentPoint() {
            return path.getCurrentPoint();
        }

        @Override
        public void closePath() {
            path.closePath();
        }

        @Override
        public void endPath() {
            path.reset();
        }

        @Override
        public void strokePath() {
            path.reset();
        }

        @Override
        public void fillPath(int windingRule) {
            if (path.getCurrentPoint() != null) {
                fills.add(new Fill(page, path.getBounds2D()));
            }
            path.reset();
        }

        @Override
        public void fillAndStrokePath(int windingRule) {
            fillPath(windingRule);
        }

        @Override
        public void shadingFill(COSName shadingName) {
        }
    }
}
