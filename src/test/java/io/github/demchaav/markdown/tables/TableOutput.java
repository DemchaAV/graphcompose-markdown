package io.github.demchaav.markdown.tables;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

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

/** Reads back where a rendered table puts its text (PDF) and its column grid (DOCX), in points. */
final class TableOutput {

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
}
