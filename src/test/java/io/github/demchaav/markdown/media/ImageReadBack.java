package io.github.demchaav.markdown.media;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;
import org.apache.pdfbox.util.Matrix;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.imageio.ImageIO;
import javax.xml.parsers.DocumentBuilderFactory;
import java.awt.geom.Point2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** Reads the images of a rendered PDF and DOCX back: where they are drawn and at what size. */
final class ImageReadBack {

    static final String W = "http://schemas.openxmlformats.org/wordprocessingml/2006/main";
    private static final String WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";
    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";
    private static final String R = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";

    /** The folder of the generated test images. */
    static final Path IMAGES = resourceFolder();

    private ImageReadBack() {
    }

    private static Path resourceFolder() {
        try {
            return Path.of(ImageReadBack.class.getResource("/images/small.png").toURI()).getParent();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * An image drawn in the PDF, in points from the page's bottom left.
     *
     * @param softMask whether the image carries a soft mask, so its transparency is kept
     */
    record Drawn(int page, int pixelWidth, int pixelHeight, double x, double y, double width, double height,
                 boolean softMask) {
        double top() {
            return y + height;
        }
    }

    /**
     * A picture of the DOCX, sized in points.
     *
     * @param paragraph the index of the body paragraph holding it
     */
    record Placed(int pixelWidth, int pixelHeight, double width, double height, String descr, int paragraph) {
    }

    static List<Drawn> pdfImages(byte[] pdf) {
        List<Drawn> out = new ArrayList<>();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            int index = 0;
            for (PDPage page : document.getPages()) {
                int pageIndex = index++;
                new PDFGraphicsStreamEngine(page) {
                    {
                        processPage(page);
                    }

                    @Override
                    public void drawImage(PDImage image) throws IOException {
                        Matrix m = getGraphicsState().getCurrentTransformationMatrix();
                        boolean mask = image instanceof PDImageXObject x && x.getSoftMask() != null;
                        out.add(new Drawn(pageIndex, image.getWidth(), image.getHeight(), m.getTranslateX(),
                                m.getTranslateY(), m.getScalingFactorX(), m.getScalingFactorY(), mask));
                    }

                    @Override public void appendRectangle(Point2D p0, Point2D p1, Point2D p2, Point2D p3) { }
                    @Override public void clip(int windingRule) { }
                    @Override public void moveTo(float x, float y) { }
                    @Override public void lineTo(float x, float y) { }
                    @Override public void curveTo(float x1, float y1, float x2, float y2, float x3, float y3) { }
                    @Override public Point2D getCurrentPoint() { return new Point2D.Float(); }
                    @Override public void closePath() { }
                    @Override public void endPath() { }
                    @Override public void strokePath() { }
                    @Override public void fillPath(int windingRule) { }
                    @Override public void fillAndStrokePath(int windingRule) { }
                    @Override public void shadingFill(COSName shadingName) { }
                };
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return out;
    }

    static int pdfPages(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getNumberOfPages();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static boolean pdfTagged(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return document.getDocumentCatalog().getStructureTreeRoot() != null;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static String pdfText(byte[] pdf) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(document);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * The baseline of the first line holding {@code text}, in points from the page's bottom,
     * and its font size: {@code {page, baseline, size}}; {@code null} when the text is absent.
     */
    static double[] pdfLine(byte[] pdf, String text) {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            double[][] found = new double[1][];
            PDFTextStripper stripper = new PDFTextStripper() {
                @Override
                protected void writeString(String line, List<TextPosition> positions) throws IOException {
                    if (found[0] == null && line.contains(text)) {
                        TextPosition first = positions.get(line.indexOf(text));
                        found[0] = new double[]{getCurrentPageNo() - 1,
                                first.getPageHeight() - first.getYDirAdj(), first.getFontSizeInPt()};
                    }
                    super.writeString(line, positions);
                }
            };
            stripper.getText(document);
            return found[0];
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** The parts of a DOCX by name. */
    static Map<String, byte[]> parts(byte[] docx) {
        Map<String, byte[]> parts = new HashMap<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                parts.put(entry.getName(), zip.readAllBytes());
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return parts;
    }

    static Document xml(byte[] bytes) {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            return factory.newDocumentBuilder().parse(new ByteArrayInputStream(bytes));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The body paragraphs of the DOCX, in order, nested ones (in tables) included. */
    static List<Element> paragraphs(byte[] docx) {
        NodeList list = xml(parts(docx).get("word/document.xml")).getElementsByTagNameNS(W, "p");
        List<Element> out = new ArrayList<>();
        for (int i = 0; i < list.getLength(); i++) {
            out.add((Element) list.item(i));
        }
        return out;
    }

    static String docxText(byte[] docx) {
        StringBuilder text = new StringBuilder();
        for (Element paragraph : paragraphs(docx)) {
            NodeList runs = paragraph.getElementsByTagNameNS(W, "t");
            for (int i = 0; i < runs.getLength(); i++) {
                text.append(runs.item(i).getTextContent());
            }
            text.append('\n');
        }
        return text.toString();
    }

    static List<Placed> docxImages(byte[] docx) {
        Map<String, byte[]> parts = parts(docx);
        Map<String, String> targets = new HashMap<>();
        NodeList rels = xml(parts.get("word/_rels/document.xml.rels"))
                .getElementsByTagNameNS("http://schemas.openxmlformats.org/package/2006/relationships", "Relationship");
        for (int i = 0; i < rels.getLength(); i++) {
            Element rel = (Element) rels.item(i);
            targets.put(rel.getAttribute("Id"), "word/" + rel.getAttribute("Target"));
        }
        List<Element> paragraphs = paragraphs(docx);
        List<Placed> out = new ArrayList<>();
        for (int p = 0; p < paragraphs.size(); p++) {
            NodeList drawings = paragraphs.get(p).getElementsByTagNameNS(W, "drawing");
            for (int d = 0; d < drawings.getLength(); d++) {
                Element drawing = (Element) drawings.item(d);
                Element extent = (Element) drawing.getElementsByTagNameNS(WP, "extent").item(0);
                Element docPr = (Element) drawing.getElementsByTagNameNS(WP, "docPr").item(0);
                Element blip = (Element) drawing.getElementsByTagNameNS(A, "blip").item(0);
                BufferedImage media = read(parts.get(targets.get(blip.getAttributeNS(R, "embed"))));
                out.add(new Placed(media.getWidth(), media.getHeight(),
                        Long.parseLong(extent.getAttribute("cx")) / 12700.0,
                        Long.parseLong(extent.getAttribute("cy")) / 12700.0,
                        docPr.getAttribute("descr"), p));
            }
        }
        return out;
    }

    /** The space before or after a paragraph, in twentieths of a point; 0 when none is written. */
    static int spacing(Element paragraph, String side) {
        NodeList spacing = paragraph.getElementsByTagNameNS(W, "spacing");
        for (int i = 0; i < spacing.getLength(); i++) {
            Element element = (Element) spacing.item(i);
            if (element.getParentNode().getLocalName().equals("pPr") && element.hasAttributeNS(W, side)) {
                return Integer.parseInt(element.getAttributeNS(W, side));
            }
        }
        return 0;
    }

    static BufferedImage read(byte[] bytes) {
        try {
            return ImageIO.read(new ByteArrayInputStream(bytes));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static byte[] bytes(String image) {
        try {
            return Files.readAllBytes(IMAGES.resolve(image));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
