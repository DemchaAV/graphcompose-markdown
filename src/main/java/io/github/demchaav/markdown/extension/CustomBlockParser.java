package io.github.demchaav.markdown.extension;

import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.BiConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Extracts {@code :::} fenced custom blocks before/around Flexmark parsing.
 *
 * <pre>{@code
 * :::callout warning
 * This configuration is unsafe.
 * :::
 * }</pre>
 *
 * <p>Flexmark has no notion of {@code :::} fences, so this parser scans the raw
 * Markdown line-by-line: a line like {@code :::type variant} opens a block, a
 * bare {@code :::} closes it (nesting is supported via depth counting). Text
 * outside a fence is handed to the normal Flexmark parser + mapper; the content
 * inside a fence is parsed recursively, so custom blocks may contain ordinary
 * Markdown and other custom blocks.</p>
 */
public final class CustomBlockParser {

    private static final Pattern OPEN =
            Pattern.compile("^:::+\\s*([A-Za-z0-9][\\w-]*)(?:\\s+(\\S+))?.*$");
    private static final Pattern CLOSE = Pattern.compile("^:::+\\s*$");

    private final FlexmarkMarkdownParser parser;
    private final FlexmarkAstMapper mapper;

    /**
     * Creates a custom-block parser over a Flexmark parser and mapper.
     *
     * @param parser the Flexmark parser for normal segments
     * @param mapper the AST mapper for normal segments
     */
    public CustomBlockParser(FlexmarkMarkdownParser parser, FlexmarkAstMapper mapper) {
        this.parser = Objects.requireNonNull(parser, "parser");
        this.mapper = Objects.requireNonNull(mapper, "mapper");
    }

    /**
     * Parses Markdown, extracting {@code :::} custom blocks.
     *
     * @param markdown the Markdown source ({@code null} treated as empty)
     * @return the semantic document
     */
    public MarkdownDocument parse(String markdown) {
        return parse(markdown, (segment, firstLine) -> {
        });
    }

    /**
     * Parses Markdown, extracting {@code :::} custom blocks, and hands over each Flexmark tree
     * the document is mapped from, with the source line that tree's text starts on.
     *
     * <p>The text outside a fence and the content inside one are parsed as separate segments,
     * so a node's line in its segment's tree is not its line in the document. {@code segments}
     * is called once for each segment that is mapped, in the order the document renders them
     * (a block's content where the block stands), with its tree and the 1-based source line
     * its text starts on. A node's 1-based line in the source is then
     * {@code firstLine + tree.getLineNumber(node.getStartOffset())}. Each tree is parsed from
     * the text with {@code \r\n} and a lone {@code \r} read as {@code \n}, so its offsets are
     * offsets in that text, and lines are counted the same way. The lines that open and close
     * a custom block belong to no segment, and a segment of blank lines only is neither mapped
     * nor handed over. Footnotes are numbered on one parse of the whole text, and each numbered
     * label's note is its first definition in the segments, at any depth, so a definition in a
     * custom block ends where the block does; a label the segments define nowhere takes its
     * definition from the whole text's parse. A text with no custom block is mapped from that
     * parse alone: it is the only segment handed over, with first line 1, and its text is the
     * whole text with its line ends read as above.</p>
     *
     * @param markdown the Markdown source ({@code null} treated as empty)
     * @param segments receives each segment's tree and the 1-based source line its text starts
     *                 on; must not be {@code null}
     * @return the semantic document, the same as {@link #parse(String)} returns
     * @throws NullPointerException if {@code segments} is {@code null}
     * @since 0.6.0
     */
    public MarkdownDocument parse(String markdown,
                                  BiConsumer<com.vladsch.flexmark.util.ast.Document, Integer> segments) {
        Objects.requireNonNull(segments, "segments");
        String normalized = (markdown == null ? "" : markdown).replace("\r\n", "\n").replace('\r', '\n');

        // Footnotes are document-global, but the segmented parse below would split a
        // reference from its definition. Number them once over the whole document, map the
        // segments against that shared numbering, and append one footnotes block at the end.
        com.vladsch.flexmark.util.ast.Document full = parser.parse(normalized);
        Map<String, Integer> footnoteNumbers = mapper.numberFootnotes(full);

        List<com.vladsch.flexmark.util.ast.Document> trees = new ArrayList<>();
        List<MarkdownNode> blocks = parseBlocks(normalized, 1, full, footnoteNumbers, (tree, firstLine) -> {
            trees.add(tree);
            segments.accept(tree, firstLine);
        });
        List<FootnoteDefinitionNode> footnotes = footnotes(trees, full, footnoteNumbers);
        if (!footnotes.isEmpty()) {
            blocks.add(new FootnotesNode(footnotes));
        }
        return new MarkdownDocument(blocks);
    }

    /**
     * Each numbered label's note, by number: its first definition in the segment trees, which are
     * read as the body is, so a definition right before a {@code :::} line ends there. A label no
     * segment defines (the whole text reads a definition where the segments do not) takes its
     * definition from the whole text's tree, so no number is left without its note; that note is
     * read as the whole text reads it, which knows no {@code :::} blocks, so a {@code :::} line
     * it runs into stays in its text.
     */
    private List<FootnoteDefinitionNode> footnotes(List<com.vladsch.flexmark.util.ast.Document> trees,
                                                   com.vladsch.flexmark.util.ast.Document full,
                                                   Map<String, Integer> footnoteNumbers) {
        if (footnoteNumbers.isEmpty()) {
            return List.of();
        }
        Map<Integer, FootnoteDefinitionNode> byNumber = new TreeMap<>();
        for (com.vladsch.flexmark.util.ast.Document tree : trees) {
            for (FootnoteDefinitionNode definition : mapper.footnoteDefinitions(tree, footnoteNumbers)) {
                byNumber.putIfAbsent(definition.number(), definition);
            }
        }
        if (byNumber.size() < footnoteNumbers.size()) {
            for (FootnoteDefinitionNode definition : mapper.footnoteDefinitions(full, footnoteNumbers)) {
                byNumber.putIfAbsent(definition.number(), definition);
            }
        }
        return new ArrayList<>(byNumber.values());
    }

    /**
     * @param firstLine the 1-based source line {@code text} starts on
     * @param whole     the parse of {@code text}, mapped as its only segment when it has no custom
     *                  block; {@code null} for a block's content, which is parsed segment by segment
     * @param segments  receives each mapped segment's tree and its first source line
     */
    private List<MarkdownNode> parseBlocks(String text, int firstLine, com.vladsch.flexmark.util.ast.Document whole,
                                           Map<String, Integer> footnoteNumbers,
                                           BiConsumer<com.vladsch.flexmark.util.ast.Document, Integer> segments) {
        String[] lines = text.split("\n", -1);
        List<MarkdownNode> result = new ArrayList<>();
        // The pending normal text is lines[pending, i), or nothing when pending is -1; it is
        // joined into a segment only when a custom block or the end of the text flushes it.
        int pending = -1;
        boolean sawBlock = false;
        String codeFence = null; // the active ``` / ~~~ fence run, or null when outside a code block
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];

            // A ::: line inside a fenced code block is code, not a custom-block fence — keep
            // the whole fenced block in the normal text so Flexmark renders it as code.
            if (codeFence != null) {
                pending = pending < 0 ? i : pending;
                if (closesFence(line, codeFence)) {
                    codeFence = null;
                }
                i++;
                continue;
            }
            String fence = fenceMarker(line);
            if (fence != null) {
                codeFence = fence;
                pending = pending < 0 ? i : pending;
                i++;
                continue;
            }

            Matcher open = OPEN.matcher(line.strip());
            if (isOpen(line) && open.matches()) {
                sawBlock = true;
                flushNormal(lines, pending, i, firstLine, result, footnoteNumbers, segments);
                pending = -1;
                String type = open.group(1).toLowerCase(java.util.Locale.ROOT);
                String variant = open.group(2);

                int depth = 1;
                int j = i + 1;
                int innerStart = j;
                String innerFence = null; // a code fence opened inside this custom block
                while (j < lines.length) {
                    String inner = lines[j];
                    if (innerFence != null) {
                        if (closesFence(inner, innerFence)) {
                            innerFence = null;
                        }
                    } else {
                        String f = fenceMarker(inner);
                        if (f != null) {
                            innerFence = f;
                        } else if (isOpen(inner)) {
                            depth++;
                        } else if (isClose(inner)) {
                            depth--;
                            if (depth == 0) {
                                break;
                            }
                        }
                    }
                    j++;
                }
                String inner = String.join("\n", List.of(lines).subList(innerStart, Math.min(j, lines.length)));
                result.add(new CustomBlockNode(type, variant,
                        parseBlocks(inner, firstLine + innerStart, null, footnoteNumbers, segments)));
                i = (j < lines.length) ? j + 1 : j; // skip the closing fence
            } else {
                pending = pending < 0 ? i : pending;
                i++;
            }
        }
        if (whole != null && !sawBlock) {
            // No custom block: the pending text is all of the text, which is parsed already. The
            // joined lines would hold one line end more than the text (a text that ends in a line
            // end splits into a last, empty line), and that blank line would change a block still
            // open at the end of the text, such as an unclosed code fence.
            if (!text.isBlank()) {
                result.addAll(mapper.mapSegment(whole, footnoteNumbers));
                segments.accept(whole, firstLine);
            }
            return result;
        }
        flushNormal(lines, pending, lines.length, firstLine, result, footnoteNumbers, segments);
        return result;
    }

    /** The leading run of {@code >=3} backticks or tildes (indent {@code <=3}), or {@code null}. */
    private static String fenceMarker(String line) {
        int indent = 0;
        while (indent < line.length() && line.charAt(indent) == ' ') {
            indent++;
        }
        if (indent > 3 || indent >= line.length()) {
            return null;
        }
        char c = line.charAt(indent);
        if (c != '`' && c != '~') {
            return null;
        }
        int end = indent;
        while (end < line.length() && line.charAt(end) == c) {
            end++;
        }
        return (end - indent) >= 3 ? line.substring(indent, end) : null;
    }

    /** A line closes the given fence: same fence char, at least as long, nothing but the run. */
    private static boolean closesFence(String line, String openFence) {
        String stripped = line.strip();
        if (stripped.length() < openFence.length()) {
            return false;
        }
        char c = openFence.charAt(0);
        for (int k = 0; k < stripped.length(); k++) {
            if (stripped.charAt(k) != c) {
                return false;
            }
        }
        return true;
    }

    /**
     * Parses and maps {@code lines[from, to)}, each with a line end after it, as one segment
     * starting on source line {@code firstLine + from}; nothing when {@code from} is -1 or the
     * lines are blank.
     */
    private void flushNormal(String[] lines, int from, int to, int firstLine, List<MarkdownNode> result,
                             Map<String, Integer> footnoteNumbers,
                             BiConsumer<com.vladsch.flexmark.util.ast.Document, Integer> segments) {
        if (from < 0) {
            return;
        }
        StringBuilder normal = new StringBuilder();
        for (int k = from; k < to; k++) {
            normal.append(lines[k]).append('\n');
        }
        String segment = normal.toString();
        firstLine += from;
        if (segment.isBlank()) {
            return;
        }
        com.vladsch.flexmark.util.ast.Document tree = parser.parse(segment);
        result.addAll(mapper.mapSegment(tree, footnoteNumbers));
        segments.accept(tree, firstLine);
    }

    private static boolean isOpen(String line) {
        return OPEN.matcher(line.strip()).matches() && !isClose(line);
    }

    private static boolean isClose(String line) {
        return CLOSE.matcher(line.strip()).matches();
    }
}
