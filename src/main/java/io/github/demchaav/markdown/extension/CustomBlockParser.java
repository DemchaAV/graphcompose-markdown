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
     * nor handed over. Footnote definitions are mapped from one parse of the whole text, which
     * is not handed over.</p>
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
        // reference from its definition. Resolve them once over the whole document: number
        // every footnote and collect its definitions from a single full parse, then map the
        // segments against that shared numbering and append one footnotes block at the end.
        com.vladsch.flexmark.util.ast.Document full = parser.parse(normalized);
        Map<String, Integer> footnoteNumbers = mapper.numberFootnotes(full);
        List<FootnoteDefinitionNode> footnotes = mapper.footnoteDefinitions(full, footnoteNumbers);

        List<MarkdownNode> blocks = parseBlocks(normalized, 1, footnoteNumbers, segments);
        if (!footnotes.isEmpty()) {
            blocks.add(new FootnotesNode(footnotes));
        }
        return new MarkdownDocument(blocks);
    }

    /**
     * @param firstLine the 1-based source line {@code text} starts on
     * @param segments  receives each mapped segment's tree and its first source line
     */
    private List<MarkdownNode> parseBlocks(String text, int firstLine, Map<String, Integer> footnoteNumbers,
                                           BiConsumer<com.vladsch.flexmark.util.ast.Document, Integer> segments) {
        String[] lines = text.split("\n", -1);
        List<MarkdownNode> result = new ArrayList<>();
        StringBuilder normal = new StringBuilder();
        int normalStart = firstLine; // the source line the pending normal text starts on
        String codeFence = null; // the active ``` / ~~~ fence run, or null when outside a code block
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];

            // A ::: line inside a fenced code block is code, not a custom-block fence — copy
            // the whole fenced block verbatim so Flexmark renders it as code.
            if (normal.length() == 0) {
                normalStart = firstLine + i;
            }
            if (codeFence != null) {
                normal.append(line).append('\n');
                if (closesFence(line, codeFence)) {
                    codeFence = null;
                }
                i++;
                continue;
            }
            String fence = fenceMarker(line);
            if (fence != null) {
                codeFence = fence;
                normal.append(line).append('\n');
                i++;
                continue;
            }

            Matcher open = OPEN.matcher(line.strip());
            if (isOpen(line) && open.matches()) {
                flushNormal(normal, normalStart, result, footnoteNumbers, segments);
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
                        parseBlocks(inner, firstLine + innerStart, footnoteNumbers, segments)));
                i = (j < lines.length) ? j + 1 : j; // skip the closing fence
            } else {
                normal.append(line).append('\n');
                i++;
            }
        }
        flushNormal(normal, normalStart, result, footnoteNumbers, segments);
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

    private void flushNormal(StringBuilder normal, int firstLine, List<MarkdownNode> result,
                             Map<String, Integer> footnoteNumbers,
                             BiConsumer<com.vladsch.flexmark.util.ast.Document, Integer> segments) {
        if (normal.length() == 0) {
            return;
        }
        String segment = normal.toString();
        normal.setLength(0);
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
