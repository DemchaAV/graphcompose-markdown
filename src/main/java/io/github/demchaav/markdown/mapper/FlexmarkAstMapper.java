package io.github.demchaav.markdown.mapper;

import com.vladsch.flexmark.ast.*;
import com.vladsch.flexmark.ext.emoji.Emoji;
import com.vladsch.flexmark.ext.footnotes.Footnote;
import com.vladsch.flexmark.ext.footnotes.FootnoteBlock;
import com.vladsch.flexmark.ext.gfm.strikethrough.Strikethrough;
import com.vladsch.flexmark.ext.gfm.tasklist.TaskListItem;
import com.vladsch.flexmark.ext.typographic.TypographicQuotes;
import com.vladsch.flexmark.ext.typographic.TypographicSmarts;
import com.vladsch.flexmark.ext.tables.*;
import com.vladsch.flexmark.ext.yaml.front.matter.AbstractYamlFrontMatterVisitor;
import com.vladsch.flexmark.ext.yaml.front.matter.YamlFrontMatterBlock;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.sequence.BasedSequence;
import com.vladsch.flexmark.util.sequence.Escaping;
import com.vladsch.flexmark.util.sequence.Html5Entities;
import io.github.demchaav.markdown.model.*;
import io.github.demchaav.markdown.model.inline.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Maps a Flexmark AST into the library's independent {@link MarkdownDocument}
 * model.
 *
 * <p>This is the boundary that keeps the rest of the library free of Flexmark
 * types: everything downstream operates on the semantic model only. Unsupported
 * block types (raw HTML blocks, tables before the table extension lands) are
 * skipped rather than rendered verbatim.</p>
 */
public final class FlexmarkAstMapper {

    // Footnote label -> number, assigned by first-reference order, scoped to the current
    // mapping call. Flexmark does not populate footnote ordinals at parse time, and the
    // CustomBlockParser may map the document in several segments, so we number footnotes
    // ourselves over the whole document and resolve references by label (not node identity).
    private final ThreadLocal<Map<String, Integer>> footnoteNumbers =
            ThreadLocal.withInitial(Map::of);

    private static TableRow firstRow(Node section) {
        for (Node child = section.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof TableRow row) {
                return row;
            }
        }
        return null;
    }

    private static ColumnAlignment alignmentOf(TableCell cell) {
        TableCell.Alignment alignment = cell.getAlignment();
        if (alignment == null) {
            return ColumnAlignment.NONE;
        }
        switch (alignment) {
            case LEFT:
                return ColumnAlignment.LEFT;
            case CENTER:
                return ColumnAlignment.CENTER;
            case RIGHT:
                return ColumnAlignment.RIGHT;
            default:
                return ColumnAlignment.NONE;
        }
    }

    private static int clampLevel(int level) {
        return Math.max(1, Math.min(6, level));
    }

    private static String firstToken(BasedSequence info) {
        if (info == null || info.isNull()) {
            return "";
        }
        String value = info.unescape().trim();
        int space = value.indexOf(' ');
        return space < 0 ? value : value.substring(0, space);
    }

    private static String titleOrNull(BasedSequence title) {
        if (title == null || title.isNull() || title.isBlank()) {
            return null;
        }
        return title.unescape();
    }

    private static final Pattern ALERT_MARKER =
            Pattern.compile("^\\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)]\\s*$", Pattern.CASE_INSENSITIVE);

    /** The alert type if the blockquote's first line is a GitHub alert marker, else {@code null}. */
    private static AlertType alertType(BlockQuote quote) {
        Node first = quote.getFirstChild();
        if (!(first instanceof Paragraph)) {
            return null;
        }
        // The marker must be alone on the first line (GitHub requires it).
        String firstLine = first.getChars().toString().split("\n", 2)[0].strip();
        Matcher matcher = ALERT_MARKER.matcher(firstLine);
        return matcher.matches() ? AlertType.valueOf(matcher.group(1).toUpperCase(Locale.ROOT)) : null;
    }

    /** Drops the alert marker line from the first paragraph of the already-mapped content. */
    private static List<MarkdownNode> stripAlertMarker(List<MarkdownNode> content) {
        if (content.isEmpty() || !(content.get(0) instanceof ParagraphNode first)) {
            return content;
        }
        List<InlineNode> inlines = first.content();
        int breakAt = -1;
        for (int i = 0; i < inlines.size(); i++) {
            if (inlines.get(i) instanceof LineBreakRun) {
                breakAt = i;
                break;
            }
        }
        List<MarkdownNode> body = new ArrayList<>(content);
        if (breakAt < 0) {
            body.remove(0); // the first paragraph was only the marker line
        } else {
            body.set(0, new ParagraphNode(new ArrayList<>(inlines.subList(breakAt + 1, inlines.size()))));
        }
        return body;
    }

    private static String normalizeCodeText(String code) {
        // Normalise CRLF/CR (Windows-authored Markdown keeps interior \r in the fenced
        // content) to LF so the renderer's per-line split never leaves a stray carriage
        // return, then drop the single trailing newline the parser includes.
        String normalized = code.replace("\r\n", "\n").replace('\r', '\n');
        if (normalized.endsWith("\n")) {
            return normalized.substring(0, normalized.length() - 1);
        }
        return normalized;
    }

    /** Decodes a typographic mark carried as an HTML entity; {@code null} (hand-built node) → empty. */
    private static String decodeTypographic(String entity) {
        return entity == null ? "" : decodeEntity(entity);
    }

    /**
     * The character an HTML entity stands for. A named entity is looked up in flexmark's HTML5
     * table, the one its own HTML renderer and the autolink step use, so every name HTML5 knows
     * is decoded ({@code &euro;} is {@code €}, {@code &fjlig;} the two letters {@code fj}); an
     * unknown name stays as typed, as on GitHub. A numeric entity is decoded here: flexmark's
     * table reads {@code &#0;} and an out-of-range number differently.
     */
    private static String decodeEntity(String entity) {
        if (!entity.startsWith("&") || !entity.endsWith(";") || entity.length() < 3) {
            return entity;
        }
        String body = entity.substring(1, entity.length() - 1);
        try {
            if (body.startsWith("#x") || body.startsWith("#X")) {
                return new String(Character.toChars(Integer.parseInt(body.substring(2), 16)));
            }
            if (body.startsWith("#")) {
                return new String(Character.toChars(Integer.parseInt(body.substring(1))));
            }
        } catch (IllegalArgumentException ignored) {
            return entity;
        }
        // Flexmark's table gives &Tab; as an empty string (its value is missing there), which
        // would join the words around it; a tab is what HTML5 means, and the text turns it into
        // a space. &NewLine; is a line feed, which HTML text shows as a space: so does ours.
        String decoded = entity.equals("&Tab;") ? "\t" : Html5Entities.entityToString(entity);
        return decoded.replace('\n', ' ');
    }

    /**
     * Maps a Flexmark document node into a {@link MarkdownDocument}.
     *
     * @param document the Flexmark document (root) node
     * @return the mapped semantic document
     */
    public MarkdownDocument map(com.vladsch.flexmark.util.ast.Document document) {
        Map<String, Integer> numbers = numberFootnotes(document);
        List<MarkdownNode> blocks = new ArrayList<>(mapSegment(document, numbers));
        List<FootnoteDefinitionNode> footnotes = footnoteDefinitions(document, numbers);
        if (!footnotes.isEmpty()) {
            blocks.add(new FootnotesNode(footnotes));
        }
        return new MarkdownDocument(blocks);
    }

    /**
     * Maps the blocks of one parsed segment, resolving footnote references against the
     * given label→number map. Does not collect footnote definitions (the caller appends a
     * single document-wide {@link FootnotesNode}).
     *
     * @param document        the parsed (sub)document
     * @param footnoteNumbers the document-wide footnote label→number map
     * @return the mapped blocks
     */
    public List<MarkdownNode> mapSegment(com.vladsch.flexmark.util.ast.Document document,
                                         Map<String, Integer> footnoteNumbers) {
        this.footnoteNumbers.set(footnoteNumbers);
        try {
            return mapBlocks(document);
        } finally {
            this.footnoteNumbers.remove();
        }
    }

    /**
     * Numbers every referenced footnote in a document by the order its first reference
     * appears. Computed over the whole document so segmented mapping stays consistent. A note
     * referenced only inside an image's alt text is numbered after all the others.
     *
     * @param document the full parsed document
     * @return a footnote label→number map
     */
    public Map<String, Integer> numberFootnotes(com.vladsch.flexmark.util.ast.Document document) {
        Map<String, Integer> numbers = new LinkedHashMap<>();
        int[] next = {1};
        assignFootnoteNumbers(document, numbers, next, false);
        // A [^label] inside an image's alt text is literal text there (plainAlt), so it cites
        // nothing; a note cited only there is still kept, numbered after every note the text
        // cites, so no real number moves and no definition's text is lost.
        assignFootnoteNumbers(document, numbers, next, true);
        return numbers;
    }

    /**
     * Collects the footnote definitions of a document, numbered via the given map.
     *
     * <p>A definition is found at any depth: at the top level, in a quote, in a list item or
     * inside another definition. Only a label the map numbers is collected, and only its first
     * definition in source order, as GitHub shows it; a later definition of the same label is
     * left out. A definition's own blocks leave out any definition nested
     * in it, which is collected on its own.</p>
     *
     * @param document the parsed document (or one parsed segment of it)
     * @param numbers  the footnote label→number map
     * @return the definitions, ordered by number
     */
    public List<FootnoteDefinitionNode> footnoteDefinitions(com.vladsch.flexmark.util.ast.Document document,
                                                            Map<String, Integer> numbers) {
        if (numbers.isEmpty()) {
            return new ArrayList<>();
        }
        this.footnoteNumbers.set(numbers);
        try {
            List<FootnoteDefinitionNode> definitions = new ArrayList<>();
            collectDefinitions(document, numbers, new HashSet<>(), definitions);
            definitions.sort(Comparator.comparingInt(FootnoteDefinitionNode::number));
            return definitions;
        } finally {
            this.footnoteNumbers.remove();
        }
    }

    /** Pre-order: a definition before those nested in it, so source order, first one kept. */
    private void collectDefinitions(Node parent, Map<String, Integer> numbers, Set<String> taken,
                                    List<FootnoteDefinitionNode> definitions) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof FootnoteBlock block) {
                String label = footnoteLabel(block.getText());
                Integer number = numbers.get(label);
                if (number != null && taken.add(label)) {
                    definitions.add(new FootnoteDefinitionNode(number, mapBlocks(block)));
                }
            }
            collectDefinitions(child, numbers, taken, definitions);
        }
    }

    private void assignFootnoteNumbers(Node node, Map<String, Integer> numbers, int[] next,
                                       boolean intoAltTexts) {
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof Footnote footnote && footnote.getFootnoteBlock() != null) {
                // Only a DEFINED [^label] gets a number; an undefined one renders as literal text
                // (below), so numbering it would leave a dangling superscript and a gap in the run.
                String label = footnoteLabel(footnote.getText());
                if (!label.isEmpty() && !numbers.containsKey(label)) {
                    numbers.put(label, next[0]++);
                }
            }
            if (!intoAltTexts && (child instanceof Image || child instanceof ImageRef)) {
                continue;
            }
            assignFootnoteNumbers(child, numbers, next, intoAltTexts);
        }
    }

    private static String footnoteLabel(BasedSequence text) {
        return text == null ? "" : text.toString().trim();
    }

    private List<MarkdownNode> mapBlocks(Node parent) {
        List<MarkdownNode> result = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            MarkdownNode mapped = mapBlock(child);
            if (mapped != null) {
                result.add(mapped);
            }
        }
        return result;
    }

    private MarkdownNode mapBlock(Node node) {
        if (node instanceof Heading heading) {
            return new HeadingNode(clampLevel(heading.getLevel()), mapInlines(heading));
        }
        if (node instanceof Paragraph paragraph) {
            return mapParagraph(paragraph);
        }
        if (node instanceof BulletList bulletList) {
            return mapList(bulletList, false, 1);
        }
        if (node instanceof OrderedList orderedList) {
            return mapList(orderedList, true, orderedList.getStartNumber());
        }
        if (node instanceof FencedCodeBlock fenced) {
            return new CodeBlockNode(firstToken(fenced.getInfo()), normalizeCodeText(fenced.getContentChars().toString()));
        }
        if (node instanceof IndentedCodeBlock indented) {
            return new CodeBlockNode("", normalizeCodeText(indented.getContentChars().toString()));
        }
        if (node instanceof BlockQuote quote) {
            AlertType alert = alertType(quote);
            List<MarkdownNode> content = mapBlocks(quote);
            return alert != null ? new AlertNode(alert, stripAlertMarker(content)) : new QuoteNode(content);
        }
        if (node instanceof ThematicBreak) {
            return new ThematicBreakNode();
        }
        if (node instanceof TableBlock table) {
            return mapTable(table);
        }
        if (node instanceof YamlFrontMatterBlock) {
            AbstractYamlFrontMatterVisitor visitor = new AbstractYamlFrontMatterVisitor();
            visitor.visit(node);
            // Its values are shown as text (title, subtitle, author, date): a tab parts words there too.
            Map<String, List<String>> values = new LinkedHashMap<>();
            visitor.getData().forEach((key, list) ->
                    values.put(key, list.stream().map(FlexmarkAstMapper::spaceForTab).toList()));
            return new FrontMatterNode(values);
        }
        if (node instanceof FootnoteBlock) {
            return null; // definitions are collected and rendered as a Notes section at the end
        }
        if (node instanceof Reference) {
            return null; // a `[ref]: url` link-reference definition is invisible output, not content
        }
        // Unmodelled block (raw HTML block, HTML comment, …): preserve the source text so
        // it is surfaced rather than silently lost (strict mode rejects it; see the composer).
        String raw = node.getChars().toString();
        return raw.isBlank() ? null : new UnsupportedBlockNode(node.getNodeName(), raw);
    }

    private MarkdownNode mapTable(TableBlock table) {
        List<ColumnAlignment> alignments = new ArrayList<>();
        List<TableCellNode> header = new ArrayList<>();
        List<List<TableCellNode>> bodyRows = new ArrayList<>();

        for (Node section = table.getFirstChild(); section != null; section = section.getNext()) {
            if (section instanceof TableHead head) {
                TableRow headerRow = firstRow(head);
                if (headerRow != null) {
                    for (Node cell = headerRow.getFirstChild(); cell != null; cell = cell.getNext()) {
                        if (cell instanceof TableCell tableCell) {
                            header.add(new TableCellNode(mapInlines(tableCell)));
                            alignments.add(alignmentOf(tableCell));
                        }
                    }
                }
            } else if (section instanceof TableBody body) {
                for (Node row = body.getFirstChild(); row != null; row = row.getNext()) {
                    if (row instanceof TableRow tableRow) {
                        bodyRows.add(mapRow(tableRow));
                    }
                }
            }
        }

        // A GFM table is only valid with a header (which defines the columns). Rather than
        // dropping a header-less table to null — which would silently swallow its whole body,
        // invisible even to strict mode — surface its source like any other unmodelled block.
        if (alignments.isEmpty()) {
            return new UnsupportedBlockNode(table.getNodeName(), table.getChars().toString());
        }
        return new TableNode(alignments, header, bodyRows);
    }

    private List<TableCellNode> mapRow(TableRow row) {
        List<TableCellNode> cells = new ArrayList<>();
        for (Node cell = row.getFirstChild(); cell != null; cell = cell.getNext()) {
            if (cell instanceof TableCell tableCell) {
                cells.add(new TableCellNode(mapInlines(tableCell)));
            }
        }
        return cells;
    }

    private MarkdownNode mapParagraph(Paragraph paragraph) {
        // CommonMark wraps a standalone image in a paragraph; promote it to a
        // block image so a theme can render it as a figure rather than text.
        Node first = paragraph.getFirstChild();
        if (first instanceof Image image && first.getNext() == null) {
            return new ImageNode(image.getUrl().toString(), plainAlt(image), titleOrNull(image.getTitle()));
        }
        // A standalone [TOC] / [[_TOC_]] line is a table-of-contents marker (an undefined
        // reference otherwise rendered as literal text); the renderer expands it from the headings.
        if (isTocMarker(paragraph)) {
            return new TocNode();
        }
        return new ParagraphNode(mapInlines(paragraph));
    }

    /** Whether a paragraph's whole text is a TOC marker ({@code [TOC]} or {@code [[_TOC_]]}, any case). */
    private static boolean isTocMarker(Paragraph paragraph) {
        String text = paragraph.getChars().toString().strip().toLowerCase(java.util.Locale.ROOT);
        return text.equals("[toc]") || text.equals("[[_toc_]]");
    }

    private ListNode mapList(Node list, boolean ordered, int startNumber) {
        List<ListItemNode> items = new ArrayList<>();
        for (Node child = list.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof ListItem item) {
                Boolean checked = item instanceof TaskListItem task ? task.isItemDoneMarker() : null;
                items.add(new ListItemNode(mapBlocks(item), checked));
            }
        }
        boolean loose = list instanceof ListBlock block && block.isLoose();
        return new ListNode(ordered, startNumber, items, loose);
    }

    private List<InlineNode> mapInlines(Node parent) {
        List<InlineNode> result = new ArrayList<>();
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof TextBase) {
                // A transparent wrapper Flexmark inserts (e.g. for autolinking) — flatten it,
                // so the Link/Text nodes inside are mapped rather than swallowed whole.
                result.addAll(mapInlines(child));
            } else if (child instanceof TypographicQuotes quotes) {
                // Smart punctuation (opt-in): curly quote marks around the mapped inner
                // inlines. Flexmark carries the marks as HTML entity names; reuse the decoder.
                // Null marks (possible on hand-built nodes fed via render(Document)) emit nothing.
                result.add(new TextRun(decodeTypographic(quotes.getTypographicOpening())));
                result.addAll(mapInlines(quotes));
                result.add(new TextRun(decodeTypographic(quotes.getTypographicClosing())));
            } else {
                InlineNode mapped = mapInline(child);
                if (mapped != null) {
                    result.add(mapped);
                }
            }
        }
        return result;
    }

    private InlineNode mapInline(Node node) {
        if (node instanceof Text text) {
            return new TextRun(spaceForTab(text.getChars().unescape()));
        }
        if (node instanceof StrongEmphasis strong) {
            return new StrongRun(mapInlines(strong));
        }
        if (node instanceof Emphasis emphasis) {
            return new EmphasisRun(mapInlines(emphasis));
        }
        if (node instanceof Strikethrough strikethrough) {
            return new StrikethroughRun(mapInlines(strikethrough));
        }
        if (node instanceof Code code) {
            return new CodeRun(spaceForTab(code.getText().toString()));
        }
        if (node instanceof Link link) {
            return new LinkRun(link.getUrl().toString(), titleOrNull(link.getTitle()), mapInlines(link));
        }
        if (node instanceof AutoLink autoLink) {
            String url = autolinkAddress(autoLink, autoLink.getUrl());
            return new LinkRun(autolinkTarget(autoLink, url), null, List.of(new TextRun(url)));
        }
        if (node instanceof MailLink mailLink) {
            String email = autolinkAddress(mailLink, mailLink.getText());
            return new LinkRun("mailto:" + email, null, List.of(new TextRun(email)));
        }
        if (node instanceof Image image) {
            return new ImageRun(image.getUrl().toString(), plainAlt(image), titleOrNull(image.getTitle()));
        }
        if (node instanceof SoftLineBreak) {
            return new LineBreakRun(false);
        }
        if (node instanceof HardLineBreak) {
            return new LineBreakRun(true);
        }
        if (node instanceof Footnote footnote) {
            Integer number = footnoteNumbers.get().get(footnoteLabel(footnote.getText()));
            // An undefined [^label] was never numbered; render its literal source (CommonMark keeps
            // the brackets) as plain text rather than a dangling superscript with no note to reach.
            return number != null ? new FootnoteRefRun(number) : new TextRun(spaceForTab(literalSource(footnote)));
        }
        if (node instanceof Emoji emoji) {
            return new EmojiRun(emoji.getText().toString());
        }
        if (node instanceof LinkRef linkRef) {
            // A DEFINED reference link ([text][ref] / [ref][] / [ref] with a matching
            // `[ref]: url` definition) stays a LinkRef in the Flexmark AST — only inline
            // links become Link nodes — so resolve the definition here and emit a real link.
            Reference def = linkRef.getReferenceNode(linkRef.getDocument());
            if (def != null) {
                return new LinkRun(def.getUrl().toString(), titleOrNull(def.getTitle()), mapInlines(linkRef));
            }
            // An UNDEFINED reference link (e.g. [TODO], [text][missing]) renders as its literal
            // source in CommonMark — brackets and all. Surface it as plain text, not
            // "unsupported" content, so strict mode does not reject ordinary bracketed text.
            return new TextRun(spaceForTab(literalSource(linkRef)));
        }
        if (node instanceof ImageRef imageRef) {
            // Same as LinkRef: a defined reference image (![alt][ref]) is left as an ImageRef;
            // resolve the definition to a real inline image, else fall back to literal source.
            Reference def = imageRef.getReferenceNode(imageRef.getDocument());
            if (def != null) {
                return new ImageRun(def.getUrl().toString(), plainAlt(imageRef), titleOrNull(def.getTitle()));
            }
            return new TextRun(spaceForTab(literalSource(imageRef)));
        }
        if (node instanceof HtmlEntity entity) {
            return new TextRun(spaceForTab(decodeEntity(entity.getChars().toString())));
        }
        if (node instanceof TypographicSmarts smarts) {
            // Smart punctuation (opt-in): -- / --- / ... as en/em-dash and ellipsis. Flexmark
            // carries the replacement as an HTML entity name; reuse the decoder.
            return new TextRun(decodeTypographic(smarts.getTypographicText()));
        }
        if (node instanceof HtmlInline inline) {
            String raw = inline.getChars().toString();
            String html = raw.trim().toLowerCase(java.util.Locale.ROOT);
            if (html.equals("<br>") || html.equals("<br/>") || html.equals("<br />")) {
                return new LineBreakRun(true);
            }
            return new UnsupportedInlineRun(raw); // surface other inline HTML, don't drop it
        }
        // Unmodelled inline: keep the source so it is surfaced rather than silently lost.
        String raw = node.getChars().toString();
        return raw.isBlank() ? null : new UnsupportedInlineRun(raw);
    }

    /**
     * The target of an autolink. A bare {@code www.} address (GFM's extended www autolink, found
     * in the text without {@code <...>} around it) comes without a scheme, and a target without
     * one leads nowhere in a PDF or a DOCX, so it links to {@code http://} followed by the
     * address, as GFM does; the visible text stays as typed. A {@code <...>} autolink and a bare
     * URL carry their own scheme and keep their target. The address is tested for {@code www.},
     * not for a missing scheme: {@code www.example.com:8080} reads as one.
     */
    private static String autolinkTarget(AutoLink autoLink, String url) {
        return autoLink.getOpeningMarker().isEmpty() && url.startsWith("www.") ? "http://" + url : url;
    }

    /**
     * The address of an autolink as the reader sees it. The library's parser moves an HTML entity
     * that stands inside a bare address under the link node, beside the address's text pieces;
     * the address is then those pieces with each entity decoded as the parser's scanner read it
     * (flexmark's full entity table), so the link leads where the scanner found it. A link
     * without an entity child (every link flexmark's own autolink extension builds, and every
     * {@code <...>} autolink) keeps its address as typed.
     */
    private static String autolinkAddress(Node link, BasedSequence typed) {
        boolean entity = false;
        StringBuilder address = new StringBuilder();
        for (Node child = link.getFirstChild(); child != null; child = child.getNext()) {
            entity |= child instanceof HtmlEntity;
            address.append(child instanceof HtmlEntity ? Escaping.unescapeString(child.getChars()) : child.getChars());
        }
        return entity ? address.toString() : typed.toString();
    }

    /**
     * The source of an undefined reference ({@code [text]}, {@code [text][missing]},
     * {@code ![alt][missing]}, an undefined {@code [^label]}) as the reader sees it: as typed,
     * brackets and all, with each HTML entity flexmark found inside the brackets decoded, so
     * {@code [&euro;]} reads {@code [€]}, as on GitHub. Only the entities flexmark parsed as
     * nodes are decoded; everything else, a code span included, stays as typed.
     * The label of {@code [text][label]} has no nodes, so an entity there stays as typed
     * ({@code [a][&euro;]}), where GitHub decodes it.
     */
    private static String literalSource(Node reference) {
        StringBuilder out = new StringBuilder();
        int from = reference.getStartOffset();
        for (Node entity : reference.getDescendants()) {
            if (entity instanceof HtmlEntity) {
                out.append(reference.getChars().subSequence(from - reference.getStartOffset(),
                        entity.getStartOffset() - reference.getStartOffset()));
                out.append(decodeEntity(entity.getChars().toString()));
                from = entity.getEndOffset();
            }
        }
        out.append(reference.getChars().subSequence(from - reference.getStartOffset(), reference.getTextLength()));
        return out.toString();
    }

    /**
     * The alt text of an image ({@code ![alt](src)} or a defined {@code ![alt][ref]}) as plain
     * text: what Markdown makes of the alt, without its formatting. Flexmark has already parsed
     * the alt as the image's inline children, in the document's own context, so a reference
     * resolves as it does in the text and nothing is parsed twice.
     *
     * <p>Emphasis, strikethrough and links give their text; a code span its code; escapes and
     * entities their character; a line break a space; an image inside the alt its own alt text,
     * never a second picture; a tab a space; an emoji shortcode stays {@code :shortcode:}, as
     * in a heading's plain text (only an emoji picture of the theme's resolver is described by
     * the emoji character); a footnote reference and an undefined reference stay their literal
     * source (a note cited only in an alt is numbered after every cited note, see
     * {@code numberFootnotes}); other inline HTML stays as written.</p>
     */
    private static String plainAlt(Node image) {
        StringBuilder out = new StringBuilder();
        appendPlainAlt(image, out);
        return spaceForTab(out.toString());
    }

    /**
     * Text with each tab replaced by one space. A tab inside text parts two words as a space
     * does, but neither output draws it: the PDF and the DOCX drop the character and join the
     * words. One space for each tab keeps a run of tabs as wide as the same run of spaces typed
     * in the source. Inline code follows the same rule (a code span is one line, so a tab there
     * only parts words); a code block keeps its tabs and expands them itself.
     */
    private static String spaceForTab(String text) {
        return text.replace('\t', ' ');
    }

    private static void appendPlainAlt(Node parent, StringBuilder out) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof Text text) {
                out.append(text.getChars().unescape());
            } else if (child instanceof Code code) {
                out.append(code.getText());
            } else if (child instanceof SoftLineBreak || child instanceof HardLineBreak) {
                out.append(' ');
            } else if (child instanceof AutoLink autoLink) {
                out.append(autolinkAddress(autoLink, autoLink.getUrl()));
            } else if (child instanceof MailLink mailLink) {
                out.append(autolinkAddress(mailLink, mailLink.getText()));
            } else if (child instanceof Emoji emoji) {
                out.append(':').append(emoji.getText()).append(':');
            } else if (child instanceof HtmlEntity entity) {
                out.append(decodeEntity(entity.getChars().toString()));
            } else if (child instanceof TypographicSmarts smarts) {
                out.append(decodeTypographic(smarts.getTypographicText()));
            } else if (child instanceof TypographicQuotes quotes) {
                out.append(decodeTypographic(quotes.getTypographicOpening()));
                appendPlainAlt(quotes, out);
                out.append(decodeTypographic(quotes.getTypographicClosing()));
            } else if (child instanceof Footnote
                    || child instanceof LinkRef linkRef && linkRef.getReferenceNode(linkRef.getDocument()) == null
                    || child instanceof ImageRef imageRef && imageRef.getReferenceNode(imageRef.getDocument()) == null) {
                out.append(literalSource(child));
            } else if (child instanceof HtmlInline inline) {
                String html = inline.getChars().toString().trim().toLowerCase(Locale.ROOT);
                boolean lineBreak = html.equals("<br>") || html.equals("<br/>") || html.equals("<br />");
                out.append(lineBreak ? " " : inline.getChars());
            } else if (child.hasChildren()) {
                // Emphasis, strong, strikethrough, a link, a defined reference, an inner image.
                appendPlainAlt(child, out);
            } else {
                out.append(child.getChars());
            }
        }
    }
}
