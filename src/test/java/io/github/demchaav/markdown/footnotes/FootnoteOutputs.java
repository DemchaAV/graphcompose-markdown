package io.github.demchaav.markdown.footnotes;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.interactive.action.PDAction;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageXYZDestination;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineNode;
import org.apache.pdfbox.text.PDFTextStripper;
import org.apache.pdfbox.text.TextPosition;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Reads back what the footnote tests check: in a PDF, where each word is drawn and where each
 * internal link jumps to; in a DOCX, the bookmarks, the internal hyperlinks and the paragraphs
 * they sit in.
 */
final class FootnoteOutputs {

    private FootnoteOutputs() {
    }

    /** A word drawn on {@code page}, its first letter at {@code x} on the baseline {@code y} (PDF space). */
    record Word(int page, double x, double y, String text, List<TextPosition> letters) {
    }

    /** Where a drawn piece of text starts. */
    record Spot(int page, double x, double y) {
    }

    /** An internal link: its box on {@code page}, and the page and view top it jumps to. */
    record Link(int page, PDRectangle box, int targetPage, double targetTop) {
        boolean covers(Spot spot) {
            return page == spot.page()
                    && spot.x() >= box.getLowerLeftX() - 1 && spot.x() <= box.getUpperRightX() + 1
                    && spot.y() >= box.getLowerLeftY() - 2 && spot.y() <= box.getUpperRightY() + 2;
        }
    }

    // ------------------------------------------------------------------ PDF

    /** The words and internal links of a PDF. */
    static final class Pdf {
        final List<Word> words = new ArrayList<>();
        final List<Link> links = new ArrayList<>();
        /** The outline's titles, depth first. */
        final List<String> outline = new ArrayList<>();

        static Pdf read(byte[] bytes) {
            Pdf out = new Pdf();
            try (PDDocument document = Loader.loadPDF(bytes)) {
                for (int index = 0; index < document.getNumberOfPages(); index++) {
                    PDPage page = document.getPage(index);
                    int number = index + 1;
                    double height = page.getMediaBox().getHeight();
                    PDFTextStripper stripper = new PDFTextStripper() {
                        @Override
                        protected void writeString(String text, List<TextPosition> letters) {
                            if (!letters.isEmpty()) {
                                TextPosition first = letters.get(0);
                                out.words.add(new Word(number, first.getXDirAdj(), height - first.getYDirAdj(),
                                        text, List.copyOf(letters)));
                            }
                        }
                    };
                    stripper.setStartPage(number);
                    stripper.setEndPage(number);
                    stripper.writeText(document, Writer.nullWriter());
                    for (PDAnnotation annotation : page.getAnnotations()) {
                        if (annotation instanceof PDAnnotationLink link) {
                            PDAction action = link.getAction();
                            PDDestination destination = action instanceof PDActionGoTo goTo
                                    ? goTo.getDestination() : link.getDestination();
                            if (destination instanceof PDPageXYZDestination xyz) {
                                int target = document.getPages().indexOf(xyz.getPage()) + 1;
                                out.links.add(new Link(number, link.getRectangle(), target, xyz.getTop()));
                            }
                        }
                    }
                }
                if (document.getDocumentCatalog().getDocumentOutline() != null) {
                    readOutline(document.getDocumentCatalog().getDocumentOutline(), out.outline);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return out;
        }

        private static void readOutline(PDOutlineNode node, List<String> titles) {
            for (PDOutlineItem item : node.children()) {
                titles.add(item.getTitle());
                readOutline(item, titles);
            }
        }

        /** Every place {@code text} is drawn inside one word, in drawing order. */
        List<Spot> find(String text) {
            List<Spot> spots = new ArrayList<>();
            for (Word word : words) {
                for (int at = word.text().indexOf(text); at >= 0; at = word.text().indexOf(text, at + 1)) {
                    if (word.text().length() == word.letters().size()) {
                        TextPosition letter = word.letters().get(at);
                        double height = word.y() + word.letters().get(0).getYDirAdj();
                        spots.add(new Spot(word.page(), letter.getXDirAdj(), height - letter.getYDirAdj()));
                    } else {
                        spots.add(new Spot(word.page(), word.x(), word.y()));
                    }
                }
            }
            return spots;
        }

        /** The first place {@code text} is drawn inside one word; fails when it is not. */
        Spot first(String text) {
            List<Spot> all = find(text);
            if (all.isEmpty()) {
                throw new AssertionError("'" + text + "' is not drawn");
            }
            return all.get(0);
        }

        /**
         * Where each drawn string that starts with {@code phrase} starts, in drawing order. The
         * stripper hands over a run of words drawn as one string, spaces included, so a phrase
         * at the start of a line or after a link is found whole.
         */
        List<Spot> phrases(String phrase) {
            return words.stream().filter(w -> w.text().startsWith(phrase))
                    .map(w -> new Spot(w.page(), w.x(), w.y())).toList();
        }

        /** The first drawn string that starts with {@code phrase}; fails when there is none. */
        Spot phrase(String phrase) {
            List<Spot> all = phrases(phrase);
            if (all.isEmpty()) {
                throw new AssertionError("'" + phrase + "' is not drawn");
            }
            return all.get(0);
        }

        /** The internal link drawn over {@code spot}, or {@code null}. */
        Link linkOver(Spot spot) {
            Spot inside = new Spot(spot.page(), spot.x() + 1, spot.y() + 2);
            return links.stream().filter(l -> l.covers(inside)).findFirst().orElse(null);
        }

        /**
         * Every word drawn before the word {@code until} (the notes' title), as page, baseline,
         * x and text, with each footnote number replaced by {@code #}: two documents that differ
         * only in which notes their markers cite lay out alike exactly when these are equal.
         */
        List<String> layoutBefore(String until) {
            List<String> out = new ArrayList<>();
            for (Word word : words) {
                if (word.text().equals(until)) {
                    break;
                }
                out.add(String.format(java.util.Locale.ROOT, "p%d y=%.2f x=%.2f %s", word.page(), word.y(), word.x(),
                        word.text().replaceAll("\\[\\d+]", "[#]")));
            }
            return out;
        }
    }

    /**
     * Where the way back of note {@code n} goes wrong, or {@code null} when it is right: the note's
     * marker (the last {@code [n]} drawn) carries a link, and it jumps to the top of the block that
     * first cites it: the last string starting with {@code blockStart} drawn up to that first cite.
     * The view top lands on that block's page, at or at most 30 pt above its first baseline (a
     * heading's space above it is part of the block).
     */
    static String wayBackProblem(Pdf pdf, int n, String blockStart) {
        String marker = "[" + n + "]";
        List<Spot> markers = pdf.find(marker);
        if (markers.size() < 2) {
            return marker + " is drawn " + markers.size() + " times";
        }
        Spot note = markers.get(markers.size() - 1);
        Link back = pdf.linkOver(note);
        if (back == null) {
            return "note " + marker + " has no link back";
        }
        Word block = null;
        for (Word word : pdf.words) {
            if (word.text().startsWith(blockStart)) {
                block = word;
            }
            if (word.text().contains(marker)) {
                break;
            }
        }
        if (block == null) {
            return "no '" + blockStart + "' is drawn before the first " + marker;
        }
        if (back.targetPage() != block.page() || back.targetTop() < block.y() || back.targetTop() > block.y() + 30) {
            return "note [" + n + "] jumps to p" + back.targetPage() + " top " + back.targetTop()
                    + ", its block starts on p" + block.page() + " at " + block.y();
        }
        return null;
    }

    // ------------------------------------------------------------------ DOCX

    private static final Pattern PARAGRAPH = Pattern.compile("<w:p[ >].*?</w:p>", Pattern.DOTALL);
    private static final Pattern TEXT = Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>");
    private static final Pattern BOOKMARK = Pattern.compile("<w:bookmarkStart [^>]*w:name=\"([^\"]+)\"");
    private static final Pattern HYPERLINK = Pattern.compile("<w:hyperlink [^>]*w:anchor=\"([^\"]+)\"");

    /** The body of a DOCX: {@code word/document.xml}. */
    static String documentXml(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        throw new IllegalStateException("no word/document.xml");
    }

    /** Every bookmark name, in document order, repeats included. */
    static List<String> bookmarks(String xml) {
        List<String> out = new ArrayList<>();
        Matcher m = BOOKMARK.matcher(xml);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /** Every internal hyperlink's anchor, in document order. */
    static List<String> hyperlinkAnchors(String xml) {
        List<String> out = new ArrayList<>();
        Matcher m = HYPERLINK.matcher(xml);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    /**
     * What is wrong with the DOCX's internal links, or {@code null}: a bookmark name that appears
     * twice, or a hyperlink anchor without exactly one bookmark of that name.
     */
    static String linkProblem(String xml) {
        Map<String, Integer> counts = new HashMap<>();
        bookmarks(xml).forEach(b -> counts.merge(b, 1, Integer::sum));
        List<String> wrong = new ArrayList<>();
        counts.forEach((name, count) -> {
            if (count > 1) {
                wrong.add("bookmark " + name + " appears " + count + " times");
            }
        });
        for (String anchor : hyperlinkAnchors(xml)) {
            if (!counts.containsKey(anchor)) {
                wrong.add("a link to " + anchor + ", which no bookmark has");
            }
        }
        return wrong.isEmpty() ? null : String.join("; ", wrong);
    }

    /** Each bookmark's paragraph text, by bookmark name. */
    static Map<String, String> bookmarkParagraphs(String xml) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher p = PARAGRAPH.matcher(xml);
        while (p.find()) {
            String paragraph = p.group();
            Matcher b = BOOKMARK.matcher(paragraph);
            while (b.find()) {
                out.put(b.group(1), text(paragraph));
            }
        }
        return out;
    }

    /** The text of every paragraph, in order. */
    static List<String> paragraphs(String xml) {
        List<String> out = new ArrayList<>();
        Matcher p = PARAGRAPH.matcher(xml);
        while (p.find()) {
            out.add(text(p.group()));
        }
        return out;
    }

    private static String text(String paragraph) {
        StringBuilder text = new StringBuilder();
        Matcher t = TEXT.matcher(paragraph);
        while (t.find()) {
            text.append(t.group(1));
        }
        return text.toString();
    }

    /**
     * Where the way back of note {@code n} goes wrong in a DOCX, or {@code null}: the note's marker
     * links to {@code fnref_n}, and that bookmark sits in the paragraph that cites {@code [n]}
     * (somewhere other than at its start, where a note's own marker is) and starts with
     * {@code blockStart}.
     */
    static String docxWayBackProblem(String xml, int n, String blockStart) {
        String name = "fnref_" + n;
        if (!hyperlinkAnchors(xml).contains(name)) {
            return "nothing links to " + name;
        }
        String paragraph = bookmarkParagraphs(xml).get(name);
        if (paragraph == null) {
            return "no bookmark " + name;
        }
        if (!paragraph.startsWith(blockStart) || paragraph.indexOf("[" + n + "]") <= 0) {
            return name + " sits in '" + paragraph + "'";
        }
        return null;
    }

    /**
     * The first table's structure: rows, cells, cell and paragraph properties, text, with every
     * bookmark and every run's properties removed and every footnote number replaced by {@code #}.
     * Run properties are left out because the export sets them against document-wide defaults,
     * which depend on every run of the document, the notes included.
     */
    static String tableStructure(String xml) {
        String table = xml.substring(xml.indexOf("<w:tbl>"), xml.indexOf("</w:tbl>"));
        return table.replaceAll("<w:bookmarkStart [^>]*/>", "")
                .replaceAll("<w:bookmarkEnd [^>]*/>", "")
                .replaceAll("(?s)<w:rPr>.*?</w:rPr>", "")
                .replaceAll("w:anchor=\"fn(ref)?_\\d+\"", "w:anchor=\"#\"")
                .replaceAll("\\[\\d+]", "[#]");
    }

    /**
     * The body before the notes' title with every bookmark removed and every footnote number
     * replaced by {@code #}: two documents that differ only in which notes their markers cite
     * have the same structure exactly when these are equal.
     */
    static String structureBeforeNotes(String xml) {
        int notes = xml.indexOf(">Notes</w:t>");
        String body = notes < 0 ? xml : xml.substring(0, notes);
        return body.replaceAll("<w:bookmarkStart [^>]*/>", "")
                .replaceAll("<w:bookmarkEnd [^>]*/>", "")
                .replaceAll("w:anchor=\"fn(ref)?_\\d+\"", "w:anchor=\"#\"")
                .replaceAll("\\[\\d+]", "[#]");
    }
}
