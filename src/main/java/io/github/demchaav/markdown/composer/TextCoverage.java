package io.github.demchaav.markdown.composer;

import com.demcha.compose.document.node.DocumentNode;
import com.demcha.compose.document.node.InlineHighlightRun;
import com.demcha.compose.document.node.InlineRun;
import com.demcha.compose.document.node.InlineTextRun;
import com.demcha.compose.document.node.ListItem;
import com.demcha.compose.document.node.ListMarker;
import com.demcha.compose.document.node.ListNode;
import com.demcha.compose.document.node.PageFieldNode;
import com.demcha.compose.document.node.PageReferenceNode;
import com.demcha.compose.document.node.ParagraphNode;
import com.demcha.compose.document.node.TableNode;
import com.demcha.compose.document.style.DocumentTextDecoration;
import com.demcha.compose.document.style.DocumentTextStyle;
import com.demcha.compose.document.table.DocumentTableCell;
import com.demcha.compose.document.table.DocumentTableStyle;
import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontLibrary;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.diagnostics.RemovedCharacter;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;
import org.apache.fontbox.ttf.CmapLookup;
import org.apache.fontbox.ttf.TTFParser;
import org.apache.fontbox.ttf.TrueTypeFont;
import org.apache.pdfbox.io.RandomAccessReadBuffer;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.font.PDFont;
import org.apache.pdfbox.pdmodel.font.PDType0Font;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Finds the characters a document will lose: those its PDF font has no glyph for (the PDF draws
 * {@code '?'}) and those the renderer removes without a trace.
 *
 * <p>It reads the document the composer built, through the public node records of the session
 * ({@code DocumentSession.roots()}), plus the footer text, which is not a node. It needs no
 * layout and logs nothing, so it gives the same answer on every call, whatever the logging
 * set-up. A font face is resolved the way the engine resolves it ({@link FontLibrary#resolveFamily}
 * and the text decoration) and asked whether it can encode each character: the WinAnsi encoding
 * for the standard 14 fonts, the font's own character map for a registered font.</p>
 *
 * <p>A family with a fallback chain ({@link FontFamilyDefinition#fallbacks()}) is checked the
 * way the engine draws it: a character its own face cannot encode is looked up in each family of
 * the chain in order, in the same face, and is reported only when none of them can encode it.
 * The chain is not followed further than one step, as the engine does not follow it. The
 * diagnostic then names the text's own face, which is the one that draws the {@code '?'}. The
 * footer is checked in its own face alone: the PDF backend draws it without the chain (the DOCX
 * export cuts it, but a missing glyph only concerns the PDF).</p>
 *
 * <p>A plain-text table cell (not a composed one) is checked in its own style or the table's
 * default cell style; row and column styles are not applied. The library's own cells are
 * composed paragraphs, so this only concerns a custom renderer.</p>
 *
 * <p>A list node's items are checked in their runs' styles, or the list's where a run or a
 * plain-text item has none, and so are the blocks an item holds and its sub-items, at any
 * depth. A marker's characters (a number, a text bullet, the default the engine picks for an
 * item without one, or the text runs of a marker made of runs) are checked in the list's style;
 * a drawn bullet shape or checkbox has no characters. Not seen: text drawn inside a chart or a
 * barcode node, and, never set by the library, a paragraph's first-line bullet prefix and a page
 * reference's placeholder text.</p>
 *
 * <p>A paragraph given as plain text (no inline runs) is checked in its own style. The engine
 * reads {@code *}, {@code _} and backticks in such text as emphasis and may draw parts of it in
 * a bold or italic face; the check does not, so for that text the face named in a
 * {@link MissingGlyph} may be the regular one. The library's body text is built from inline
 * runs; front matter, image alt text, raw source and book TOC entries are plain text.</p>
 *
 * <p>A registered font file is read once while it stays in {@link FontCmaps#SHARED}, not once
 * per check: its name and its Unicode character map are kept there, keyed by the source's
 * {@link FontFamilyDefinition.FontBinarySource#description() description}, as the engine keys
 * the font programs it has parsed.</p>
 */
final class TextCoverage {

    /** Context kept on each side of a character in an excerpt, in code points. */
    private static final int EXCERPT_SIDE = 20;

    private final Map<FontName, FontFamilyDefinition> families = new HashMap<>();
    private final Map<String, Face> faces = new HashMap<>();
    private final Map<String, Chain> chains = new HashMap<>();
    private final Map<Object, Finding> findings = new LinkedHashMap<>();

    private TextCoverage(MarkdownTheme theme) {
        for (FontFamilyDefinition family : DefaultFonts.bundledFamilies()) {
            families.put(family.name(), family);
        }
        for (FontFamilyDefinition family : theme.fontFamilies()) {
            families.put(family.name(), family);
        }
    }

    /**
     * Checks a populated document.
     *
     * @param roots the session's root nodes
     * @param theme the theme the session was built from (fonts and footer)
     * @return the diagnostics in the order their characters first appear; empty when nothing is lost
     */
    static List<MarkdownDiagnostic> check(List<DocumentNode> roots, MarkdownTheme theme) {
        TextCoverage coverage = new TextCoverage(theme);
        for (DocumentNode root : roots) {
            coverage.walk(root);
        }
        coverage.footer(theme.tokens().footer());
        List<MarkdownDiagnostic> result = new ArrayList<>(coverage.findings.size());
        for (Finding finding : coverage.findings.values()) {
            result.add(finding.toDiagnostic());
        }
        return List.copyOf(result);
    }

    // ---------------------------------------------------------------- walk

    private void walk(DocumentNode node) {
        if (node == null) {
            return;
        }
        if (node instanceof ParagraphNode paragraph) {
            DocumentTextStyle style = paragraph.textStyle();
            if (paragraph.inlineRuns() != null && !paragraph.inlineRuns().isEmpty()) {
                runs(paragraph.inlineRuns(), style);
            } else {
                text(paragraph.text(), style, null, false);
            }
        } else if (node instanceof ListNode list) {
            DocumentTextStyle style = list.textStyle();
            if (list.nestedItems().isEmpty()) {
                // A flat list draws its own marker before each item that has a row, as the engine
                // does: an item with no text under an invisible marker has none.
                for (String item : list.items()) {
                    if (!ListMarker.normalizeItemText(item, list.normalizeMarkers()).isBlank()
                            || list.marker().isVisible()) {
                        marker(list.marker(), style);
                    }
                    text(item, style, null, false);
                }
            }
            for (ListItem item : list.nestedItems()) {
                listItem(item, style, 0, list.normalizeMarkers());
            }
        } else if (node instanceof TableNode table) {
            for (List<DocumentTableCell> row : table.rows()) {
                for (DocumentTableCell cell : row) {
                    if (cell.hasComposedContent()) {
                        walk(cell.content());
                    } else {
                        DocumentTextStyle style = cellStyle(cell.style());
                        if (style == null) {
                            style = cellStyle(table.defaultCellStyle());
                        }
                        for (String line : cell.lines()) {
                            text(line, style, null, false);
                        }
                    }
                }
            }
            return; // a table's cells are its content; children() would visit them twice
        } else if (node instanceof PageReferenceNode reference) {
            text("0123456789", reference.textStyle(), null, false);
        } else if (node instanceof PageFieldNode field) {
            text("0123456789", field.textStyle(), null, false);
        }
        List<DocumentNode> children = node.children();
        if (children != null) {
            for (DocumentNode child : children) {
                walk(child);
            }
        }
    }

    private static DocumentTextStyle cellStyle(DocumentTableStyle style) {
        return style == null ? null : style.textStyle();
    }

    /**
     * Checks an item of a list with item records: its marker (the one the engine draws: the
     * item's own, or its depth's default), its text, its blocks and its sub-items. As the engine
     * lays the list out, an item that draws nothing (no runs, no blocks, no text and no visible
     * marker) has no row, and its sub-items take its depth.
     */
    private void listItem(ListItem item, DocumentTextStyle style, int depth, boolean normalizeMarkers) {
        ListMarker marker = item.marker() != null ? item.marker() : ListMarker.defaultForDepth(depth);
        String label = ListMarker.normalizeItemText(item.label(), normalizeMarkers);
        boolean row = item.isRich() || item.hasBlocks() || !label.isBlank() || marker.isVisible();
        if (row) {
            marker(marker, style);
        }
        if (item.isRich()) {
            runs(item.runs(), style);
        } else {
            text(item.label(), style, null, false);
        }
        for (DocumentNode block : item.blocks()) {
            walk(block);
        }
        for (ListItem child : item.children()) {
            listItem(child, style, row ? depth + 1 : depth, normalizeMarkers);
        }
    }

    /**
     * Checks the characters of a marker, in the list's style: a text marker's value, or the text
     * runs of a marker made of runs (its shape and image runs, a drawn bullet or checkbox, have no
     * characters).
     */
    private void marker(ListMarker marker, DocumentTextStyle style) {
        if (marker == null) {
            return;
        }
        if (marker.isRich()) {
            runs(marker.runs(), style);
        } else {
            text(marker.value(), style, null, false);
        }
    }

    /** Checks each run in its own style; excerpts come from the text of all the runs together. */
    private void runs(List<InlineRun> runs, DocumentTextStyle parent) {
        StringBuilder joined = new StringBuilder();
        for (InlineRun run : runs) {
            String text = runText(run);
            if (text != null) {
                joined.append(text);
            }
        }
        String context = joined.toString();
        int offset = 0;
        for (InlineRun run : runs) {
            String text = runText(run);
            if (text == null) {
                continue; // image, SVG and shape runs draw no characters
            }
            DocumentTextStyle style = run instanceof InlineTextRun textRun
                    ? textRun.textStyle() : ((InlineHighlightRun) run).textStyle();
            check(text, style, parent, false, context, offset);
            offset += text.length();
        }
    }

    private static String runText(InlineRun run) {
        if (run instanceof InlineTextRun textRun) {
            return textRun.text();
        }
        if (run instanceof InlineHighlightRun highlight) {
            return highlight.text();
        }
        return null;
    }

    private void footer(FooterTokens footer) {
        if (!footer.enabled()) {
            return;
        }
        for (String text : new String[] {footer.leftText(), footer.centerText(), footer.rightText()}) {
            // The composer sets no footer font; the engine draws the footer in Helvetica. The
            // placeholders ({page}, {pages}, {date}) and the digits and date that replace them
            // are all in Helvetica's encoding, so the text is checked as written.
            text(text, null, null, true);
        }
    }

    // ---------------------------------------------------------------- check

    /**
     * Checks one piece of text drawn in one style.
     *
     * @param footer footer text is drawn by another route: it does not remove control, private-use
     *               or unassigned characters but draws {@code '?'} for them like any other
     *               character the font lacks
     */
    private void text(String text, DocumentTextStyle style, DocumentTextStyle parent, boolean footer) {
        check(text, style, parent, footer, text, 0);
    }

    /**
     * Checks {@code text}, which starts at {@code offset} in {@code context}, the larger text an
     * excerpt is taken from.
     */
    private void check(String text, DocumentTextStyle style, DocumentTextStyle parent, boolean footer,
                       String context, int offset) {
        if (text == null || text.isEmpty()) {
            return;
        }
        Chain chain = chain(style, parent);
        Face face = chain == null ? null : chain.own;
        for (int i = 0; i < text.length(); ) {
            int cp = text.codePointAt(i);
            int at = i;
            i += Character.charCount(cp);
            if (cp == '\n' || cp == '\r') {
                continue;
            }
            if (footer && isDirectionOrJoinControl(cp)) {
                continue; // the footer drops these without drawing anything
            }
            if (!footer) {
                int type = Character.getType(cp);
                if (type == Character.FORMAT) {
                    continue; // invisible; removed, but a reader sees no difference
                }
                if (type == Character.CONTROL || type == Character.PRIVATE_USE
                        || type == Character.UNASSIGNED || type == Character.SURROGATE) {
                    record(cp, cp, null, context, offset + at);
                    continue;
                }
            }
            // the PDF backend draws footer text in its own family alone, without the chain
            if (face != null && !(footer ? face.canEncode(cp) : chain.canEncode(cp))) {
                record(List.of(cp, face.name), cp, face.name, context, offset + at);
            }
        }
    }

    /** Zero-width joiners and direction marks, embeddings, overrides and isolates. */
    private static boolean isDirectionOrJoinControl(int cp) {
        return (cp >= 0x200C && cp <= 0x200F) || (cp >= 0x202A && cp <= 0x202E)
                || (cp >= 0x2066 && cp <= 0x2069) || cp == 0x061C;
    }

    private void record(Object key, int cp, String font, String text, int at) {
        Finding finding = findings.get(key);
        if (finding == null) {
            findings.put(key, new Finding(cp, font, excerpt(text, at)));
        } else {
            finding.occurrences++;
        }
    }

    private static String excerpt(String text, int at) {
        int from = at;
        for (int n = 0; n < EXCERPT_SIDE && from > 0; n++) {
            from = text.offsetByCodePoints(from, -1);
        }
        int to = at;
        for (int n = 0; n <= EXCERPT_SIDE && to < text.length(); n++) {
            to = text.offsetByCodePoints(to, 1);
        }
        return text.substring(from, to).replace("\r\n", " ").replace('\n', ' ').replace('\r', ' ').strip();
    }

    // ---------------------------------------------------------------- fonts

    /**
     * The faces the engine may draw a style in: its family's own face, then the same face of each
     * family in that family's fallback chain; {@code null} when the family cannot be known.
     */
    private Chain chain(DocumentTextStyle style, DocumentTextStyle parent) {
        // a styled run is drawn in its own style as a whole, not merged with its paragraph's
        DocumentTextStyle effective = style != null ? style : parent;
        FontName requested = effective == null ? null : effective.fontName();
        DocumentTextDecoration decoration = effective == null
                ? DocumentTextDecoration.DEFAULT : effective.decoration();
        FontFamilyDefinition family = families.get(FontLibrary.resolveFamily(requested));
        if (family == null) {
            return null; // an unknown family fails the render itself, with the engine's error
        }
        String key = family.name().name() + '/' + variant(decoration);
        Chain chain = chains.get(key);
        if (chain == null) {
            List<FontFamilyDefinition> fallbacks = new ArrayList<>();
            for (FontName name : family.fallbacks()) {
                FontFamilyDefinition fallback = families.get(FontLibrary.resolveFamily(name));
                if (fallback != null) {
                    fallbacks.add(fallback);
                }
            }
            chain = new Chain(face(family, decoration), fallbacks, decoration);
            chains.put(key, chain);
        }
        return chain;
    }

    /** One face of a family, opened once; {@code null} when it cannot be opened. */
    private Face face(FontFamilyDefinition family, DocumentTextDecoration decoration) {
        String key = family.name().name() + '/' + variant(decoration);
        if (faces.containsKey(key)) {
            return faces.get(key);
        }
        Face face = open(family, decoration);
        faces.put(key, face);
        return face;
    }

    private Face open(FontFamilyDefinition family, DocumentTextDecoration decoration) {
        try {
            if (family.standard14Family().isPresent()) {
                FontFamilyDefinition.Standard14Family faces = family.standard14Family().get();
                String face = switch (variant(decoration)) {
                    case BOLD -> faces.bold();
                    case ITALIC -> faces.italic();
                    case BOLD_ITALIC -> faces.boldItalic();
                    default -> faces.regular();
                };
                Standard14Fonts.FontName standard = standard14(face);
                return standard == null ? null : new Face(new PDType1Font(standard));
            }
            if (family.fontSourceSet().isPresent()) {
                FontFamilyDefinition.FontSourceSet sources = family.fontSourceSet().get();
                FontFamilyDefinition.FontBinarySource source = switch (variant(decoration)) {
                    case BOLD -> sources.bold();
                    case ITALIC -> sources.italic();
                    case BOLD_ITALIC -> sources.boldItalic();
                    default -> sources.regular();
                };
                return new Face(FontCmaps.SHARED.get(source));
            }
        } catch (IOException | RuntimeException cannotOpen) {
            // A font the check cannot open (a missing font artifact, say) fails the render
            // itself with the engine's own error; the check skips it rather than guess.
        }
        return null;
    }

    private static Standard14Fonts.FontName standard14(String face) {
        try {
            return Standard14Fonts.FontName.valueOf(face);
        } catch (IllegalArgumentException notAConstant) {
            return Standard14Fonts.getMappedFontName(face);
        }
    }

    /** Underline and strikethrough are drawn over the regular face. */
    private static DocumentTextDecoration variant(DocumentTextDecoration decoration) {
        return switch (decoration) {
            case BOLD, ITALIC, BOLD_ITALIC -> decoration;
            default -> DocumentTextDecoration.DEFAULT;
        };
    }

    /**
     * A family's own face and the families of its fallback chain, in order. A fallback's face is
     * opened only when the own face first misses a character, so a text its own font draws opens
     * no other font; a face that cannot be opened draws nothing. When the own face cannot be
     * opened, nothing is checked.
     */
    private final class Chain {
        private final Face own;
        private final List<FontFamilyDefinition> fallbacks;
        private final DocumentTextDecoration decoration;

        Chain(Face own, List<FontFamilyDefinition> fallbacks, DocumentTextDecoration decoration) {
            this.own = own;
            this.fallbacks = fallbacks;
            this.decoration = decoration;
        }

        /** Whether the own face, or else the same face of a family in the chain, can encode it. */
        boolean canEncode(int cp) {
            if (own.canEncode(cp)) {
                return true;
            }
            for (FontFamilyDefinition fallback : fallbacks) {
                Face face = face(fallback, decoration);
                if (face != null && face.canEncode(cp)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * One opened font face: a standard 14 font, with the answers it has given so far, or a
     * registered font's character map.
     */
    private static final class Face {
        private final PDFont font;
        private final Cmap cmap;
        private final String name;
        private final Map<Integer, Boolean> encodable = new HashMap<>();

        Face(PDFont font) {
            this.font = font;
            this.cmap = null;
            this.name = String.valueOf(font.getName());
        }

        Face(Cmap cmap) {
            this.font = null;
            this.cmap = cmap;
            this.name = cmap.name();
        }

        boolean canEncode(int cp) {
            if (cmap != null) {
                return cmap.canEncode(cp); // a map lookup already: nothing to remember
            }
            return encodable.computeIfAbsent(cp, this::tryEncode);
        }

        private boolean tryEncode(int cp) {
            try {
                font.encode(Character.toString(cp));
                return true;
            } catch (IOException | IllegalArgumentException noGlyph) {
                return false;
            }
        }
    }

    /**
     * What the check keeps of a registered font file: the name the PDF gives the font and the
     * Unicode character map its glyphs are chosen by. A {@link PDType0Font} loaded from the file
     * encodes a character exactly when this map gives it a glyph other than 0 (the PDFBox 3
     * {@code PDCIDFontType2.encode} of an embedded font with the {@code Identity-H} encoding,
     * which is how {@link PDType0Font#load} makes it); the map is read in full when the font is
     * parsed and never written again, so threads share it.
     *
     * @param name   the font's name, without the subset prefix a saved document adds
     * @param lookup the character map, not {@code null}
     */
    record Cmap(String name, CmapLookup lookup) {

        boolean canEncode(int cp) {
            return lookup.getGlyphId(cp) != 0;
        }
    }

    /**
     * The {@link Cmap}s of the font files the check has opened, shared by every check in the
     * process: a font file is parsed once, not once per document.
     *
     * <p>An access-order LRU of {@value #MAX_ENTRIES} entries, keyed by
     * {@link FontFamilyDefinition.FontBinarySource#description()}, as the engine's
     * {@code PdfFontLoader} keys the font programs it parses and keeps, with the same bound. A
     * source is expected to keep its content for as long as it keeps its description, which the
     * engine expects too: a file rewritten in place is answered for as it was first read. Two
     * different fonts under one description (a user's own source can give any description) are
     * one entry here, as they are one in the engine; the two caches are separate, with their own
     * evictions, so the check usually, not always, answers for the font the engine draws with.</p>
     *
     * <p>A font is parsed outside the cache's lock, so a slow source never holds up checks of
     * other fonts; two threads missing the same font at once may both parse it, and the first
     * to finish is kept. A font that cannot be opened is not kept: the next check tries again.</p>
     */
    static final class FontCmaps {

        /** The bound of the engine's cache of parsed font programs. */
        static final int MAX_ENTRIES = 32;

        /** The cache every check uses. */
        static final FontCmaps SHARED = new FontCmaps(MAX_ENTRIES);

        private final Map<String, Cmap> entries;
        private final AtomicInteger parses = new AtomicInteger();

        FontCmaps(int maxEntries) {
            this.entries = new LinkedHashMap<>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Cmap> eldest) {
                    return size() > maxEntries;
                }
            };
        }

        /**
         * The source's entry, parsed on the first request and after an eviction.
         *
         * @throws IOException when the font cannot be read or loaded for a PDF; nothing is kept
         */
        Cmap get(FontFamilyDefinition.FontBinarySource source) throws IOException {
            String key = source.description();
            synchronized (entries) {
                Cmap known = entries.get(key);
                if (known != null) {
                    return known;
                }
            }
            Cmap parsed = parse(source);
            synchronized (entries) {
                Cmap raced = entries.get(key);
                if (raced != null) {
                    return raced;
                }
                entries.put(key, parsed);
                return parsed;
            }
        }

        /**
         * Reads the font the way the check always has, loading it as a {@link PDType0Font} into a
         * document that is never saved, so a font PDFBox would not embed (no Unicode character
         * map, embedding forbidden, a damaged file) fails here as it did; then keeps only its name
         * and character map.
         */
        private Cmap parse(FontFamilyDefinition.FontBinarySource source) throws IOException {
            parses.incrementAndGet();
            try (InputStream in = source.openStream();
                 PDDocument scratch = new PDDocument()) {
                TrueTypeFont ttf = new TTFParser().parse(RandomAccessReadBuffer.createBufferFromStream(in));
                try {
                    PDType0Font font = PDType0Font.load(scratch, ttf, true);
                    // the character map PDType0Font encodes with (PDCIDFontType2 asks for the same)
                    return new Cmap(String.valueOf(font.getName()), ttf.getUnicodeCmapLookup(false));
                } finally {
                    ttf.close();
                }
            }
        }

        /** How many times a font file has been parsed, whether or not it could be opened. */
        int parses() {
            return parses.get();
        }

        int size() {
            synchronized (entries) {
                return entries.size();
            }
        }

        boolean contains(String description) {
            synchronized (entries) {
                return entries.containsKey(description);
            }
        }
    }

    /** Every occurrence of one lost character (in one face, for a missing glyph). */
    private static final class Finding {
        private final int codePoint;
        private final String font;
        private final String excerpt;
        private int occurrences = 1;

        Finding(int codePoint, String font, String excerpt) {
            this.codePoint = codePoint;
            this.font = font;
            this.excerpt = excerpt;
        }

        MarkdownDiagnostic toDiagnostic() {
            return font == null
                    ? new RemovedCharacter(codePoint, occurrences, excerpt)
                    : new MissingGlyph(codePoint, font, occurrences, excerpt);
        }
    }
}
