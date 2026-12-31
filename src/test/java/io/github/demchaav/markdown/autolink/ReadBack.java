package io.github.demchaav.markdown.autolink;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionURI;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem;
import org.apache.pdfbox.text.PDFTextStripper;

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
 * What a Markdown snippet becomes when it is read back from its PDF and its DOCX: the PDF's text,
 * link targets and outline titles; the DOCX body's text, external link targets, internal link
 * anchors and bookmark names.
 */
public record ReadBack(String pdfText, List<String> pdfLinks, List<String> pdfOutline,
                String docxText, List<String> docxLinks, List<String> docxAnchors, List<String> docxBookmarks) {

    private static final Pattern TEXT = Pattern.compile("<w:t(?: [^>]*)?>([^<]*)</w:t>|<w:tab/>|</w:p>");
    private static final Pattern EXTERNAL = Pattern.compile("<w:hyperlink [^>]*?r:id=\"([^\"]+)\"");
    private static final Pattern ANCHOR = Pattern.compile("<w:hyperlink [^>]*?w:anchor=\"([^\"]+)\"");
    private static final Pattern BOOKMARK = Pattern.compile("<w:bookmarkStart [^>]*?w:name=\"([^\"]+)\"");
    private static final Pattern RELATIONSHIP = Pattern.compile("<Relationship [^>]*?Id=\"([^\"]+)\"[^>]*?Target=\"([^\"]+)\"");

    public static ReadBack of(String markdown) {
        var result = MarkdownComposer.create(DefaultMarkdownTheme.light()).render(markdown);
        try {
            return read(result.toPdfBytes(), result.toDocxBytes());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static ReadBack read(byte[] pdf, byte[] docx) throws IOException {
        String pdfText;
        List<String> pdfLinks = new ArrayList<>();
        List<String> outline = new ArrayList<>();
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            pdfText = new PDFTextStripper().getText(doc).strip().replaceAll("\\R", "\n");
            for (PDPage page : doc.getPages()) {
                for (PDAnnotation annotation : page.getAnnotations()) {
                    if (annotation instanceof PDAnnotationLink link && link.getAction() instanceof PDActionURI uri) {
                        pdfLinks.add(uri.getURI());
                    }
                }
            }
            if (doc.getDocumentCatalog().getDocumentOutline() != null) {
                for (PDOutlineItem item : doc.getDocumentCatalog().getDocumentOutline().children()) {
                    outline.add(item.getTitle());
                }
            }
        }
        String body = null;
        String rels = null;
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry; (entry = zip.getNextEntry()) != null; ) {
                if (entry.getName().equals("word/document.xml")) {
                    body = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                } else if (entry.getName().equals("word/_rels/document.xml.rels")) {
                    rels = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        }
        StringBuilder text = new StringBuilder();
        for (Matcher m = TEXT.matcher(body); m.find(); ) {
            if (m.group().equals("</w:p>")) {
                text.append('\n');
            } else {
                text.append(m.group(1) == null ? "\t" : unescape(m.group(1)));
            }
        }
        List<String> targets = new ArrayList<>();
        for (Matcher m = EXTERNAL.matcher(body); m.find(); ) {
            for (Matcher r = RELATIONSHIP.matcher(rels); r.find(); ) {
                if (r.group(1).equals(m.group(1))) {
                    targets.add(unescape(r.group(2)));
                }
            }
        }
        return new ReadBack(pdfText, pdfLinks, outline, text.toString().strip(), targets,
                all(ANCHOR, body), all(BOOKMARK, body));
    }

    private static List<String> all(Pattern pattern, String xml) {
        List<String> out = new ArrayList<>();
        for (Matcher m = pattern.matcher(xml); m.find(); ) {
            out.add(unescape(m.group(1)));
        }
        return out;
    }

    private static String unescape(String xml) {
        return xml.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'")
                .replace("&amp;", "&");
    }
}
