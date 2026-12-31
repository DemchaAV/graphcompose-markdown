package io.github.demchaav.markdown.autolink;

import com.vladsch.flexmark.ext.autolink.AutolinkExtension;
import com.vladsch.flexmark.parser.Parser;
import com.vladsch.flexmark.util.data.MutableDataSet;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.LinkRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * An HTML entity next to a bare address is never lost: right after the address it stays in the
 * text beside the link (GFM: a trailing entity reference is not part of the autolink); inside the
 * address it is decoded in the visible text and in the target, as in GFM. Read back from the PDF
 * and the DOCX.
 */
class EntityAutolinkTest {

    /** Entity source, and what it reads as. */
    private static final List<String[]> ENTITIES = List.of(
            new String[]{"&amp;", "&"}, new String[]{"&#38;", "&"}, new String[]{"&#x26;", "&"},
            new String[]{"&copy;", "©"}, new String[]{"&nbsp;", "\u00A0"}, new String[]{"&lt;", "<"});

    /** Address, and its link target. */
    private static final List<String[]> ADDRESSES = List.of(
            new String[]{"https://example.com", "https://example.com"},
            new String[]{"www.example.com", "http://www.example.com"},
            new String[]{"me@example.com", "mailto:me@example.com"});

    /** Where the address stands: the Markdown around it, and the text read back around it. */
    private static final List<String[]> PLACES = List.of(
            new String[]{"paragraph", "%s x", "%s x"},
            new String[]{"list", "- %s x", "%s x"},
            new String[]{"table", "| h |\n|---|\n| %s x |", "%s x"},
            new String[]{"heading", "# %s x", "%s x"},
            new String[]{"quote", "> %s x", "%s x"},
            new String[]{"emphasis", "*%s* x", "%s x"});

    static Stream<Arguments> matrix() {
        List<Arguments> cases = new ArrayList<>();
        for (String[] entity : ENTITIES) {
            for (String[] address : ADDRESSES) {
                for (int count = 1; count <= 2; count++) {
                    for (String[] place : PLACES) {
                        cases.add(Arguments.of(place[0], entity[0].repeat(count), entity[1].repeat(count),
                                address[0], address[1], place[1], place[2]));
                    }
                }
            }
        }
        return cases.stream();
    }

    @ParameterizedTest(name = "{0}: {3}{1}")
    @MethodSource("matrix")
    void anEntityRightAfterAnAddressStaysAfterTheLink(String place, String entity, String reads, String address,
                                                      String target, String markdown, String text) {
        ReadBack out = ReadBack.of(String.format(markdown, address + entity));
        String expected = spaces(String.format(text, address + reads));

        assertThat(spaces(out.pdfText())).as("PDF text").contains(expected);
        assertThat(spaces(out.docxText())).as("DOCX text").contains(expected);
        assertThat(out.pdfLinks()).as("PDF links").containsExactly(target);
        assertThat(out.docxLinks()).as("DOCX links").containsExactly(target);
    }

    @Test
    void anEntityInsideAQueryIsDecodedInTheTextAndTheTarget() {
        ReadBack https = ReadBack.of("see https://example.com/?a=1&amp;b=2 x");
        ReadBack www = ReadBack.of("see www.example.com/?a=1&#38;b=2 x");

        assertThat(https.pdfText()).isEqualTo("see https://example.com/?a=1&b=2 x");
        assertThat(https.docxText()).isEqualTo("see https://example.com/?a=1&b=2 x");
        assertThat(https.pdfLinks()).containsExactly("https://example.com/?a=1&b=2");
        assertThat(https.docxLinks()).containsExactly("https://example.com/?a=1&b=2");
        assertThat(www.pdfText()).isEqualTo("see www.example.com/?a=1&b=2 x");
        assertThat(www.pdfLinks()).containsExactly("http://www.example.com/?a=1&b=2");
        assertThat(www.docxLinks()).containsExactly("http://www.example.com/?a=1&b=2");
    }

    @Test
    void anEntityBetweenAddressCharsIsPartOfTheAddress() {
        assertThat(inlines("https://example.com&amp;x y")).containsExactly(
                link("https://example.com&x", "https://example.com&x"), new TextRun(" y"));
        assertThat(inlines("https://example.com/a&copy;b y")).first()
                .isEqualTo(link("https://example.com/a©b", "https://example.com/a©b"));
    }

    @Test
    void anEntityThatReadsAsASpaceEndsTheAddress() {
        ReadBack out = ReadBack.of("see https://example.com&nbsp;x y");

        assertThat(out.pdfLinks()).containsExactly("https://example.com");
        assertThat(out.docxLinks()).containsExactly("https://example.com");
        assertThat(spaces(out.pdfText())).isEqualTo("see https://example.com x y");
    }

    @Test
    void punctuationBeforeAnEntityThatEndsTheAddressIsNotPartOfIt() {
        // Cut at the entity, the address ends as it would at the end of the text.
        ReadBack out = ReadBack.of("see https://example.com.&nbsp;Next, https://example.com/a,&nbsp;then"
                + " and https://example.com/x.&amp; y");

        assertThat(out.pdfLinks()).containsExactly(
                "https://example.com", "https://example.com/a", "https://example.com/x");
        assertThat(out.docxLinks()).containsExactly(
                "https://example.com", "https://example.com/a", "https://example.com/x");
        assertThat(spaces(out.pdfText())).isEqualTo(
                "see https://example.com. Next, https://example.com/a, then and https://example.com/x.& y");
    }

    @Test
    void punctuationBeforeACutEntityIsDroppedWhenTheRestIsNotAnAddressAlone() {
        ReadBack out = ReadBack.of("see www.ab.&amp; x");

        assertThat(out.pdfLinks()).containsExactly("http://www.ab");
        assertThat(out.pdfText()).isEqualTo("see www.ab.& x");
    }

    @Test
    void anEntityTheMapperKeepsRawIsReadAsTheScannerReadIt() {
        ReadBack out = ReadBack.of("https://example.com/caf&eacute;s x");

        // (A PDF URI action holds ASCII only, so the target is read back from the DOCX.)
        assertThat(out.docxLinks()).containsExactly("https://example.com/caf\u00E9s");
        assertThat(out.pdfText()).isEqualTo("https://example.com/caf\u00E9s x");
    }

    @Test
    void anEntityThatReadsAsALetterAtTheEndStaysInTheAddress() {
        // The reader sees "example.com": the link must lead there, not to "example.co".
        ReadBack out = ReadBack.of("mail@example.co&#109; or https://example.co&#109; x");

        assertThat(out.pdfLinks()).containsExactly("mailto:mail@example.com", "https://example.com");
        assertThat(out.docxLinks()).containsExactly("mailto:mail@example.com", "https://example.com");
        assertThat(out.pdfText()).isEqualTo("mail@example.com or https://example.com x");
    }

    @Test
    void theWholeAddressStaysWhenAHexEntityFollowsIt() {
        // flexmark's extension dropped the whole address here, leaving "x  y".
        ReadBack out = ReadBack.of("x https://example.com&#x26; y");

        assertThat(out.pdfText()).isEqualTo("x https://example.com& y");
        assertThat(out.docxText()).isEqualTo("x https://example.com& y");
        assertThat(out.pdfLinks()).containsExactly("https://example.com");
    }

    @Test
    void aTrailingEntityLikeNameIsNotPartOfTheLink() {
        // GFM: "www.a.bc&hl;" links "www.a.bc" and leaves "&hl;" as text. The mapper shows a name it
        // does not know as typed.
        assertThat(inlines("www.example.com&hl; x")).containsExactly(
                link("http://www.example.com", "www.example.com"), new TextRun("&hl;"), new TextRun(" x"));
    }

    @Test
    void anEntityBeforeAnAddressStaysBeforeIt() {
        assertThat(inlines("&copy;https://example.com x")).containsExactly(
                new TextRun("©"), link("https://example.com", "https://example.com"), new TextRun(" x"));
        assertThat(inlines("&amp;www.example.com x")).containsExactly(
                new TextRun("&"), link("http://www.example.com", "www.example.com"), new TextRun(" x"));
        // An e-mail's local part may hold "&", so the scanner would start the address at the entity.
        assertThat(inlines("(&amp;me@example.com)")).containsExactly(
                new TextRun("("), new TextRun("&"), link("mailto:me@example.com", "me@example.com"), new TextRun(")"));
        assertThat(inlines("https://a.example (&amp;me@example.com)")).containsExactly(
                link("https://a.example", "https://a.example"), new TextRun(" ("), new TextRun("&"),
                link("mailto:me@example.com", "me@example.com"), new TextRun(")"));
    }

    @Test
    void anEntityBetweenTwoAddressesStaysBetweenThem() {
        assertThat(inlines("https://a.example&lt;https://b.example")).containsExactly(
                link("https://a.example", "https://a.example"), new TextRun("<"),
                link("https://b.example", "https://b.example"));
    }

    @Test
    void anEntityAtTheEndOfTheTextAndBeforeALineBreakIsKept() {
        assertThat(inlines("https://example.com&amp;")).containsExactly(
                link("https://example.com", "https://example.com"), new TextRun("&"));
        assertThat(inlines("https://example.com&amp;\nnext")).hasSize(4).element(1).isEqualTo(new TextRun("&"));
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void smartPunctuationOnOrOffKeepsTheEntity(boolean smart) {
        MarkdownComposer composer = MarkdownComposer.builder().theme(DefaultMarkdownTheme.light())
                .smartPunctuation(smart).build();
        MarkdownDocument doc = composer.render("https://example.com&amp; x -- www.a.bc&copy;").document();

        assertThat(text(((ParagraphNode) doc.blocks().get(0)).content()))
                .isEqualTo("https://example.com& x " + (smart ? "–" : "--") + " www.a.bc©");
    }

    @Test
    void diagnosticLinesAreTheSameAsWithFlexmarksAutolinker() {
        String markdown = "https://a.example&amp; <u>x</u>\n\nwww.c.example&copy; $y$\n\n"
                + "![m&amp;](missing.png) me@e.example&lt;<b>z</b>\n";
        MarkdownComposer composer = MarkdownComposer.create(DefaultMarkdownTheme.light());

        List<String> lines = composer.render(markdown).diagnostics().stream().map(EntityAutolinkTest::where).toList();
        MutableDataSet options = new MutableDataSet().set(Parser.EXTENSIONS, List.of(AutolinkExtension.create()));
        List<String> before = composer.render(Parser.builder(options).build().parse(markdown)).diagnostics().stream()
                .map(EntityAutolinkTest::where).toList();

        assertThat(lines).isNotEmpty().allMatch(line -> line.contains("line=OptionalInt[")).isEqualTo(before);
    }

    @Test
    void aTreeParsedWithFlexmarksAutolinkerRendersAsBefore() {
        // render(Document) maps flexmark's own AutoLink and MailLink nodes as it always did. The
        // entity those nodes have already lost cannot be brought back there.
        MutableDataSet options = new MutableDataSet().set(Parser.EXTENSIONS, List.of(AutolinkExtension.create()));
        var tree = Parser.builder(options).build().parse("a https://example.com b www.example.org c me@example.com");
        MarkdownDocument doc = MarkdownComposer.create(DefaultMarkdownTheme.light()).render(tree).document();

        assertThat(((ParagraphNode) doc.blocks().get(0)).content()).filteredOn(LinkRun.class::isInstance)
                .extracting(n -> ((LinkRun) n).url())
                .containsExactly("https://example.com", "http://www.example.org", "mailto:me@example.com");
    }

    private static String where(MarkdownDiagnostic diagnostic) {
        return diagnostic.toString();
    }

    private static List<InlineNode> inlines(String markdown) {
        MarkdownDocument doc = MarkdownComposer.create(DefaultMarkdownTheme.light()).render(markdown).document();
        return ((ParagraphNode) doc.blocks().get(0)).content();
    }

    private static LinkRun link(String url, String text) {
        return new LinkRun(url, null, List.of(new TextRun(text)));
    }

    private static String text(List<InlineNode> inlines) {
        StringBuilder out = new StringBuilder();
        for (InlineNode node : inlines) {
            if (node instanceof TextRun run) {
                out.append(run.text());
            } else if (node instanceof LinkRun link) {
                out.append(text(link.children()));
            }
        }
        return out.toString();
    }

    private static String spaces(String text) {
        return text.replace('\u00A0', ' ');
    }
}
