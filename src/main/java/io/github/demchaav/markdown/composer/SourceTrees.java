package io.github.demchaav.markdown.composer;

import com.vladsch.flexmark.ext.footnotes.FootnoteBlock;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * The Flexmark trees a document was mapped from, each with the source line its text starts on,
 * so a node of any of them gives its line in the source.
 *
 * <p>The body is mapped from {@link #segments()}: one tree of the whole text, or, with
 * {@code :::} custom blocks, one tree per segment, in render order. Footnotes are numbered on one
 * tree of the whole text, {@link #whole()}, made only when it is asked for, and never for a text
 * with no footnote definition; each note is a definition of the segments, or of the whole text
 * for a label no segment defines ({@link #footnotes(FlexmarkAstMapper)}).</p>
 */
final class SourceTrees {

    private final List<Document> segments;
    /** The 1-based source line each tree's text starts on, by identity. */
    private final Map<Document, Integer> firstLines = new IdentityHashMap<>();
    /** Parses the whole text; {@code null} when the text has no footnote definition. */
    private final Supplier<Document> whole;
    private Document wholeTree;
    private List<FootnoteBlock> footnotes;
    /** Each tree's line starts, found when a line of it is first asked for. */
    private final Map<Document, int[]> lineStarts = new IdentityHashMap<>();

    private SourceTrees(List<Document> segments, Map<Document, Integer> firstLines, Supplier<Document> whole) {
        this.segments = List.copyOf(segments);
        this.firstLines.putAll(firstLines);
        this.whole = whole;
    }

    /** One tree of the whole text: it is the body's only segment and the one footnotes are numbered on. */
    static SourceTrees of(Document tree) {
        return new SourceTrees(List.of(tree), Map.of(tree, 1), () -> tree);
    }

    /**
     * Segment trees in render order, each with its first source line, and the whole text's
     * tree for the footnotes' numbers.
     *
     * @param segments   the segment trees, in render order
     * @param firstLines the 1-based source line each segment's text starts on
     * @param text       the whole text, its line ends made {@code \n}
     * @param parse      parses the whole text; called at most once, when the footnotes are first
     *                   asked for, and not at all when {@code text} has none (a
     *                   definition starts with {@code [^}) or when the only segment is the whole
     *                   text from line 1, a text with no custom block: that tree serves as the
     *                   whole text's tree
     */
    static SourceTrees of(List<Document> segments, Map<Document, Integer> firstLines, String text,
                          Function<String, Document> parse) {
        if (!text.contains("[^")) {
            return new SourceTrees(segments, firstLines, null);
        }
        if (segments.size() == 1 && Integer.valueOf(1).equals(firstLines.get(segments.get(0)))
                && text.contentEquals(segments.get(0).getChars())) {
            Document only = segments.get(0);
            return new SourceTrees(segments, firstLines, () -> only);
        }
        return new SourceTrees(segments, firstLines, () -> parse.apply(text));
    }

    /** @return the trees the body was mapped from, in render order */
    List<Document> segments() {
        return segments;
    }

    /**
     * @return the tree of the whole text, which the footnotes were numbered on
     * @throws IllegalStateException when the text has no footnote definition, so it is not parsed
     */
    Document whole() {
        if (whole == null) {
            throw new IllegalStateException("the text has no footnote definition");
        }
        if (wholeTree == null) {
            wholeTree = Objects.requireNonNull(whole.get(), "whole");
            firstLines.putIfAbsent(wholeTree, 1);
        }
        return wholeTree;
    }

    /**
     * The footnote definitions the model renders, in the order it renders them, as
     * {@code FlexmarkAstMapper.footnoteDefinitions} and the {@code :::} parser choose them: for
     * each label the whole text's numbering holds, by its number, its first definition in the
     * segments at any depth, or, when no segment defines it, its first definition in
     * {@link #whole()}. Empty, without parsing anything, for a text with no footnote definition.
     *
     * @param mapper numbers the footnotes the way the model did; the list is found once, with
     *               the mapper of the first call
     * @return the definitions, nodes of {@link #segments()} or of {@link #whole()}
     */
    List<FootnoteBlock> footnotes(FlexmarkAstMapper mapper) {
        if (footnotes == null) {
            if (whole == null) {
                footnotes = List.of();
            } else {
                Map<String, Integer> numbers = mapper.numberFootnotes(whole());
                if (numbers.isEmpty()) {
                    return footnotes = List.of(); // nothing cited: no note is shown
                }
                Map<String, FootnoteBlock> first = new HashMap<>();
                for (Document segment : segments) {
                    firstDefinitions(segment, numbers, first);
                }
                if (first.size() < numbers.size()) {
                    firstDefinitions(whole(), numbers, first);
                }
                List<FootnoteBlock> definitions = new ArrayList<>(first.values());
                definitions.sort(Comparator.comparingInt(block -> numbers.get(label(block))));
                footnotes = List.copyOf(definitions);
            }
        }
        return footnotes;
    }

    private static void firstDefinitions(Document tree, Map<String, Integer> numbers,
                                         Map<String, FootnoteBlock> first) {
        if (tree.getChars().indexOf("[^") < 0) {
            return; // no definition without one: skip the walk
        }
        List<FootnoteBlock> all = new ArrayList<>();
        definitions(tree, all);
        for (FootnoteBlock block : all) {
            if (numbers.containsKey(label(block))) {
                first.putIfAbsent(label(block), block);
            }
        }
    }

    /**
     * Every footnote definition under a node, at any depth, in pre-order: source order, an outer
     * definition before those nested in it.
     */
    static void definitions(Node parent, List<FootnoteBlock> found) {
        for (Node child = parent.getFirstChild(); child != null; child = child.getNext()) {
            if (child instanceof FootnoteBlock block) {
                found.add(block);
            }
            definitions(child, found);
        }
    }

    /** A definition's label, as the numbering keys it. */
    static String label(FootnoteBlock block) {
        return block.getText() == null ? "" : block.getText().toString().trim();
    }

    /**
     * The 1-based source line a position of a node's tree stands on.
     *
     * @param node   a node of one of these trees: of {@link #segments()} or {@link #whole()}
     * @param offset a position in that node's tree
     */
    int line(Node node, int offset) {
        Document tree = node.getDocument();
        Integer firstLine = firstLines.get(tree);
        if (firstLine == null) {
            throw new IllegalArgumentException("node of a tree that is not a source tree");
        }
        return firstLine + lineIndex(tree, offset);
    }

    /**
     * The 0-based line of a position in a tree's text, as Flexmark's
     * {@link Document#getLineNumber(int)} gives it: the number of line ends ({@code \n},
     * {@code \r\n} or a lone {@code \r}) that lie wholly before the position. Flexmark counts
     * them from the start of the text on every call, so a document with many places paid a
     * scan of its text for each; the positions where lines start are found once per tree here,
     * and each call is a binary search.
     */
    private int lineIndex(Document tree, int offset) {
        int[] starts = lineStarts.computeIfAbsent(tree, t -> lineStarts(t.getChars().getBaseSequence()));
        int at = Arrays.binarySearch(starts, offset);
        return at >= 0 ? at + 1 : -at - 1;
    }

    /** @return the position after each line end of {@code text}, ascending */
    private static int[] lineStarts(CharSequence text) {
        int[] starts = new int[16];
        int count = 0;
        int length = text.length();
        for (int i = 0; i < length; i++) {
            char c = text.charAt(i);
            if (c == '\r' && i + 1 < length && text.charAt(i + 1) == '\n') {
                i++; // \r\n is one line end
            } else if (c != '\n' && c != '\r') {
                continue;
            }
            if (count == starts.length) {
                starts = Arrays.copyOf(starts, count * 2);
            }
            starts[count++] = i + 1;
        }
        return Arrays.copyOf(starts, count);
    }

    /** @return the 1-based source line a node starts on */
    int line(Node node) {
        return line(node, node.getStartOffset());
    }
}
