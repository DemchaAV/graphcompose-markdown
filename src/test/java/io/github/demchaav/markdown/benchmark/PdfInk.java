package io.github.demchaav.markdown.benchmark;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDNamedDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline;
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

/**
 * What the drawing commands of a PDF paint, in drawing order. Characters come from the glyph
 * codes, so a character replaced by {@code ?} is seen as {@code ?} even where the PDF carries
 * other text for extraction. Coordinates are points from the bottom left corner of the page.
 * Invisible text (rendering mode 3 or 7, which paints nothing) is not a mark: it is only what
 * extraction returns, such as the text a drawn emoji carries.
 *
 * <p>A shading painted with {@code sh} (a gradient) is read as a {@link Fill} over the bounds of
 * the clip it paints, in the shading's first colour: it paints everything the clip lets through.
 * Clipping is tracked only for that; every other mark is recorded at its full size.</p>
 */
final class PdfInk {

    /** One painted thing. {@code order} counts through the whole document. */
    sealed interface Mark permits Glyph, Fill, Stroke, Image {
        int page();

        int order();

        Rectangle2D bounds();
    }

    /** A character. {@code font} tells faces apart, {@code noGlyph} is the font's missing-glyph box. */
    record Glyph(int page, int order, String text, double x, double baseline, double width, double size,
                 String font, boolean noGlyph) implements Mark {
        double right() {
            return x + width;
        }

        /** From just under the baseline to about the height of a small letter. */
        @Override
        public Rectangle2D bounds() {
            return new Rectangle2D.Double(x, baseline - 0.1 * size, width, 0.55 * size);
        }

        boolean isReplaced() {
            return noGlyph || text.equals("?");
        }
    }

    record Fill(int page, int order, Rectangle2D bounds, boolean opaque, int rgb) implements Mark {
    }

    record Stroke(int page, int order, Rectangle2D bounds, double lineWidth) implements Mark {
    }

    record Image(int page, int order, Rectangle2D bounds, int pixelWidth, int pixelHeight) implements Mark {
    }

    record Page(double width, double height) {
    }

    /** A link to a URI, or inside the document to {@code targetTop} on {@code targetPage}. */
    record Link(int page, Rectangle2D area, String uri, int targetPage, double targetTop) {
    }

    record Bookmark(int depth, String title) {
    }

    private final List<Page> pages = new ArrayList<>();
    private final List<Mark> marks = new ArrayList<>();
    private final List<Glyph> glyphs = new ArrayList<>();
    private final List<Link> links = new ArrayList<>();
    private final List<Bookmark> outline = new ArrayList<>();
    private final String extractedText;
    private final StringBuilder drawn = new StringBuilder();
    private final List<Glyph> glyphAt = new ArrayList<>();

    PdfInk(byte[] pdf) throws IOException {
        try (PDDocument document = Loader.loadPDF(pdf)) {
            for (PDPage page : document.getPages()) {
                pages.add(new Page(page.getMediaBox().getWidth(), page.getMediaBox().getHeight()));
                new Reader(page, pages.size() - 1).processPage(page);
                readLinks(document, page);
            }
            PDDocumentOutline root = document.getDocumentCatalog().getDocumentOutline();
            if (root != null) {
                readOutline(root, 0);
            }
            extractedText = new PDFTextStripper().getText(document);
        }
        for (Mark mark : marks) {
            if (mark instanceof Glyph glyph && !BenchmarkSource.compact(glyph.text()).isEmpty()) {
                glyphs.add(glyph);
                String text = BenchmarkSource.compact(glyph.text());
                drawn.append(text);
                for (int i = 0; i < text.length(); i++) {
                    glyphAt.add(glyph);
                }
            }
        }
    }

    List<Page> pages() {
        return pages;
    }

    List<Mark> marks() {
        return marks;
    }

    /** The visible characters, without blanks. */
    List<Glyph> glyphs() {
        return glyphs;
    }

    List<Link> links() {
        return links;
    }

    List<Bookmark> outline() {
        return outline;
    }

    /** What text extraction returns, which is not proof of what was drawn. */
    String extractedText() {
        return extractedText;
    }

    /** The drawn characters in drawing order, without blanks. */
    String drawnText() {
        return drawn.toString();
    }

    boolean draws(String text) {
        return drawn.indexOf(BenchmarkSource.compact(text)) >= 0;
    }

    /** The glyphs of the first occurrence of {@code text}, or {@code null}. */
    List<Glyph> find(String text) {
        return findFrom(text, 0);
    }

    /** The glyphs of the first occurrence of {@code text} after {@code previous}, or {@code null}. */
    List<Glyph> findAfter(List<Glyph> previous, String text) {
        return previous == null ? null : findFrom(text, lastIndex(previous) + 1);
    }

    /** The glyphs drawn between two texts, or {@code null} if either is missing. */
    List<Glyph> between(String before, String after) {
        List<Glyph> first = find(before);
        List<Glyph> last = findAfter(first, after);
        if (last == null) {
            return null;
        }
        return distinct(lastIndex(first) + 1, glyphAt.indexOf(last.get(0)));
    }

    int count(String text) {
        String wanted = BenchmarkSource.compact(text);
        int count = 0;
        for (int at = drawn.indexOf(wanted); at >= 0; at = drawn.indexOf(wanted, at + wanted.length())) {
            count++;
        }
        return count;
    }

    /** The glyphs that share a baseline with {@code glyph}, from left to right. */
    List<Glyph> line(Glyph glyph) {
        return glyphs.stream()
                .filter(g -> g.page() == glyph.page() && Math.abs(g.baseline() - glyph.baseline()) < 1.0)
                .sorted((a, b) -> Double.compare(a.x(), b.x()))
                .toList();
    }

    static String text(List<Glyph> glyphs) {
        StringBuilder out = new StringBuilder();
        glyphs.forEach(g -> out.append(BenchmarkSource.compact(g.text())));
        return out.toString();
    }

    private List<Glyph> findFrom(String text, int from) {
        String wanted = BenchmarkSource.compact(text);
        int at = drawn.indexOf(wanted, from);
        return at < 0 ? null : distinct(at, at + wanted.length());
    }

    private int lastIndex(List<Glyph> found) {
        return glyphAt.lastIndexOf(found.get(found.size() - 1));
    }

    private List<Glyph> distinct(int from, int to) {
        List<Glyph> out = new ArrayList<>();
        for (Glyph glyph : glyphAt.subList(from, Math.max(from, to))) {
            if (out.isEmpty() || out.get(out.size() - 1) != glyph) {
                out.add(glyph);
            }
        }
        return out;
    }

    private void readLinks(PDDocument document, PDPage page) throws IOException {
        for (PDAnnotation annotation : page.getAnnotations()) {
            if (!(annotation instanceof PDAnnotationLink link)) {
                continue;
            }
            Rectangle2D area = new Rectangle2D.Double(link.getRectangle().getLowerLeftX(),
                    link.getRectangle().getLowerLeftY(), link.getRectangle().getWidth(),
                    link.getRectangle().getHeight());
            if (link.getAction() instanceof PDActionURI uri) {
                links.add(new Link(pages.size() - 1, area, uri.getURI(), -1, 0));
                continue;
            }
            PDDestination target = link.getAction() instanceof PDActionGoTo goTo
                    ? goTo.getDestination()
                    : link.getDestination();
            if (target instanceof PDNamedDestination named) {
                target = document.getDocumentCatalog().findNamedDestinationPage(named);
            }
            if (target instanceof PDPageDestination destination) {
                links.add(new Link(pages.size() - 1, area, null, destination.retrievePageNumber(),
                        destination instanceof PDPageXYZDestination xyz ? xyz.getTop() : Double.NaN));
            } else {
                links.add(new Link(pages.size() - 1, area, null, -1, Double.NaN));
            }
        }
    }

    private void readOutline(PDOutlineNode node, int depth) {
        for (PDOutlineItem item : node.children()) {
            outline.add(new Bookmark(depth, item.getTitle()));
            readOutline(item, depth + 1);
        }
    }

    private final class Reader extends PDFGraphicsStreamEngine {

        private final int page;
        private final GeneralPath path = new GeneralPath();

        Reader(PDPage pdfPage, int page) {
            super(pdfPage);
            this.page = page;
        }

        /** Records a character that paints: invisible text is there for extraction only. */
        @Override
        protected void showGlyph(Matrix matrix, PDFont font, int code, Vector displacement) throws IOException {
            RenderingMode mode = getGraphicsState().getTextState().getRenderingMode();
            if (!mode.isFill() && !mode.isStroke()) {
                return;
            }
            String text = font.toUnicode(code);
            boolean noGlyph = text == null || font instanceof PDType0Font type0 && type0.codeToGID(code) == 0;
            marks.add(new Glyph(page, marks.size(), text == null ? Character.toString(0xFFFD) : text,
                    matrix.getTranslateX(), matrix.getTranslateY(),
                    displacement.getX() * matrix.getScalingFactorX(), matrix.getScalingFactorY(),
                    font.getName(), noGlyph));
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
            marks.add(new Image(page, marks.size(), bounds, image.getWidth(), image.getHeight()));
        }

        /**
         * Narrows the clip a later shading fill paints. Other marks do not read it: they are
         * recorded at their full size.
         */
        @Override
        public void clip(int windingRule) {
            GeneralPath clip = new GeneralPath(path);
            clip.setWindingRule(windingRule);
            getGraphicsState().intersectClippingPath(clip);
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

        /** Records each line of a path on its own, because one command may stroke several. */
        @Override
        public void strokePath() {
            double width = getGraphicsState().getLineWidth()
                    * getGraphicsState().getCurrentTransformationMatrix().getScalingFactorY();
            for (Rectangle2D bounds : subpaths()) {
                marks.add(new Stroke(page, marks.size(), bounds, width));
            }
            path.reset();
        }

        @Override
        public void fillPath(int windingRule) throws IOException {
            fill();
            path.reset();
        }

        @Override
        public void fillAndStrokePath(int windingRule) throws IOException {
            fill();
            strokePath();
        }

        /** A shading paints its whole clip: a fill over the clip's bounds, in its first colour. */
        @Override
        public void shadingFill(COSName shadingName) throws IOException {
            marks.add(new Fill(page, marks.size(), getGraphicsState().getCurrentClippingPath().getBounds2D(),
                    getGraphicsState().getNonStrokeAlphaConstant() >= 0.999,
                    firstColour(getResources().getShading(shadingName))));
        }

        /** The shading's colour at the start of its domain, as RGB; black when it has none. */
        private static int firstColour(PDShading shading) throws IOException {
            if (shading == null || shading.getFunction() == null) {
                return 0; // a mesh shading has no function to read a first colour from
            }
            float[] rgb = shading.getColorSpace().toRGB(shading.evalFunction(0f));
            return Math.round(rgb[0] * 255) << 16 | Math.round(rgb[1] * 255) << 8 | Math.round(rgb[2] * 255);
        }

        private void fill() throws IOException {
            marks.add(new Fill(page, marks.size(), path.getBounds2D(),
                    getGraphicsState().getNonStrokeAlphaConstant() >= 0.999,
                    getGraphicsState().getNonStrokingColor().toRGB()));
        }

        private List<Rectangle2D> subpaths() {
            List<Rectangle2D> out = new ArrayList<>();
            GeneralPath current = new GeneralPath();
            double[] c = new double[6];
            for (var it = path.getPathIterator(null); !it.isDone(); it.next()) {
                switch (it.currentSegment(c)) {
                    case java.awt.geom.PathIterator.SEG_MOVETO -> {
                        if (current.getCurrentPoint() != null) {
                            out.add(current.getBounds2D());
                        }
                        current.reset();
                        current.moveTo(c[0], c[1]);
                    }
                    case java.awt.geom.PathIterator.SEG_LINETO -> current.lineTo(c[0], c[1]);
                    case java.awt.geom.PathIterator.SEG_QUADTO -> current.quadTo(c[0], c[1], c[2], c[3]);
                    case java.awt.geom.PathIterator.SEG_CUBICTO ->
                            current.curveTo(c[0], c[1], c[2], c[3], c[4], c[5]);
                    default -> current.closePath();
                }
            }
            if (current.getCurrentPoint() != null) {
                out.add(current.getBounds2D());
            }
            return out;
        }
    }
}
