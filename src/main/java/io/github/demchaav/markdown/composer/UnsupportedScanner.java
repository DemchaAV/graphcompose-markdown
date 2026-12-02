package io.github.demchaav.markdown.composer;

import com.vladsch.flexmark.ast.Emphasis;
import com.vladsch.flexmark.ast.FencedCodeBlock;
import com.vladsch.flexmark.ast.HardLineBreak;
import com.vladsch.flexmark.ast.Heading;
import com.vladsch.flexmark.ast.HtmlBlockBase;
import com.vladsch.flexmark.ast.HtmlEntity;
import com.vladsch.flexmark.ast.HtmlInlineBase;
import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.ImageRef;
import com.vladsch.flexmark.ast.Link;
import com.vladsch.flexmark.ast.LinkRef;
import com.vladsch.flexmark.ast.Paragraph;
import com.vladsch.flexmark.ast.SoftLineBreak;
import com.vladsch.flexmark.ast.StrongEmphasis;
import com.vladsch.flexmark.ast.Text;
import com.vladsch.flexmark.ast.TextBase;
import com.vladsch.flexmark.ext.footnotes.FootnoteBlock;
import com.vladsch.flexmark.ext.gfm.strikethrough.Strikethrough;
import com.vladsch.flexmark.ext.tables.TableCell;
import com.vladsch.flexmark.ext.typographic.TypographicQuotes;
import com.vladsch.flexmark.ext.typographic.TypographicSmarts;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.diagnostics.UnsupportedKind;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.AlertNode;
import io.github.demchaav.markdown.model.CodeBlockNode;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.model.TableCellNode;
import io.github.demchaav.markdown.model.TableNode;
import io.github.demchaav.markdown.model.UnsupportedBlockNode;
import io.github.demchaav.markdown.model.inline.EmphasisRun;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.LineBreakRun;
import io.github.demchaav.markdown.model.inline.LinkRun;
import io.github.demchaav.markdown.model.inline.StrikethroughRun;
import io.github.demchaav.markdown.model.inline.StrongRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.model.inline.UnsupportedInlineRun;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Finds every place in a document that the library shows as its Markdown source instead of
 * rendering it: raw HTML blocks, inline HTML, formulas ({@code $...$}, {@code $$...$$}) and
 * Mermaid diagrams.
 *
 * <p>The semantic model says <em>what</em> is shown as source: an {@link UnsupportedBlockNode},
 * an {@link UnsupportedInlineRun}, a {@code mermaid} code block. It carries no positions, and the
 * mapper unescapes text, so {@code \$5\$} and {@code $5$} look the same there. When the Flexmark
 * tree of the source is at hand, it gives the line of each model place and finds the formulas,
 * reading the text as written (escapes intact, code spans masked). A model built by hand has no
 * source: its places have no line, and formulas are found in its plain text.</p>
 *
 * <p>With {@code :::} custom blocks the model is mapped segment by segment, while the source
 * tree is one parse of the whole text. They agree except where a {@code :::} line sits inside or
 * against other Markdown that the whole-text parse reads differently (an HTML block left open
 * over a fence, a formula's dollars on both sides of a fence, a {@code $...$} on the fence line
 * itself): there a formula can be missed or found where none is shown, and a place keeps its
 * model position without a line.</p>
 *
 * <p>Inline HTML inside image alt text or inside a reference with no definition is shown as
 * part of that text, not modelled as HTML, so it is not reported.</p>
 *
 * <p>HTML blocks, inline HTML and Mermaid each have one rule below; formulas have the rule in
 * {@link #formulas} and the text streams that feed it.</p>
 */
final class UnsupportedScanner {

    private UnsupportedScanner() {
    }

    /** A place the model shows as source, and how to recognise its node in the Flexmark tree. */
    private record Found(UnsupportedKind kind, String raw, Predicate<Node> isItsNode) {
    }

    /** A located diagnostic; {@code key} is its position in the document, for ordering. */
    private record Placed(int key, UnsupportedContent content) {
    }

    /**
     * Every unsupported place in the document, in document order (body first, then footnotes,
     * as they are rendered).
     *
     * @param document the semantic document
     * @param source   gives the Flexmark tree the document was mapped from, or {@code null} when
     *                 there is none (a hand-built model); called only when it can matter
     * @param mapper   numbers the footnotes of the source the same way the model did
     * @return an immutable list, empty when everything is rendered
     */
    static List<UnsupportedContent> scan(MarkdownDocument document, Supplier<Document> source,
                                         FlexmarkAstMapper mapper) {
        ModelWalk walk = new ModelWalk(source == null);
        walk.blocks(document.blocks());
        if (source == null) {
            return walk.found.stream()
                    .map(f -> new UnsupportedContent(f.kind(), f.raw(), OptionalInt.empty()))
                    .toList();
        }
        if (walk.found.isEmpty() && !walk.sawDollar) {
            return List.of(); // no place, and no text that could hold a formula
        }
        return locate(walk.found, source.get(), mapper);
    }

    // ------------------------------------------------------------------ the rules, one per kind

    /**
     * HTML_BLOCK: a block the mapper keeps as source (a raw HTML block, an HTML comment). Inside
     * a {@code :::} block the model's HTML block ends at the closing fence, while the whole-text
     * parse runs it on over the fence line: the source block starts with the model's.
     */
    private static Found htmlBlock(UnsupportedBlockNode node) {
        String raw = lf(node.raw());
        return new Found(UnsupportedKind.HTML_BLOCK, node.raw(),
                n -> n instanceof HtmlBlockBase && lf(n.getChars().toString()).startsWith(raw));
    }

    /**
     * HTML_INLINE: inline HTML the mapper keeps as source ({@code <br>} is rendered). Only HTML
     * nodes are candidates, so the same tag written in a code span never takes its line.
     */
    private static Found htmlInline(UnsupportedInlineRun run) {
        String raw = lf(run.raw());
        return new Found(UnsupportedKind.HTML_INLINE, run.raw(),
                n -> n instanceof HtmlInlineBase && lf(n.getChars().toString()).equals(raw));
    }

    /** MERMAID: a fenced code block whose language is {@code mermaid}; shown as code. */
    private static Found mermaid(CodeBlockNode code) {
        if (!isMermaid(code.language())) {
            return null;
        }
        return new Found(UnsupportedKind.MERMAID, code.code(),
                n -> n instanceof FencedCodeBlock fenced && isMermaid(firstToken(fenced.getInfo().toString())));
    }

    private static boolean isMermaid(String language) {
        return language.toLowerCase(Locale.ROOT).equals("mermaid");
    }

    private static String firstToken(String info) {
        String stripped = info.strip();
        int space = 0;
        while (space < stripped.length() && !Character.isWhitespace(stripped.charAt(space))) {
            space++;
        }
        return stripped.substring(0, space);
    }

    private static String lf(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    // ------------------------------------------------------------------ the model walk

    /** Walks the model in render order and collects the places it shows as source. */
    private static final class ModelWalk {

        private final List<Found> found = new ArrayList<>();
        /** Without a source, formulas are found in the model's text. */
        private final boolean formulasFromModel;
        /** Whether any rendered text holds a {@code $}; without one there is no formula. */
        private boolean sawDollar;

        ModelWalk(boolean formulasFromModel) {
            this.formulasFromModel = formulasFromModel;
        }

        void blocks(List<MarkdownNode> blocks) {
            for (MarkdownNode block : blocks) {
                block(block);
            }
        }

        private void block(MarkdownNode node) {
            if (node instanceof UnsupportedBlockNode unsupported) {
                found.add(htmlBlock(unsupported));
            } else if (node instanceof CodeBlockNode code) {
                Found diagram = mermaid(code);
                if (diagram != null) {
                    found.add(diagram);
                }
            } else if (node instanceof HeadingNode heading) {
                inlines(heading.content());
            } else if (node instanceof ParagraphNode paragraph) {
                inlines(paragraph.content());
            } else if (node instanceof QuoteNode quote) {
                blocks(quote.content());
            } else if (node instanceof CustomBlockNode custom) {
                blocks(custom.content());
            } else if (node instanceof AlertNode alert) {
                blocks(alert.content());
            } else if (node instanceof ListNode list) {
                for (ListItemNode item : list.items()) {
                    blocks(item.content());
                }
            } else if (node instanceof TableNode table) {
                cells(table.header());
                for (List<TableCellNode> row : table.bodyRows()) {
                    cells(row);
                }
            } else if (node instanceof FootnotesNode footnotes) {
                for (FootnoteDefinitionNode definition : footnotes.definitions()) {
                    blocks(definition.content());
                }
            }
            // ThematicBreakNode, ImageNode, TocNode and FrontMatterNode hold no rendered Markdown.
        }

        private void cells(List<TableCellNode> cells) {
            for (TableCellNode cell : cells) {
                inlines(cell.content());
            }
        }

        /** One run of inline content: a paragraph, a heading or a table cell. */
        private void inlines(List<InlineNode> nodes) {
            TextStream text = new TextStream();
            List<int[]> htmlAt = new ArrayList<>(); // {stream position, index in found}
            List<Found> html = new ArrayList<>();
            inline(nodes, text, html, htmlAt);
            List<int[]> formulas = formulasFromModel ? formulas(text) : List.of();
            // Merge the inline HTML and the formulas of this run by their position in it.
            int h = 0;
            int f = 0;
            while (h < html.size() || f < formulas.size()) {
                if (f >= formulas.size() || (h < html.size() && htmlAt.get(h)[0] < formulas.get(f)[0])) {
                    found.add(html.get(h++));
                } else {
                    int[] range = formulas.get(f++);
                    found.add(new Found(UnsupportedKind.FORMULA, text.chars.substring(range[0], range[1]), n -> false));
                }
            }
        }

        private void inline(List<InlineNode> nodes, TextStream text, List<Found> html, List<int[]> htmlAt) {
            for (InlineNode node : nodes) {
                if (node instanceof UnsupportedInlineRun unsupported) {
                    htmlAt.add(new int[]{text.chars.length()});
                    html.add(htmlInline(unsupported));
                    text.barrier();
                } else if (node instanceof TextRun run) {
                    sawDollar |= run.text().indexOf('$') >= 0;
                    text.append(run.text(), -1, null);
                } else if (node instanceof LineBreakRun) {
                    text.append("\n", -1, null);
                } else if (node instanceof StrongRun strong) {
                    inline(strong.children(), text, html, htmlAt);
                } else if (node instanceof EmphasisRun emphasis) {
                    inline(emphasis.children(), text, html, htmlAt);
                } else if (node instanceof StrikethroughRun strikethrough) {
                    inline(strikethrough.children(), text, html, htmlAt);
                } else if (node instanceof LinkRun link) {
                    inline(link.children(), text, html, htmlAt);
                } else {
                    text.barrier(); // code, images, emoji, footnote marks: never part of a formula
                }
            }
        }
    }

    // ------------------------------------------------------------------ locating in the source

    private static List<UnsupportedContent> locate(List<Found> found, Document source, FlexmarkAstMapper mapper) {
        List<Node> order = renderOrder(source, mapper);
        Map<Node, Integer> index = new IdentityHashMap<>();
        for (int i = 0; i < order.size(); i++) {
            index.put(order.get(i), i);
        }

        List<Placed> placed = new ArrayList<>();
        int cursor = 0;
        int lastKey = -1;
        for (Found place : found) {
            int at = -1;
            for (int i = cursor; i < order.size(); i++) {
                if (place.isItsNode().test(order.get(i))) {
                    at = i;
                    break;
                }
            }
            OptionalInt line = OptionalInt.empty();
            if (at >= 0) {
                cursor = at + 1;
                lastKey = at;
                line = OptionalInt.of(lineOf(source, order.get(at).getStartOffset()));
            }
            // A place not found in the source keeps its model position, without a line.
            placed.add(new Placed(lastKey, new UnsupportedContent(place.kind(), place.raw(), line)));
        }

        for (Node node : order) {
            if (node instanceof Paragraph || node instanceof Heading || node instanceof TableCell) {
                TextStream text = new TextStream();
                sourceInline(node, text);
                for (int[] range : formulas(text)) {
                    int start = text.offsets.get(range[0]);
                    int end = text.offsets.get(range[1] - 1) + 1;
                    String raw = source.getChars().subSequence(start, end).toString();
                    placed.add(new Placed(index.get(text.nodes.get(range[0])),
                            new UnsupportedContent(UnsupportedKind.FORMULA, raw, OptionalInt.of(lineOf(source, start)))));
                }
            }
        }
        placed.sort(Comparator.comparingInt(Placed::key)); // stable: equal keys keep model order
        return placed.stream().map(Placed::content).toList();
    }

    /**
     * The Flexmark nodes in the order the model renders them: the body (footnote definitions
     * left out), then each referenced footnote definition by its number. An unreferenced
     * definition is not rendered, so it is not scanned.
     */
    private static List<Node> renderOrder(Document source, FlexmarkAstMapper mapper) {
        List<Node> order = new ArrayList<>();
        preOrder(source, order);
        Map<String, Integer> numbers = mapper.numberFootnotes(source);
        List<FootnoteBlock> definitions = new ArrayList<>();
        for (Node child = source.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof FootnoteBlock block && numbers.containsKey(label(block))) {
                definitions.add(block);
            }
        }
        definitions.sort(Comparator.comparingInt(block -> numbers.get(label(block))));
        for (FootnoteBlock definition : definitions) {
            preOrderChildren(definition, order);
        }
        return order;
    }

    private static void preOrder(Node node, List<Node> order) {
        order.add(node);
        if (!rendersChildrenAsText(node)) {
            preOrderChildren(node, order);
        }
    }

    /**
     * Whether the model shows this node's source as plain text, so HTML inside it is not a
     * place of its own: an image's alt text, or a reference with no definition.
     */
    private static boolean rendersChildrenAsText(Node node) {
        if (node instanceof Image || node instanceof ImageRef) {
            return true;
        }
        return node instanceof LinkRef ref && ref.getReferenceNode(ref.getDocument()) == null;
    }

    private static void preOrderChildren(Node node, List<Node> order) {
        for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
            if (!(child instanceof FootnoteBlock)) {
                preOrder(child, order);
            }
        }
    }

    private static String label(FootnoteBlock block) {
        return block.getText() == null ? "" : block.getText().toString().trim();
    }

    private static int lineOf(Document source, int offset) {
        return source.getLineNumber(offset) + 1;
    }

    /** The text of an inline container as written: escapes kept, code and HTML masked. */
    private static void sourceInline(Node parent, TextStream text) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof Text || child instanceof HtmlEntity || child instanceof TypographicSmarts) {
                text.append(child.getChars().toString(), child.getStartOffset(), child);
            } else if (child instanceof SoftLineBreak || child instanceof HardLineBreak) {
                text.append("\n", child.getStartOffset(), child);
            } else if (child instanceof Emphasis || child instanceof StrongEmphasis
                    || child instanceof Strikethrough || child instanceof Link || child instanceof LinkRef
                    || child instanceof TextBase || child instanceof TypographicQuotes) {
                sourceInline(child, text);
            } else {
                text.barrier(); // code spans, inline HTML, images, emoji, footnote marks
            }
        }
    }

    // ------------------------------------------------------------------ FORMULA: the rule

    /**
     * Text with, for each character, where it comes from. A barrier stands for content that
     * cannot be part of a formula (a code span, inline HTML, an image); no formula spans one.
     */
    private static final class TextStream {
        private final StringBuilder chars = new StringBuilder();
        /** Source offset of each character; for a barrier, -2. */
        private final List<Integer> offsets = new ArrayList<>();
        private final List<Node> nodes = new ArrayList<>();

        void append(String text, int startOffset, Node node) {
            for (int i = 0; i < text.length(); i++) {
                chars.append(text.charAt(i));
                offsets.add(startOffset < 0 ? -1 : startOffset + i);
                nodes.add(node);
            }
        }

        void barrier() {
            chars.append('\u0000');
            offsets.add(-2);
            nodes.add(null);
        }

        boolean isBarrier(int i) {
            return offsets.get(i) == -2;
        }
    }

    /**
     * The formulas in a run of text, as {@code [start, end)} ranges, by Pandoc's rule for dollar
     * math ({@code tex_math_dollars}), with no other {@code $} allowed inside an inline formula:
     * <ul>
     *   <li>{@code $$...$$} with non-blank content is a display formula;</li>
     *   <li>{@code $...$} is an inline formula when the opening {@code $} is followed by a
     *       non-space, the closing {@code $} is preceded by a non-space and not followed by a
     *       digit, and the content holds no other {@code $} — so {@code $5 and $10} is money;</li>
     *   <li>an escaped {@code \$} is a dollar sign, never a delimiter.</li>
     * </ul>
     */
    private static List<int[]> formulas(TextStream text) {
        CharSequence s = text.chars;
        int n = s.length();
        List<int[]> found = new ArrayList<>();
        int i = 0;
        while (i < n) {
            if (!isDelimiter(s, i, text)) {
                i++;
                continue;
            }
            if (i + 1 < n && s.charAt(i + 1) == '$') {
                int close = nextDelimiter(s, i + 2, text);
                while (close >= 0 && !(close + 1 < n && s.charAt(close + 1) == '$')) {
                    close = nextDelimiter(s, close + 1, text);
                }
                if (close >= 0 && !blank(s, i + 2, close) && !crossesBarrier(text, i + 2, close)) {
                    found.add(new int[]{i, close + 2});
                    i = close + 2;
                } else {
                    i += 2;
                }
                continue;
            }
            if (i + 1 >= n || Character.isWhitespace(s.charAt(i + 1))) {
                i++;
                continue;
            }
            int close = nextDelimiter(s, i + 1, text);
            if (close < 0) {
                break;
            }
            boolean closes = !Character.isWhitespace(s.charAt(close - 1))
                    && !(close + 1 < n && (Character.isDigit(s.charAt(close + 1)) || s.charAt(close + 1) == '$'))
                    && !crossesBarrier(text, i + 1, close);
            if (closes) {
                found.add(new int[]{i, close + 1});
                i = close + 1;
            } else {
                i = close; // that '$' may open the next formula
            }
        }
        return found;
    }

    private static boolean isDelimiter(CharSequence s, int i, TextStream text) {
        if (s.charAt(i) != '$' || text.isBarrier(i)) {
            return false;
        }
        int backslashes = 0;
        for (int k = i - 1; k >= 0 && s.charAt(k) == '\\' && !text.isBarrier(k); k--) {
            backslashes++;
        }
        return backslashes % 2 == 0;
    }

    private static int nextDelimiter(CharSequence s, int from, TextStream text) {
        for (int i = from; i < s.length(); i++) {
            if (isDelimiter(s, i, text)) {
                return i;
            }
        }
        return -1;
    }

    private static boolean blank(CharSequence s, int from, int to) {
        for (int i = from; i < to; i++) {
            if (!Character.isWhitespace(s.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    private static boolean crossesBarrier(TextStream text, int from, int to) {
        for (int i = from; i < to; i++) {
            if (text.isBarrier(i)) {
                return true;
            }
        }
        return false;
    }
}
