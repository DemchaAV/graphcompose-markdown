package io.github.demchaav.markdown.composer;

import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The Flexmark trees a document was mapped from, each with the source line its text starts on,
 * so a node of any of them gives its line in the source.
 *
 * <p>The body is mapped from {@link #segments()}: one tree of the whole text, or, with
 * {@code :::} custom blocks, one tree per segment, in render order. Footnote definitions are
 * mapped from one tree of the whole text, {@link #whole()}, made only when it is asked for.</p>
 */
final class SourceTrees {

    private final List<Document> segments;
    /** The 1-based source line each tree's text starts on, by identity. */
    private final Map<Document, Integer> firstLines = new IdentityHashMap<>();
    private final Supplier<Document> whole;
    private Document wholeTree;

    private SourceTrees(List<Document> segments, Map<Document, Integer> firstLines, Supplier<Document> whole) {
        this.segments = List.copyOf(segments);
        this.firstLines.putAll(firstLines);
        this.whole = whole;
    }

    /** One tree of the whole text: it is the body's only segment and the footnotes' tree. */
    static SourceTrees of(Document tree) {
        return new SourceTrees(List.of(tree), Map.of(tree, 1), () -> tree);
    }

    /**
     * Segment trees in render order, each with its first source line, and the whole text's
     * tree for the footnote definitions.
     *
     * @param segments   the segment trees, in render order
     * @param firstLines the 1-based source line each segment's text starts on
     * @param whole      parses the whole text; called at most once, when it is first asked for
     */
    static SourceTrees of(List<Document> segments, Map<Document, Integer> firstLines, Supplier<Document> whole) {
        return new SourceTrees(segments, firstLines, whole);
    }

    /** @return the trees the body was mapped from, in render order */
    List<Document> segments() {
        return segments;
    }

    /** @return the tree of the whole text, which the footnote definitions were mapped from */
    Document whole() {
        if (wholeTree == null) {
            wholeTree = Objects.requireNonNull(whole.get(), "whole");
            firstLines.putIfAbsent(wholeTree, 1);
        }
        return wholeTree;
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
        return firstLine + tree.getLineNumber(offset);
    }

    /** @return the 1-based source line a node starts on */
    int line(Node node) {
        return line(node, node.getStartOffset());
    }
}
