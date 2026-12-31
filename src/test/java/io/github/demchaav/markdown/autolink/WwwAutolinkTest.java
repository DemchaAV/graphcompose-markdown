package io.github.demchaav.markdown.autolink;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.model.ImageNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.LinkRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A bare {@code www.} address (GFM's extended www autolink) is a link to {@code http://} and the
 * address, in the PDF and in the DOCX, while what the reader sees stays the address as typed: in
 * the text, a heading's outline entry and slug, a table cell, a list item and an image's alt text.
 * What autolink-java does not link stays text, and an address that is not a bare autolink (in
 * code, in a link's text, with a scheme) keeps its own target.
 */
class WwwAutolinkTest {

    private static List<InlineNode> inlines(String markdown) {
        MarkdownDocument doc = MarkdownComposer.create(DefaultMarkdownTheme.light()).render(markdown).document();
        return ((ParagraphNode) doc.blocks().get(0)).content();
    }

    private static List<LinkRun> links(String markdown) {
        return inlines(markdown).stream().filter(LinkRun.class::isInstance).map(LinkRun.class::cast).toList();
    }

    @Test
    void aWwwAddressLinksToHttpAndKeepsItsTextInPdfAndDocx() {
        ReadBack out = ReadBack.of("See www.example.org today.");

        assertThat(out.pdfLinks()).containsExactly("http://www.example.org");
        assertThat(out.docxLinks()).containsExactly("http://www.example.org");
        assertThat(out.pdfText()).isEqualTo("See www.example.org today.");
        assertThat(out.docxText()).isEqualTo("See www.example.org today.");
    }

    @Test
    void theModelKeepsTheTypedAddressAsTheVisibleText() {
        assertThat(links("See www.example.org today.")).containsExactly(
                new LinkRun("http://www.example.org", null, List.of(new TextRun("www.example.org"))));
    }

    @Test
    void aFinalFullStopOrClosingBracketIsNotPartOfTheLink() {
        assertThat(links("See www.example.org.")).extracting(LinkRun::url).containsExactly("http://www.example.org");
        assertThat(links("(www.example.org)")).extracting(LinkRun::url).containsExactly("http://www.example.org");
        assertThat(inlines("(www.example.org)")).last().isEqualTo(new TextRun(")"));
    }

    @Test
    void aPathQueryAndClosingBracketAfterAnAddress() {
        ReadBack out = ReadBack.of("(see www.example.com/a/b?q=1&r=2)");

        assertThat(out.pdfLinks()).containsExactly("http://www.example.com/a/b?q=1&r=2");
        assertThat(out.docxLinks()).containsExactly("http://www.example.com/a/b?q=1&r=2");
        assertThat(out.pdfText()).isEqualTo("(see www.example.com/a/b?q=1&r=2)");
    }

    @Test
    void anAddressWithAPortLinksToHttpToo() {
        // www.example.com: would read as a URI scheme; the address is still a bare www. address.
        ReadBack out = ReadBack.of("see www.example.com:8080/p x");

        assertThat(out.pdfLinks()).containsExactly("http://www.example.com:8080/p");
        assertThat(out.docxLinks()).containsExactly("http://www.example.com:8080/p");
        assertThat(out.pdfText()).isEqualTo("see www.example.com:8080/p x");
        assertThat(out.docxText()).isEqualTo("see www.example.com:8080/p x");
    }

    @Test
    void anAddressInAngleBracketsLinksInsideTheBracketsThatStayText() {
        // CommonMark's <...> autolink needs a scheme, so the brackets are text and the address
        // inside them is the extended autolink, as in GFM.
        ReadBack out = ReadBack.of("<www.example.com> x");

        assertThat(out.pdfLinks()).containsExactly("http://www.example.com");
        assertThat(out.docxLinks()).containsExactly("http://www.example.com");
        assertThat(out.pdfText()).isEqualTo("<www.example.com> x");
        assertThat(out.docxText()).isEqualTo("<www.example.com> x");
    }

    @Test
    void aHeadingKeepsTheAddressInItsOutlineEntryAndSlug() {
        ReadBack out = ReadBack.of("# See www.example.org\n\n[back](#see-wwwexampleorg)");

        assertThat(out.pdfOutline()).containsExactly("See www.example.org");
        assertThat(out.pdfLinks()).containsExactly("http://www.example.org");
        assertThat(out.docxLinks()).containsExactly("http://www.example.org");
        // The DOCX names the bookmark after the slug with '_' for '-'; http:// would have made it see_httpwwwexampleorg.
        assertThat(out.docxBookmarks()).contains("see_wwwexampleorg");
        assertThat(out.docxAnchors()).containsExactly("see_wwwexampleorg");
    }

    @Test
    void aTableCellAndAListItemLinkTheAddress() {
        ReadBack table = ReadBack.of("| a | b |\n|---|---|\n| www.example.org | c |");
        ReadBack list = ReadBack.of("- item www.example.org");

        assertThat(table.pdfLinks()).containsExactly("http://www.example.org");
        assertThat(table.docxLinks()).containsExactly("http://www.example.org");
        assertThat(table.pdfText()).contains("www.example.org").doesNotContain("http");
        assertThat(list.pdfLinks()).containsExactly("http://www.example.org");
        assertThat(list.docxLinks()).containsExactly("http://www.example.org");
        assertThat(list.pdfText()).isEqualTo("item www.example.org");
    }

    @Test
    void anImageAltKeepsTheAddressAsTyped() {
        MarkdownDocument doc = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render("![alt www.example.org](x.png)").document();

        assertThat(((ImageNode) doc.blocks().get(0)).alt()).isEqualTo("alt www.example.org");
    }

    @ParameterizedTest
    @ValueSource(strings = {"www. alone", "www without a dot", "awww.example.com x", "WWW.EXAMPLE.COM x"})
    void whatAutolinkJavaDoesNotLinkStaysText(String markdown) {
        // Upper-case WWW. is not an extended autolink in GFM either (cmark-gfm matches "www." exactly).
        ReadBack out = ReadBack.of(markdown);

        assertThat(links(markdown)).isEmpty();
        assertThat(out.pdfLinks()).isEmpty();
        assertThat(out.docxLinks()).isEmpty();
        assertThat(out.pdfText()).isEqualTo(markdown);
    }

    @Test
    void anEmailWhoseDomainStartsWithWwwStaysAnEmail() {
        assertThat(links("foo@www.example.com x")).extracting(LinkRun::url)
                .containsExactly("mailto:foo@www.example.com");
    }

    @Test
    void anAddressInALinksTextKeepsTheLinksOwnTarget() {
        ReadBack out = ReadBack.of("[www.example.com](https://other.test) x");

        assertThat(out.pdfLinks()).containsExactly("https://other.test");
        assertThat(out.docxLinks()).containsExactly("https://other.test");
    }

    @Test
    void anAddressInCodeIsNotALink() {
        ReadBack out = ReadBack.of("`www.example.com` in code");

        assertThat(out.pdfLinks()).isEmpty();
        assertThat(out.docxLinks()).isEmpty();
    }

    @Test
    void anAutolinkWithASchemeKeepsItsTarget() {
        assertThat(links("https://example.com x")).extracting(LinkRun::url).containsExactly("https://example.com");
        assertThat(links("<https://example.com> x")).extracting(LinkRun::url).containsExactly("https://example.com");
        // A CommonMark autolink whose scheme begins with "www." already has a scheme: no http:// is added.
        assertThat(links("<www.x:y> x")).extracting(LinkRun::url).containsExactly("www.x:y");
    }
}
