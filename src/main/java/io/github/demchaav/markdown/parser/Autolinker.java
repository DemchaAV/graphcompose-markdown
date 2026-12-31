package io.github.demchaav.markdown.parser;

import com.vladsch.flexmark.ast.AutoLink;
import com.vladsch.flexmark.ast.HtmlEntity;
import com.vladsch.flexmark.ast.MailLink;
import com.vladsch.flexmark.ast.Text;
import com.vladsch.flexmark.util.ast.DoNotDecorate;
import com.vladsch.flexmark.util.ast.DoNotLinkDecorate;
import com.vladsch.flexmark.util.ast.Document;
import com.vladsch.flexmark.util.ast.Node;
import com.vladsch.flexmark.util.ast.TypographicText;
import com.vladsch.flexmark.util.sequence.BasedSequence;
import com.vladsch.flexmark.util.sequence.Escaping;
import com.vladsch.flexmark.util.sequence.ReplacedTextMapper;
import org.nibor.autolink.LinkExtractor;
import org.nibor.autolink.LinkSpan;
import org.nibor.autolink.LinkType;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Turns the bare addresses in a parsed document's text into links: a URL with a scheme, a
 * {@code www.} address and an e-mail address, as autolink-java finds them (GFM's extended
 * autolinks). It does the work of flexmark's {@code AutolinkExtension} and builds the same
 * {@link AutoLink} and {@link MailLink} nodes, but it maps every position back to the source
 * itself, so an HTML entity next to or inside an address is never lost.
 *
 * <p>A text node is read together with the entity and typographic nodes right after it and the
 * text between them, as one string (escapes removed and entities decoded, so the scanner sees
 * what the reader sees). Every address found there becomes a link node over its own source span:
 * the text pieces it covers become its children, and an entity it covers moves under it
 * unchanged, so the mapper can show the entity decoded in the visible text and the target. An
 * entity at either end of an address is not part of it (GFM's rule for a trailing entity
 * reference): it keeps its own node next to the link. Everything outside the addresses keeps its
 * own node. Code, links, images and other nodes flexmark marks as not to be decorated are left
 * alone.</p>
 *
 * <p>Which addresses are found follows flexmark's extension, so every address it linked is
 * linked the same: the run belongs to its first text node and links nothing when no address
 * starts there; a later text node of the run that no address touched is read again from its own
 * start; a typographic quote an address runs into is taken as typed; an escaping backslash right
 * before an address is dropped; a scheme alone ({@code https://}) is linked.</p>
 */
final class Autolinker {

    // A scheme alone ("https://" before a space or the end) is linked as it is, as flexmark did.
    private static final Pattern URI_PREFIX = Pattern.compile("\\b([a-z][a-z0-9+.-]*://)(?:\\s|$)");

    private static final LinkExtractor EXTRACTOR = LinkExtractor.builder()
            .linkTypes(EnumSet.of(LinkType.URL, LinkType.WWW, LinkType.EMAIL))
            .build();

    private Autolinker() {
    }

    /**
     * Links every bare address in the document, in place.
     *
     * @param document the parsed document
     */
    static void link(Document document) {
        visit(document);
    }

    private static void visit(Node parent) {
        Node child = parent.getFirstChild();
        while (child != null) {
            if (child instanceof DoNotDecorate || child instanceof DoNotLinkDecorate) {
                child = child.getNext();
            } else if (child instanceof Text) {
                child = linkRun(child);
            } else {
                visit(child);
                child = child.getNext();
            }
        }
    }

    /** The run of nodes read together with a text node: the entities and typographic marks right after it. */
    private static List<Node> run(Node first) {
        List<Node> run = new ArrayList<>();
        run.add(first);
        Node next = first.getNext();
        if (!(next instanceof TypographicText || next instanceof HtmlEntity)) {
            return run;
        }
        BasedSequence last = first.getChars();
        while (next instanceof TypographicText || next instanceof HtmlEntity || next instanceof Text) {
            BasedSequence chars = next.getChars();
            if (!chars.isContinuationOf(last) || chars.startsWith(" ") || last.endsWith(" ")) {
                break;
            }
            run.add(next);
            last = chars;
            next = next.getNext();
        }
        return run;
    }

    /**
     * Links the addresses of the run that starts at {@code first}.
     *
     * @return the node after the run
     */
    private static Node linkRun(Node first) {
        List<Node> run = run(first);
        Node after = run.get(run.size() - 1).getNext();

        // The string the scanner reads, and for each of its chars the source span it stands for
        // and the run node it comes from.
        StringBuilder literal = new StringBuilder();
        List<int[]> spans = new ArrayList<>();
        int[] nodeStart = new int[run.size()];
        for (int n = 0; n < run.size(); n++) {
            nodeStart[n] = literal.length();
            Node node = run.get(n);
            BasedSequence chars = node.getChars();
            int start = chars.getStartOffset();
            if (node instanceof HtmlEntity) {
                String decoded = Escaping.unescapeString(chars);
                for (int i = 0; i < decoded.length(); i++) {
                    literal.append(decoded.charAt(i));
                    spans.add(new int[]{start, chars.getEndOffset(), n});
                }
            } else {
                ReplacedTextMapper mapper = new ReplacedTextMapper(chars);
                BasedSequence unescaped = Escaping.unescape(chars, mapper);
                for (int i = 0; i < unescaped.length(); i++) {
                    literal.append(unescaped.charAt(i));
                    spans.add(new int[]{start + mapper.originalOffset(i), start + mapper.originalOffset(i + 1), n});
                }
            }
        }

        // {source start, source end, 1 for e-mail, first run node, last run node, start of what is dropped before it}
        List<int[]> links = new ArrayList<>();
        BasedSequence source = first.getChars().getBaseSequence();
        for (LinkSpan span : spans(literal)) {
            int begin = span.getBeginIndex();
            // A scheme alone is found with the char after it ("https:// "): drop trailing whitespace.
            int end = begin + BasedSequence.of(literal.substring(begin, span.getEndIndex())).trimEnd().length();
            for (int cut = end; ; cut = end) {
                // An entity that reads as a space (&nbsp;) ends the address: the reader sees two words.
                for (int i = begin; i < end; i++) {
                    if (run.get(spans.get(i)[2]) instanceof HtmlEntity && Character.isSpaceChar(literal.charAt(i))) {
                        end = firstOfSameChar(spans, i);
                        break;
                    }
                }
                // An entity at either end is not part of the address (GFM: a trailing entity reference),
                // unless it reads as letters or digits (&#109;), which the reader takes as the address's own.
                while (end > begin && isMark(run, spans, literal, end - 1)) {
                    end = firstOfSameChar(spans, end - 1);
                }
                if (end == cut || end == begin) {
                    break;
                }
                // Cut at an entity: what now ends the address is trimmed as the scanner trims an end
                // ("https://a.example.&nbsp;b" links "https://a.example", not its full stop).
                end = rescan(literal, begin, end);
            }
            while (begin < end && isMark(run, spans, literal, begin)) {
                begin = lastOfSameChar(spans, begin) + 1;
            }
            if (begin < end) {
                // An address that starts with an escaped char starts at the char: the backslash
                // before it is dropped, as flexmark's extension did ("\_a@b.co" links "_a@b.co").
                int from = spans.get(begin)[0];
                int own = source.charAt(from) == '\\' && literal.charAt(begin) != '\\' ? from + 1 : from;
                links.add(new int[]{own, spans.get(end - 1)[1], span.getType() == LinkType.EMAIL ? 1 : 0,
                        spans.get(begin)[2], spans.get(end - 1)[2], from});
            }
        }
        // In source order, and a link that overlaps an earlier one is dropped (a bare scheme can).
        links.sort(Comparator.comparingInt(link -> link[0]));
        for (int i = 1; i < links.size(); ) {
            if (links.get(i)[5] < links.get(i - 1)[1]) {
                links.remove(i);
            } else {
                i++;
            }
        }
        // The run belongs to its first node: when no address starts there, the run links nothing
        // and its later nodes are read from their own start, as flexmark's extension did, so
        // every address is found where it was before.
        if (!links.isEmpty() && links.get(0)[3] != 0) {
            links.clear();
        }
        if (!links.isEmpty()) {
            replace(run, links, after);
        }
        // As with flexmark's extension, a text node of the run that no address touched is read
        // again from its own start ("...www.a.bc" links the address the run's "..." hid), and a
        // typographic quote kept whole holds text of its own, read on its own.
        // Only where an address can still start: a scheme's ':', an e-mail's '@' or a 'w' lies ahead.
        int lastTrigger = Math.max(literal.lastIndexOf(":"), Math.max(literal.lastIndexOf("@"), literal.lastIndexOf("w")));
        for (int n = 1; n < run.size(); n++) {
            Node node = run.get(n);
            if (node.getParent() == null) {
                continue;
            }
            if (node instanceof Text && nodeStart[n] <= lastTrigger) {
                return node;
            }
            if (node.hasChildren()) {
                visit(node);
            }
        }
        return after;
    }

    /**
     * The end of the address that starts at {@code begin} and was cut at {@code end}, as the scanner
     * ends it when the text stops there (trailing punctuation and unbalanced closers dropped).
     */
    private static int rescan(CharSequence literal, int begin, int end) {
        String rest = literal.subSequence(begin, end).toString();
        for (LinkSpan span : EXTRACTOR.extractLinks(rest)) {
            if (span.getBeginIndex() == 0) {
                return begin + span.getEndIndex();
            }
        }
        // Nothing left the scanner would link alone ("www.ab."): still drop the punctuation it trims.
        while (end > begin + 1 && ".,:;!?".indexOf(literal.charAt(end - 1)) >= 0) {
            end--;
        }
        return end;
    }

    /** Whether the char at {@code index} comes from an entity that does not read as letters or digits alone. */
    private static boolean isMark(List<Node> run, List<int[]> spans, CharSequence literal, int index) {
        if (!(run.get(spans.get(index)[2]) instanceof HtmlEntity)) {
            return false;
        }
        for (int i = firstOfSameChar(spans, index); i <= lastOfSameChar(spans, index); i++) {
            if (!Character.isLetterOrDigit(literal.charAt(i))) {
                return true;
            }
        }
        return false;
    }

    /** The first index of the chars that come from the same entity as the char at {@code index}. */
    private static int firstOfSameChar(List<int[]> spans, int index) {
        int node = spans.get(index)[2];
        while (index > 0 && spans.get(index - 1)[2] == node) {
            index--;
        }
        return index;
    }

    private static int lastOfSameChar(List<int[]> spans, int index) {
        int node = spans.get(index)[2];
        while (index + 1 < spans.size() && spans.get(index + 1)[2] == node) {
            index++;
        }
        return index;
    }

    /** What autolink-java finds, plus a bare scheme ({@code https://} alone) where nothing else covers it. */
    private static List<LinkSpan> spans(CharSequence literal) {
        List<LinkSpan> links = new ArrayList<>();
        for (LinkSpan link : EXTRACTOR.extractLinks(literal)) {
            links.add(link);
        }
        Matcher matcher = URI_PREFIX.matcher(literal);
        while (matcher.find()) {
            int start = matcher.start(1);
            int end = matcher.end(1);
            int at = links.size();
            boolean covered = false;
            for (int i = 0; i < links.size(); i++) {
                LinkSpan link = links.get(i);
                if (end < link.getBeginIndex()) {
                    at = i;
                    break;
                }
                if (start >= link.getBeginIndex() && end <= link.getEndIndex()) {
                    covered = true;
                    break;
                }
            }
            if (!covered) {
                links.add(at, new Scheme(start, end));
            }
        }
        return links;
    }

    /**
     * Replaces the run with its text pieces, its kept nodes and the new link nodes, in source
     * order. The links are in source order and do not overlap, so one pointer walks them along
     * the run.
     */
    private static void replace(List<Node> run, List<int[]> links, Node after) {
        Node parent = run.get(0).getParent();
        BasedSequence base = run.get(0).getChars();
        List<Node> out = new ArrayList<>();
        Node[] made = new Node[links.size()];
        List<List<Node>> content = new ArrayList<>();
        for (int i = 0; i < links.size(); i++) {
            content.add(new ArrayList<>());
        }
        int link = 0;
        for (Node node : run) {
            int start = node.getStartOffset();
            int end = node.getEndOffset();
            while (link < links.size() && links.get(link)[1] <= start) {
                link++;
            }
            boolean touched = link < links.size() && links.get(link)[5] < end;
            if (!touched) {
                out.add(node); // outside every address: the node stays as it is
            } else if (node instanceof HtmlEntity) {
                emit(link, links, made, out, base); // inside an address: whole, never at its ends
                content.get(link).add(node);
            } else {
                // Text, or a typographic mark an address runs through (it stays as typed, as before)
                for (int at = start; at < end; ) {
                    while (link < links.size() && links.get(link)[1] <= at) {
                        link++;
                    }
                    boolean inside = link < links.size() && links.get(link)[0] <= at;
                    if (!inside && link < links.size() && links.get(link)[5] <= at) {
                        at = Math.min(end, links.get(link)[0]); // the escaping backslash before an address
                        continue;
                    }
                    int stop = !inside && link == links.size() ? end
                            : Math.min(end, links.get(link)[inside ? 1 : 5]);
                    Text piece = new Text(base.baseSubSequence(at, stop));
                    if (inside) {
                        emit(link, links, made, out, base);
                        content.get(link).add(piece);
                    } else {
                        out.add(piece);
                    }
                    at = stop;
                }
            }
        }
        for (Node node : run) {
            node.unlink();
        }
        for (int i = 0; i < links.size(); i++) {
            List<Node> children = content.get(i);
            if (children.stream().anyMatch(HtmlEntity.class::isInstance)) {
                children.forEach(made[i]::appendChild);
            } else {
                made[i].appendChild(new Text(made[i].getChars()));
            }
        }
        for (Node node : out) {
            if (after != null) {
                after.insertBefore(node);
            } else {
                parent.appendChild(node);
            }
        }
    }

    private static void emit(int link, List<int[]> links, Node[] made, List<Node> out, BasedSequence base) {
        if (made[link] != null) {
            return;
        }
        BasedSequence chars = base.baseSubSequence(links.get(link)[0], links.get(link)[1]);
        if (links.get(link)[2] == 1) {
            MailLink mail = new MailLink();
            mail.setText(chars);
            mail.setCharsFromContent();
            made[link] = mail;
        } else {
            AutoLink auto = new AutoLink();
            auto.setText(chars);
            auto.setUrlChars(chars);
            auto.setCharsFromContent();
            made[link] = auto;
        }
        out.add(made[link]);
    }

    /** A bare scheme, linked as flexmark's extension did. */
    private record Scheme(int begin, int end) implements LinkSpan {
        @Override
        public LinkType getType() {
            return LinkType.URL;
        }

        @Override
        public int getBeginIndex() {
            return begin;
        }

        @Override
        public int getEndIndex() {
            return end;
        }
    }
}
