package io.github.demchaav.markdown.containers;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.contentstream.PDFGraphicsStreamEngine;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.graphics.image.PDImage;
import org.apache.pdfbox.util.Matrix;
import org.apache.pdfbox.util.Vector;

import java.awt.geom.GeneralPath;
import java.awt.geom.Point2D;
import java.awt.geom.Rectangle2D;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;

/**
 * What a rendered PDF draws, in page coordinates: glyphs, filled areas, stroked lines and images.
 * Enough to say where a table, a panel or a rule starts and ends.
 */
final class PdfMarks {

    record Glyph(int page, String text, double x, double baseline, double width) {
        double right() {
            return x + width;
        }
    }

    record Box(int page, Rectangle2D bounds) {
    }

    final List<Glyph> glyphs = new ArrayList<>();
    final List<Box> fills = new ArrayList<>();
    final List<Box> strokes = new ArrayList<>();
    final List<Box> images = new ArrayList<>();
    final List<Double> pageWidths = new ArrayList<>();

    private PdfMarks() {
    }

    static PdfMarks read(byte[] pdf) {
        PdfMarks marks = new PdfMarks();
        try (PDDocument document = Loader.loadPDF(pdf)) {
            int index = 0;
            for (PDPage page : document.getPages()) {
                marks.pageWidths.add((double) page.getMediaBox().getWidth());
                marks.new Reader(page, index++).processPage(page);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return marks;
    }

    /** All the drawn text, in drawing order, without spaces. */
    String text() {
        StringBuilder out = new StringBuilder();
        for (Glyph glyph : glyphs) {
            out.append(glyph.text());
        }
        return out.toString().replace(" ", "");
    }

    /** The glyphs of the first drawing of {@code word} (spaces ignored), or {@code null}. */
    List<Glyph> find(String word) {
        String needle = word.replace(" ", "");
        List<Glyph> visible = new ArrayList<>();
        StringBuilder text = new StringBuilder();
        for (Glyph glyph : glyphs) {
            if (!glyph.text().isBlank()) {
                visible.add(glyph);
                text.append(glyph.text());
            }
        }
        int at = text.indexOf(needle);
        return at < 0 ? null : visible.subList(at, at + needle.length());
    }

    /** The smallest fill on the glyph's page that contains the glyph's start: a table cell, a panel. */
    Rectangle2D smallestFillAround(Glyph glyph) {
        Rectangle2D best = null;
        for (Box fill : fills) {
            Rectangle2D b = fill.bounds();
            if (fill.page() == glyph.page() && b.getWidth() > 1 && b.getHeight() > 1
                    && b.contains(glyph.x() + 0.1, glyph.baseline() + 0.5)
                    && (best == null || b.getWidth() * b.getHeight() < best.getWidth() * best.getHeight())) {
                best = b;
            }
        }
        return best;
    }

    /** The largest fill on the glyph's page that contains the glyph's start: the outermost panel. */
    Rectangle2D largestFillAround(Glyph glyph) {
        Rectangle2D best = null;
        for (Box fill : fills) {
            Rectangle2D b = fill.bounds();
            if (fill.page() == glyph.page() && b.contains(glyph.x() + 0.1, glyph.baseline() + 0.5)
                    && (best == null || b.getWidth() * b.getHeight() > best.getWidth() * best.getHeight())) {
                best = b;
            }
        }
        return best;
    }

    /**
     * The table around the cell holding {@code glyph}: the union of every fill on that page whose
     * vertical span equals the cell's (the whole row), widened by the strokes that touch the row.
     */
    Rectangle2D rowAround(Glyph glyph) {
        Rectangle2D cell = smallestFillAround(glyph);
        if (cell == null) {
            return null;
        }
        Rectangle2D row = (Rectangle2D) cell.clone();
        for (Box fill : fills) {
            Rectangle2D b = fill.bounds();
            if (fill.page() == glyph.page() && Math.abs(b.getMinY() - cell.getMinY()) < 0.01
                    && Math.abs(b.getMaxY() - cell.getMaxY()) < 0.01) {
                row.add(b);
            }
        }
        Rectangle2D inked = (Rectangle2D) row.clone();
        for (Box stroke : strokes) {
            Rectangle2D b = stroke.bounds();
            if (stroke.page() == glyph.page() && b.getMaxY() >= row.getMinY() - 0.01
                    && b.getMinY() <= row.getMaxY() + 0.01 && b.getMaxX() >= row.getMinX() - 2
                    && b.getMinX() <= row.getMaxX() + 2) {
                inked.add(b);
            }
        }
        return inked;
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
            glyphs.add(new Glyph(page, text == null ? "?" : text, matrix.getTranslateX(), matrix.getTranslateY(),
                    displacement.getX() * matrix.getScalingFactorX()));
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
            images.add(new Box(page, bounds));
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
            if (path.getCurrentPoint() != null) {
                strokes.add(new Box(page, path.getBounds2D()));
            }
            path.reset();
        }

        @Override
        public void fillPath(int windingRule) {
            if (path.getCurrentPoint() != null) {
                fills.add(new Box(page, path.getBounds2D()));
            }
            path.reset();
        }

        @Override
        public void fillAndStrokePath(int windingRule) {
            if (path.getCurrentPoint() != null) {
                fills.add(new Box(page, path.getBounds2D()));
                strokes.add(new Box(page, path.getBounds2D()));
            }
            path.reset();
        }

        @Override
        public void shadingFill(COSName shadingName) {
        }
    }
}
