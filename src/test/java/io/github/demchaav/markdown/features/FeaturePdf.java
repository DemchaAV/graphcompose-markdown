package io.github.demchaav.markdown.features;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDSimpleFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.action.PDAction;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What a PDF paints, read back: the characters drawn with ink (text drawn for extraction only is
 * left out), filled shapes with their colour, stroked lines, images, links and the outline. Page
 * numbers are 1-based and coordinates are PDF points with {@code y} growing upwards.
 */
final class FeaturePdf {

    /** A painted character. {@code replaced} is the font's missing-glyph box or a {@code ?} stand-in. */
    record Glyph(int page, String text, double x, double y, double size, String font, boolean replaced) {
    }

    /** A painted line of characters that share a baseline, in drawing order. */
    record Line(int page, double x, double y, String text) {
    }

    record Fill(int page, Rectangle2D box, String rgb) {
    }

    record Stroke(int page, Rectangle2D box) {
    }

    record Image(int page, Rectangle2D box, int pixelWidth, int pixelHeight) {
    }

    /** A link: an address, or a page and the top of the view it jumps to. */
    record Link(int page, Rectangle2D box, String uri, int targetPage, double targetTop) {
    }

    record Bookmark(int level, String title, int page) {
    }

    private final String theme;
    private final List<Glyph> glyphs = new ArrayList<>();
    private final List<Fill> fills = new ArrayList<>();
    private final List<Stroke> strokes = new ArrayList<>();
    private final List<Image> images = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();
    private final List<Bookmark> outline = new ArrayList<>();
    private final List<String> extracted = new ArrayList<>();
    private final List<Double> pageHeights = new ArrayList<>();

    private FeaturePdf(String theme) {
        this.theme = theme;
    }

    /** Reads a PDF rendered in the theme called {@code theme}. */
    static FeaturePdf read(byte[] pdf, String theme) throws IOException {
        FeaturePdf out = new FeaturePdf(theme);
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (int index = 0; index < document.getNumberOfPages(); index++) {
                PDPage page = document.getPage(index);
                out.pageHeights.add((double) page.getMediaBox().getHeight());
                out.new Reader(page, index + 1).processPage(page);
                for (PDAnnotation annotation : page.getAnnotations()) {
                    if (annotation instanceof PDAnnotationLink link) {
                        out.links.add(out.link(document, index + 1, link));
                    }
                }
                PDFTextStripper stripper = new PDFTextStripper();
                stripper.setStartPage(index + 1);
                stripper.setEndPage(index + 1);
                out.extracted.add(stripper.getText(document));
            }
            if (document.getDocumentCatalog().getDocumentOutline() != null) {
                out.readOutline(document, document.getDocumentCatalog().getDocumentOutline(), 1);
            }
        }
        return out;
    }

    /** The label of the theme the PDF was rendered in. */
    String theme() {
        return theme;
    }

    int pages() {
        return pageHeights.size();
    }

    double pageHeight(int page) {
        return pageHeights.get(page - 1);
    }

    List<Glyph> glyphs() {
        return glyphs;
    }

    List<Fill> fills() {
        return fills;
    }

    List<Stroke> strokes() {
        return strokes;
    }

    List<Image> images() {
        return images;
    }

    List<Link> links() {
        return links;
    }

    List<Bookmark> outline() {
        return outline;
    }

    /** The text a reader application extracts from every page, pages joined by a line end. */
    String extractedText() {
        return String.join("\n", extracted);
    }

    /** Where some painted text starts: its page, the first character's position, size and font. */
    record Spot(int page, double x, double y, double size, String font) {
    }

    /** The painted characters, grouped into lines by baseline, in drawing order. */
    List<Line> lines() {
        return glyphLines().stream().map(l -> new Line(l.get(0).page(), l.get(0).x(), l.get(0).y(), join(l))).toList();
    }

    /** The first painted line that contains {@code text}, or {@code null}. */
    Line line(String text) {
        return lines().stream().filter(l -> l.text().contains(text)).findFirst().orElse(null);
    }

    /** Every place, in drawing order, where a painted line contains {@code text}. */
    List<Spot> find(String text) {
        List<Spot> out = new ArrayList<>();
        for (List<Glyph> line : glyphLines()) {
            String joined = join(line);
            for (int at = joined.indexOf(text); at >= 0; at = joined.indexOf(text, at + 1)) {
                Glyph glyph = glyphAt(line, at);
                out.add(new Spot(glyph.page(), glyph.x(), glyph.y(), glyph.size(), glyph.font()));
            }
        }
        return out;
    }

    /** The first place {@code text} is painted, or {@code null}. */
    Spot first(String text) {
        List<Spot> all = find(text);
        return all.isEmpty() ? null : all.get(0);
    }

    /**
     * The painted characters from the end of the first {@code from} to the start of the next
     * {@code to}, read across lines and pages in drawing order, or {@code null} when either is not
     * painted.
     */
    List<Glyph> between(String from, String to) {
        List<Glyph> all = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        List<Integer> owner = new ArrayList<>();
        for (Glyph glyph : glyphs) {
            for (int i = 0; i < glyph.text().length(); i++) {
                owner.add(all.size());
            }
            text.append(glyph.text());
            all.add(glyph);
        }
        int start = text.indexOf(from);
        int end = start < 0 ? -1 : text.indexOf(to, start + from.length());
        if (end < 0) {
            return null;
        }
        int first = owner.get(start + from.length());
        int last = owner.get(end);
        return all.subList(first, last);
    }

    private List<List<Glyph>> glyphLines() {
        List<List<Glyph>> out = new ArrayList<>();
        List<Glyph> line = new ArrayList<>();
        Glyph last = null;
        for (Glyph glyph : glyphs) {
            boolean sameLine = last != null && last.page() == glyph.page()
                    && Math.abs(last.y() - glyph.y()) < 0.3 * Math.max(1, glyph.size());
            if (!sameLine && !line.isEmpty()) {
                out.add(line);
                line = new ArrayList<>();
            }
            line.add(glyph);
            last = glyph;
        }
        if (!line.isEmpty()) {
            out.add(line);
        }
        return out;
    }

    private static String join(List<Glyph> line) {
        StringBuilder out = new StringBuilder();
        line.forEach(g -> out.append(g.text()));
        return out.toString();
    }

    private static Glyph glyphAt(List<Glyph> line, int index) {
        int at = 0;
        for (Glyph glyph : line) {
            at += glyph.text().length();
            if (index < at) {
                return glyph;
            }
        }
        return line.get(line.size() - 1);
    }

    private Link link(PDDocument document, int page, PDAnnotationLink link) throws IOException {
        Rectangle2D box = box(link.getRectangle().getLowerLeftX(), link.getRectangle().getLowerLeftY(),
                link.getRectangle().getWidth(), link.getRectangle().getHeight());
        PDAction action = link.getAction();
        if (action instanceof PDActionURI uri) {
            return new Link(page, box, uri.getURI(), 0, 0);
        }
        PDDestination destination = action instanceof PDActionGoTo goTo ? goTo.getDestination() : link.getDestination();
        if (destination instanceof PDPageDestination target) {
            int targetPage = target.retrievePageNumber() + 1;
            if (targetPage == 0 && target.getPage() != null) {
                targetPage = document.getPages().indexOf(target.getPage()) + 1;
            }
            double top = target instanceof PDPageXYZDestination xyz ? xyz.getTop() : -1;
            return new Link(page, box, null, targetPage, top);
        }
        return new Link(page, box, null, 0, 0);
    }

    private void readOutline(PDDocument document, PDOutlineNode node, int level) throws IOException {
        for (PDOutlineItem item : node.children()) {
            PDPage target = item.findDestinationPage(document);
            outline.add(new Bookmark(level, item.getTitle(), target == null ? 0 : document.getPages().indexOf(target) + 1));
            readOutline(document, item, level + 1);
        }
    }

    private static Rectangle2D box(double x, double y, double w, double h) {
        return new Rectangle2D.Double(x, y, w, h);
    }

    private static String rgb(float[] components) {
        if (components.length == 3) {
            return String.format(Locale.ROOT, "%02x%02x%02x", Math.round(components[0] * 255),
                    Math.round(components[1] * 255), Math.round(components[2] * 255));
        }
        if (components.length == 1) {
            int grey = Math.round(components[0] * 255);
            return String.format(Locale.ROOT, "%02x%02x%02x", grey, grey, grey);
        }
        return "other";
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
            RenderingMode mode = getGraphicsState().getTextState().getRenderingMode();
            if (!mode.isFill() && !mode.isStroke()) {
                return;
            }
            String text = font.toUnicode(code);
            boolean question = font instanceof PDSimpleFont simple && simple.getEncoding() != null
                    && "question".equals(simple.getEncoding().getName(code));
            boolean noGlyph = text == null || font instanceof PDType0Font type0 && type0.codeToGID(code) == 0;
            glyphs.add(new Glyph(page, text == null ? Character.toString(0xFFFD) : text,
                    matrix.getTranslateX(), matrix.getTranslateY(), matrix.getScalingFactorY(), font.getName(),
                    noGlyph || question || "?".equals(text)));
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
            Rectangle2D bounds = getGraphicsState().getCurrentTransformationMatrix().createAffineTransform()
                    .createTransformedShape(new Rectangle2D.Double(0, 0, 1, 1)).getBounds2D();
            images.add(new Image(page, bounds, image.getWidth(), image.getHeight()));
        }

        @Override
        public void clip(int windingRule) {
            // The clip is ended by the path operator that follows; nothing is painted.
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
            strokes.add(new Stroke(page, transformed()));
            path.reset();
        }

        @Override
        public void fillPath(int windingRule) throws IOException {
            fills.add(new Fill(page, transformed(), rgb(getGraphicsState().getNonStrokingColor().getComponents())));
            path.reset();
        }

        @Override
        public void fillAndStrokePath(int windingRule) throws IOException {
            strokes.add(new Stroke(page, transformed()));
            fillPath(windingRule);
        }

        @Override
        public void shadingFill(COSName shadingName) {
            // No shading is drawn by the library.
        }

        /** The path is already in device space for this engine, so its bounds are page coordinates. */
        private Rectangle2D transformed() {
            return path.getBounds2D();
        }
    }
}
