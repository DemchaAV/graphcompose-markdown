package io.github.demchaav.markdown.extension;

import com.vladsch.flexmark.ast.Reference;
import com.vladsch.flexmark.ast.util.ReferenceRepository;
import com.vladsch.flexmark.ext.yaml.front.matter.YamlFrontMatterBlock;
import com.vladsch.flexmark.parser.Parser;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.TextRun;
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
 *
 * <p>A {@code :::} line opens or closes a block only when its indent is at most three
 * columns, as for a {@code ```} or {@code ~~~} fence (a tab advances to the next multiple
 * of four); a deeper line is left to Markdown, which reads it as indented code where it
 * cannot continue a paragraph, and as paragraph or list-item text otherwise.</p>
 *
 * <p>One word after the type, set apart by white space, is the block's variant. It is not shown
 * when it is a plain name: letters of any script (with their combining marks), digits, {@code -}
 * and {@code _} ({@code warning}, {@code my-variant_2}). Anything else after the type is shown
 * as the block's first paragraph: one word of any other shape ({@code $x$}, an image,
 * {@code **strong**}, a link, which is still the variant as well), more than one word (the
 * variant is still the first of them, and is shown with the rest), or text glued to the type
 * ({@code :::note[Title]}, which has no variant). The text shown is parsed as Markdown on its
 * own, so emphasis, links and footnote references in it work; when it does not read as exactly
 * one paragraph (it starts a list, a heading, a code fence, a link definition), it is shown as
 * it is written, as plain text with no Markdown read in it, so none of it is lost. A word of the
 * plain-name characters that Markdown would read as emphasis ({@code _word_},
 * {@code __word__}) is a plain name too, and is not shown.</p>
 *
 * <p>Only the text at the start of the document can be YAML front matter. Elsewhere (after a
 * block, at the start of a block's content, after a nested block) a first {@code ---} line is
 * read as Markdown reads it there: a line of dashes, spaces and tabs is a thematic break, and a
 * {@code ---} line with words after it is shown as a paragraph of its own, as it is written.
 * That one line is plain text with no Markdown read in it (no emphasis, links or smart
 * punctuation), and the line after it starts a paragraph of its own, so a {@code ---} or
 * {@code ===} there does not make it a heading.</p>
 *
 * <p>A link reference definition ({@code [label]: url}) counts for the whole document, as it does
 * without blocks: it reaches across a block's fences both ways, from inside a block as well, and
 * for each label the first definition in the document wins. Text in code is never a definition,
 * and a definition shows nothing where it stands. One kind of line is still read as if the label
 * were not defined: a line where whether a label is defined changes how Markdown reads the line
 * itself, and the definition stands on the other side of a fence. Markdown decides that while it
 * reads the line, before the definitions of the other segments are known. So a reference inside
 * the brackets of another link ({@code [![alt][img]](url)}, {@code [![alt][img]][link]}) stays
 * text, as written, inside the outer link, and in {@code *[foo*]} the emphasis is read first, so
 * {@code [foo*]} is no link.</p>
 */
public final class CustomBlockParser {

    private static final Pattern OPEN = Pattern.compile("^:::+\\s*([A-Za-z0-9][\\w-]*)(.*)$");
    private static final Pattern VARIANT = Pattern.compile("^\\s+(\\S+)");
    private static final Pattern CLOSE = Pattern.compile("^:::+\\s*$");
    /**
     * A variant that is a plain name: letters of any script (with their combining marks), digits,
     * {@code -} and {@code _}. A lone word of any other shape is shown as well.
     */
    private static final Pattern PLAIN_NAME = Pattern.compile("[\\p{L}\\p{M}\\p{N}_-]+");
    /** A line of dashes, spaces and tabs only: a thematic break where it cannot be front matter. */
    private static final Pattern DASHES = Pattern.compile("[- \t]+");
    /** A line Flexmark's front-matter extension opens on: {@code ---}, then white space and anything. */
    private static final Pattern OPENING_LINE = Pattern.compile("-{3}(\\s.*)?");
    private static final Pattern BLANK = Pattern.compile("[ \t]*");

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
     * offsets in that text, and lines are counted the same way. (Where a segment's first
     * {@code ---} line is a thematic break, its text holds that line with its dashes as
     * {@code *}; a {@code ---} line with words after it is shown from no tree, and the segment
     * handed over starts on the line after it.) The lines that open and close
     * a custom block belong to no segment, with one exception: when an opening line has anything
     * after the type other than a single plain-name word set apart by white space (letters,
     * combining marks, digits, {@code -} and {@code _}), and that text, with a line end,
     * parses as exactly one paragraph, it is a segment of its own, handed over before the
     * block's content with that line as its first line. (Text that does not parse so is shown
     * as plain text, from no tree.) A segment of blank lines only is neither mapped nor handed
     * over. Footnotes are numbered on one parse of the
     * whole text, and each numbered label's note is its first definition in the segments, at
     * any depth, so a definition in a custom block ends where the block does; a label the
     * segments define nowhere takes its definition from the whole text's parse. A text with no
     * custom block is mapped from that parse alone: it is the only segment handed over, with
     * first line 1, and its text is the whole text with its line ends read as above. When the
     * text holds a custom block, the trees handed over share one link reference repository
     * ({@code Parser.REFERENCES}): for each label the first definition in the document, from
     * whichever segment holds it, so a tree's repository may hold {@code Reference} nodes of
     * another tree.</p>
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

        // Link reference definitions are document-global too, and a segment may use a label that
        // another segment defines. A text that can hold a block is read twice: the first reading
        // only parses the segments, the definitions they hold are collected in document order,
        // and the second reading maps the same trees once every one of them knows the definitions.
        Reading reading = new Reading(footnoteNumbers);
        if (normalized.contains(":::")) {
            parseBlocks(normalized, 1, full, reading);
            reading.shareDefinitions();
        }
        List<com.vladsch.flexmark.util.ast.Document> trees = new ArrayList<>();
        List<MarkdownNode> blocks = parseBlocks(normalized, 1, full, reading.mapping((tree, firstLine) -> {
            trees.add(tree);
            segments.accept(tree, firstLine);
        }));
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
     * @param reading   parses and maps the segments
     */
    private List<MarkdownNode> parseBlocks(String text, int firstLine, com.vladsch.flexmark.util.ast.Document whole,
                                           Reading reading) {
        String[] lines = text.split("\n", -1);
        List<MarkdownNode> result = new ArrayList<>();
        // The pending normal text is lines[pending, i), or nothing when pending is -1; it is
        // joined into a segment only when a custom block or the end of the text flushes it.
        int pending = -1;
        boolean sawBlock = false;
        String codeFence = null; // the active ``` / ~~~ fence run with its indent, or null outside code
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

            Matcher open = opener(line);
            if (open != null) {
                sawBlock = true;
                flushNormal(lines, pending, i, firstLine, result, reading);
                pending = -1;
                String type = open.group(1).toLowerCase(java.util.Locale.ROOT);
                String rest = open.group(2);
                Matcher variantMatch = VARIANT.matcher(rest);
                String variant = variantMatch.find() ? variantMatch.group(1) : null;
                // One plain-name word set apart from the type is the variant alone. Anything else
                // after the type (one word of another shape, such as $x$, an image or a link, which
                // is still the variant; more words, the variant among them; or text glued to the
                // type, which has no variant) is the block's first paragraph, so none of it is
                // dropped.
                String words = rest.strip();
                List<MarkdownNode> content = new ArrayList<>();
                if (!words.isEmpty() && (!words.equals(variant) || !PLAIN_NAME.matcher(variant).matches())) {
                    openingWords(words, firstLine + i, content, reading);
                }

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
                content.addAll(parseBlocks(inner, firstLine + innerStart, null, reading));
                result.add(new CustomBlockNode(type, variant, content));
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
                result.addAll(reading.map(whole, firstLine));
            }
            return result;
        }
        flushNormal(lines, pending, lines.length, firstLine, result, reading);
        return result;
    }

    /**
     * The leading run of {@code >=3} backticks or tildes with its indent ({@code <=3} spaces), or
     * {@code null}; a backtick run followed by another backtick on its line opens no fence.
     */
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
        if (end - indent < 3 || (c == '`' && line.indexOf('`', end) >= 0)) {
            return null; // a backtick fence's info string holds no backtick: this is a code span
        }
        return line.substring(0, end);
    }

    /**
     * A line closes the given fence: a run of the same fence char at least as long, with nothing
     * after it but white space. A fence whose run starts at the margin can only be a fence of the
     * document or of a block's content, and closes as Markdown closes it: the closing run starts
     * at most three columns in (a tab advances to the next multiple of four), with only spaces and
     * tabs after it. A fence indented further may stand in a list item, which Markdown counts the
     * indent from, and which can end the fence by ending itself; such a fence closes on a line of
     * the run at any indent, so a {@code :::} line after the list is still read as a block.
     */
    private static boolean closesFence(String line, String openFence) {
        if (openFence.charAt(0) != ' ') {
            char c = openFence.charAt(0);
            int column = 0;
            int k = 0;
            for (; k < line.length() && (line.charAt(k) == ' ' || line.charAt(k) == '\t'); k++) {
                column = line.charAt(k) == ' ' ? column + 1 : column + 4 - column % 4;
            }
            int run = k;
            while (run < line.length() && line.charAt(run) == c) {
                run++;
            }
            if (column > 3 || run - k < openFence.length()) {
                return false;
            }
            for (; run < line.length(); run++) {
                if (line.charAt(run) != ' ' && line.charAt(run) != '\t') {
                    return false;
                }
            }
            return true;
        }
        String run = openFence.strip();
        String stripped = line.strip();
        if (stripped.length() < run.length()) {
            return false;
        }
        for (int k = 0; k < stripped.length(); k++) {
            if (stripped.charAt(k) != run.charAt(0)) {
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
                             Reading reading) {
        if (from < 0) {
            return;
        }
        StringBuilder normal = new StringBuilder();
        for (int k = from; k < to; k++) {
            normal.append(lines[k]).append('\n');
        }
        mapNormal(normal.toString(), firstLine + from, result, reading);
    }

    /**
     * Parses and maps one segment of normal text starting on source line {@code firstLine}. Only
     * the text that starts on the document's first line may open front matter. In any other
     * segment (after a block, a block's content, after a nested block), a first line that Flexmark
     * would open front matter on ({@code ---}, then nothing or white space and more) is read as
     * Markdown reads it there, whether or not front matter follows it: the parser reads such a
     * segment as front matter when it is shaped like it, and otherwise as Markdown, where a
     * {@code ---} line with words would join the next line's paragraph, so the line is found in
     * the text, not only in the tree. A line of dashes, spaces and tabs is a thematic break: it
     * reaches Flexmark with its dashes as {@code *}, so the offsets and lines do not move. A
     * {@code ---} line with more after it is shown as a paragraph of its own, as it is written,
     * and the segment goes on from the next line.
     */
    private void mapNormal(String segment, int firstLine, List<MarkdownNode> result, Reading reading) {
        while (!segment.isBlank()) {
            com.vladsch.flexmark.util.ast.Document tree = reading.parse(segment);
            int start = -1;
            if (firstLine > 1) {
                start = tree.getFirstChild() instanceof YamlFrontMatterBlock opening
                        ? segment.lastIndexOf('\n', opening.getStartOffset() - 1) + 1
                        : openingLine(segment);
            }
            if (start >= 0) {
                int end = segment.indexOf('\n', start);
                String line = segment.substring(start, end);
                if (DASHES.matcher(line).matches()) {
                    tree = reading.parse(segment.substring(0, start) + line.replace('-', '*') + segment.substring(end));
                } else {
                    result.add(new ParagraphNode(List.of(new TextRun(line.strip().replace('\t', ' ')))));
                    firstLine += (int) segment.chars().limit(end + 1L).filter(c -> c == '\n').count();
                    segment = segment.substring(end + 1);
                    continue;
                }
            }
            result.addAll(reading.map(tree, firstLine));
            return;
        }
    }

    /**
     * Where the segment's first line that is not spaces and tabs starts, when that line would
     * open front matter ({@code ---}, then nothing or white space and anything); -1 otherwise.
     */
    private static int openingLine(String segment) {
        int start = 0;
        while (start < segment.length()) {
            int end = segment.indexOf('\n', start);
            String line = segment.substring(start, end < 0 ? segment.length() : end);
            if (!BLANK.matcher(line).matches()) {
                return OPENING_LINE.matcher(line).matches() ? start : -1;
            }
            start = end < 0 ? segment.length() : end + 1;
        }
        return -1;
    }

    /**
     * Puts the text after the type on an opening line first in {@code content}. When it parses as
     * exactly one paragraph, that paragraph is mapped as a segment on source line {@code line},
     * so emphasis, links, footnote references and diagnostics in it work. Otherwise (words that
     * would start a list, a heading, a code fence, a link definition, an HTML block or any other
     * block) it is one paragraph of the text as it is written, a tab read as a space, with no
     * Markdown read in it and no segment: nothing in it is an image, a footnote or HTML.
     */
    private void openingWords(String words, int line, List<MarkdownNode> content, Reading reading) {
        com.vladsch.flexmark.util.ast.Document tree = reading.parse(words + "\n");
        com.vladsch.flexmark.util.ast.Node first = tree.getFirstChild();
        if (first instanceof com.vladsch.flexmark.ast.Paragraph && first.getNext() == null) {
            content.addAll(reading.map(tree, line));
        } else {
            content.add(new ParagraphNode(List.of(new TextRun(words.replace('\t', ' ')))));
        }
    }

    /**
     * The line without its indent, stripped, or {@code null} when the indent is four columns or
     * more (a tab advances to the next multiple of four), as for a {@code ```} fence: such a line
     * is no {@code :::} fence.
     */
    private static String fenceText(String line) {
        int column = 0;
        int k = 0;
        for (; k < line.length(); k++) {
            char c = line.charAt(k);
            if (c == ' ') {
                column++;
            } else if (c == '\t') {
                column += 4 - column % 4;
            } else {
                break;
            }
            if (column > 3) {
                return null;
            }
        }
        return line.substring(k).strip();
    }

    /** The match of a line that opens a custom block, or {@code null}. */
    private static Matcher opener(String line) {
        String text = fenceText(line);
        if (text == null || CLOSE.matcher(text).matches()) {
            return null;
        }
        Matcher open = OPEN.matcher(text);
        return open.matches() ? open : null;
    }

    private static boolean isOpen(String line) {
        return opener(line) != null;
    }

    private static boolean isClose(String line) {
        String text = fenceText(line);
        return text != null && CLOSE.matcher(text).matches();
    }

    /**
     * One reading of the text by {@link #parseBlocks}: it parses each segment and maps the trees.
     * The first reading of a text with blocks only parses, and keeps each tree it would map; the
     * second reading, made by {@link #mapping}, parses nothing: it takes the first reading's
     * trees in the order it parsed them (the two readings walk the same text the same way) and
     * maps them. A text read once, with no first reading, is parsed as it is read.
     */
    private final class Reading {

        private final Map<String, Integer> footnoteNumbers;
        /** Receives each mapped tree; {@code null} in a first reading, which maps nothing. */
        private final BiConsumer<com.vladsch.flexmark.util.ast.Document, Integer> segments;
        /** Each text the first reading parsed, in order, with its tree. */
        private final List<String> texts;
        private final List<com.vladsch.flexmark.util.ast.Document> parsed;
        /** The trees the first reading would have mapped, in document order. */
        private final List<com.vladsch.flexmark.util.ast.Document> mapped;
        private int next;

        Reading(Map<String, Integer> footnoteNumbers) {
            this(footnoteNumbers, null, new ArrayList<>(), new ArrayList<>());
        }

        private Reading(Map<String, Integer> footnoteNumbers,
                        BiConsumer<com.vladsch.flexmark.util.ast.Document, Integer> segments,
                        List<String> texts, List<com.vladsch.flexmark.util.ast.Document> parsed) {
            this.footnoteNumbers = footnoteNumbers;
            this.segments = segments;
            this.texts = texts;
            this.parsed = parsed;
            this.mapped = new ArrayList<>();
        }

        /** The reading that maps, over this reading's trees. */
        Reading mapping(BiConsumer<com.vladsch.flexmark.util.ast.Document, Integer> segments) {
            return new Reading(footnoteNumbers, segments, texts, parsed);
        }

        com.vladsch.flexmark.util.ast.Document parse(String text) {
            if (segments != null && !parsed.isEmpty()) {
                // The two readings walk the same text the same way: a parse the first reading did
                // not make would be a tree without the shared definitions.
                if (next >= parsed.size() || !texts.get(next).equals(text)) {
                    throw new IllegalStateException("the second reading parsed another text");
                }
                return parsed.get(next++);
            }
            com.vladsch.flexmark.util.ast.Document tree = parser.parse(text);
            if (segments == null) {
                texts.add(text);
                parsed.add(tree);
            }
            return tree;
        }

        List<MarkdownNode> map(com.vladsch.flexmark.util.ast.Document tree, int firstLine) {
            if (segments == null) {
                mapped.add(tree);
                return List.of();
            }
            List<MarkdownNode> nodes = mapper.mapSegment(tree, footnoteNumbers);
            segments.accept(tree, firstLine);
            return nodes;
        }

        /**
         * Gives every mapped tree the document's link reference definitions, as Markdown reads them
         * on the whole document: one repository, shared by all the trees, that holds for each label
         * the first definition in document order, whichever segment holds it, a block's content
         * included. A tree's own later definition of a label an earlier segment defines no longer
         * counts, as a second definition does not without blocks. Flexmark leaves text in code out
         * of its definitions, and a definition stays where it stands, a node that shows nothing.
         * Nothing changes when the segments define no label, or when the text holds no block.
         */
        void shareDefinitions() {
            if (mapped.size() < 2) {
                return;
            }
            // One repository for every tree: the trees are parsed with the same options, so their
            // labels are normalised alike, and sharing it costs one step per tree, not one per
            // tree and label.
            ReferenceRepository first = new ReferenceRepository(mapped.get(0));
            for (com.vladsch.flexmark.util.ast.Document tree : mapped) {
                for (Map.Entry<String, Reference> definition : Parser.REFERENCES.get(tree).entrySet()) {
                    first.putIfAbsent(definition.getKey(), definition.getValue());
                }
            }
            if (first.isEmpty()) {
                return;
            }
            for (com.vladsch.flexmark.util.ast.Document tree : mapped) {
                tree.set(Parser.REFERENCES, first);
            }
        }
    }
}
