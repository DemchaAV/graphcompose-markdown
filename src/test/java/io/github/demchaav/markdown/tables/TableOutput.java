package io.github.demchaav.markdown.tables;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.rendering.PDFRenderer;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads back where a rendered table puts its text and its backgrounds (PDF), and its column grid
 * and paragraph spacing (DOCX), in points.
 *
 * <p>The benchmark harness reads PDFs the same way, but its readers are private to the
 * benchmark package and serve the unchanged benchmark only; these tests build their own inputs,
 * so they keep this small reader rather than widen the harness.</p>
 */
final class TableOutput {

    private static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";

    /** One drawn glyph: its page, text, left edge, baseline and width. */
    record Glyph(int page, String text, double x, double baseline, double width) {
        double right() {
            return x + width;
        }
    }

    private static final Pattern GRID = Pattern.compile("<w:tblGrid>(.*?)</w:tblGrid>");
    private static final Pattern GRID_COLUMN = Pattern.compile("<w:gridCol w:w=\"(\\d+)\"");

    private TableOutput() {
    }

    /** Every visible glyph of the PDF, in drawing order. */
    static List<Glyph> glyphs(byte[] pdf) {
        List<Glyph> out = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void processTextPosition(TextPosition p) {
                    if (!p.getUnicode().isBlank()) {
                        out.add(new Glyph(getCurrentPageNo(), p.getUnicode(), p.getXDirAdj(), p.getYDirAdj(),
                                p.getWidthDirAdj()));
                    }
                }
            };
            stripper.getText(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    /** The glyphs of the first drawing of {@code word} (spaces ignored), or {@code null}. */
    static List<Glyph> find(List<Glyph> glyphs, String word) {
        String needle = word.replace(" ", "");
        StringBuilder text = new StringBuilder();
        glyphs.forEach(g -> text.append(g.text()));
        int at = text.indexOf(needle);
        return at < 0 ? null : glyphs.subList(at, at + needle.length());
    }

    /** Whether all of {@code word}'s glyphs sit on one line. */
    static boolean oneLine(List<Glyph> glyphs, String word) {
        List<Glyph> found = find(glyphs, word);
        if (found == null) {
            throw new AssertionError("not drawn: " + word);
        }
        return found.stream().allMatch(g -> g.page() == found.get(0).page()
                && Math.abs(g.baseline() - found.get(0).baseline()) < 0.01);
    }

    /** The column widths of every table in the DOCX, from its grid, in points. */
    static List<double[]> docxColumns(byte[] docx) {
        String xml = documentXml(docx);
        List<double[]> out = new ArrayList<>();
        Matcher grid = GRID.matcher(xml);
        while (grid.find()) {
            List<Double> widths = new ArrayList<>();
            Matcher column = GRID_COLUMN.matcher(grid.group(1));
            while (column.find()) {
                widths.add(Integer.parseInt(column.group(1)) / 20.0);
            }
            out.add(widths.stream().mapToDouble(Double::doubleValue).toArray());
        }
        return out;
    }

    private static String documentXml(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        throw new AssertionError("no word/document.xml");
    }

    /**
     * A glyph as it is painted: page (from 0), place in the page's drawing order, baseline and
     * size in PDF space (y grows upwards).
     */
    record Painted(int page, int order, String text, double x, double baseline, double width, double size) {

        /** From below the baseline, where an underscore sits, to about the height of a small letter. */
        Rectangle2D box() {
            return new Rectangle2D.Double(x, baseline - 0.2 * size, width, 0.7 * size);
        }
    }

    /** An opaque filled area: page (from 0), place in the page's drawing order, bounds in PDF space. */
    record Fill(int page, int order, Rectangle2D bounds) {
    }

    /** What one PDF paints that the cover checks read, and the height of each page. */
    record Ink(List<Painted> glyphs, List<Fill> fills, List<Double> pageHeights) {

        /**
         * The painted glyphs of the first drawing of {@code word} (spaces ignored), or
         * {@code null}. A glyph may stand for more than one character, a ligature or a pair of
         * surrogates; the match is mapped back to glyphs, and must start and end on a glyph's edge.
         */
        List<Painted> find(String word) {
            String needle = word.replace(" ", "");
            StringBuilder text = new StringBuilder();
            List<Integer> glyphAt = new ArrayList<>();
            for (int i = 0; i < glyphs.size(); i++) {
                text.append(glyphs.get(i).text());
                while (glyphAt.size() < text.length()) {
                    glyphAt.add(i);
                }
            }
            int at = text.indexOf(needle);
            if (at < 0) {
                return null;
            }
            int first = glyphAt.get(at);
            int last = glyphAt.get(at + needle.length() - 1);
            return glyphs.subList(first, last + 1);
        }

        /** The glyphs of {@code of} that an opaque fill painted after them overlaps. */
        List<Painted> covered(List<Painted> of) {
            return of.stream().filter(g -> fills.stream().anyMatch(f -> f.page() == g.page()
                    && f.order() > g.order() && overlap(f.bounds(), g.box()))).toList();
        }

        private static boolean overlap(Rectangle2D a, Rectangle2D b) {
            Rectangle2D common = a.createIntersection(b);
            return common.getWidth() > 0.2 && common.getHeight() > 0.2;
        }
    }

    /** Every visible glyph and every opaque fill of the PDF, in drawing order. */
    static Ink ink(byte[] pdf) {
        List<Painted> glyphs = new ArrayList<>();
        List<Fill> fills = new ArrayList<>();
        List<Double> heights = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (PDPage page : document.getPages()) {
                heights.add((double) page.getMediaBox().getHeight());
                new Painter(page, heights.size() - 1, glyphs, fills).processPage(page);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Ink(glyphs, fills, heights);
    }

    /** Each page as an image, {@code dpi} dots per inch. */
    static List<BufferedImage> pageImages(byte[] pdf, float dpi) {
        List<BufferedImage> out = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            PDFRenderer renderer = new PDFRenderer(document);
            for (int i = 0; i < document.getNumberOfPages(); i++) {
                out.add(renderer.renderImageWithDPI(i, dpi));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    /** Records glyphs and opaque fills with one counter, so that their order is the drawing order. */
    private static final class Painter extends PDFGraphicsStreamEngine {

        private final int page;
        private final List<Painted> glyphs;
        private final List<Fill> fills;
        private final GeneralPath path = new GeneralPath();
        private int order;

        Painter(PDPage pdfPage, int page, List<Painted> glyphs, List<Fill> fills) {
            super(pdfPage);
            this.page = page;
            this.glyphs = glyphs;
            this.fills = fills;
        }

        @Override
        protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement) throws IOException {
            String text = font.toUnicode(code);
            int at = order++;
            if (text != null && !text.isBlank()) {
                glyphs.add(new Painted(page, at, text, matrix.getTranslateX(), matrix.getTranslateY(),
                        displacement.getX() * matrix.getScalingFactorX(), matrix.getScalingFactorY()));
            }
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
        public void fillPath(int windingRule) {
            fill();
            path.reset();
        }

        @Override
        public void fillAndStrokePath(int windingRule) {
            fill();
            path.reset();
        }

        private void fill() {
            int at = order++;
            if (getGraphicsState().getNonStrokeAlphaConstant() >= 0.999) {
                fills.add(new Fill(page, at, path.getBounds2D()));
            }
        }

        @Override
        public void strokePath() {
            order++;
            path.reset();
        }

        @Override
        public void drawImage(PDImage image) {
            order++;
        }

        @Override
        public void shadingFill(COSName shadingName) {
            order++;
        }

        @Override
        public void clip(int windingRule) {
            // Clips do not change what a fill or a glyph covers here.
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
    }

    /**
     * The exact {@code w:line} of the first DOCX paragraph whose text holds {@code text}, in
     * points. Fails when the paragraph sets no line or sets it by another rule: strict on
     * purpose, because under {@code atLeast} or {@code auto} the same number means another
     * distance in Word, and a test that read it alike would pass for the wrong reason.
     */
    static double paragraphLine(byte[] docx, String text) {
        Element spacing = spacing(paragraphWith(docx, text));
        String line = spacing == null ? "" : spacing.getAttributeNS(W, "line");
        String rule = spacing == null ? "" : spacing.getAttributeNS(W, "lineRule");
        if (line.isEmpty() || !rule.equals("exact")) {
            throw new AssertionError("the paragraph sets no exact line: " + text + " (line=" + line
                    + ", lineRule=" + rule + ")");
        }
        return Integer.parseInt(line) / 20.0;
    }

    /** Whether the first DOCX paragraph holding {@code text} is inside a table cell. */
    static boolean inTableCell(byte[] docx, String text) {
        for (Node at = paragraphWith(docx, text).getParentNode(); at != null; at = at.getParentNode()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI()) && "tc".equals(e.getLocalName())) {
                return true;
            }
        }
        return false;
    }

    private static Element spacing(Element paragraph) {
        for (Node at = paragraph.getFirstChild(); at != null; at = at.getNextSibling()) {
            if (at instanceof Element e && W.equals(e.getNamespaceURI()) && "pPr".equals(e.getLocalName())) {
                NodeList found = e.getElementsByTagNameNS(W, "spacing");
                return found.getLength() == 0 ? null : (Element) found.item(0);
            }
        }
        return null;
    }

    private static Element paragraphWith(byte[] docx, String text) {
        Document document;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            document = factory.newDocumentBuilder().parse(new ByteArrayInputStream(
                    documentXml(docx).getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("not readable: word/document.xml", e);
        }
        NodeList paragraphs = document.getElementsByTagNameNS(W, "p");
        for (int i = 0; i < paragraphs.getLength(); i++) {
            if (paragraphs.item(i).getTextContent().contains(text)) {
                return (Element) paragraphs.item(i);
            }
        }
        throw new AssertionError("no DOCX paragraph holds: " + text);
    }
}
