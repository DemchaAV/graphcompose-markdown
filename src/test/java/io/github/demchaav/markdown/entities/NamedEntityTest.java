package io.github.demchaav.markdown.entities;

import io.github.demchaav.markdown.autolink.ReadBack;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.ImageNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.util.List;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A named HTML entity reads as its character wherever Markdown text is drawn, for every name in
 * the HTML5 table (flexmark's), as on GitHub: a paragraph, a heading and its anchor, a table cell,
 * a link's text, an image's alt text, a footnote's note and the literal brackets of an undefined
 * reference. An unknown name stays as typed, and so does an entity in code. Read back from the PDF
 * and the DOCX.
 */
class NamedEntityTest {

    private final FlexmarkMarkdownParser parser = new FlexmarkMarkdownParser();
    private final FlexmarkAstMapper mapper = new FlexmarkAstMapper();

    // ------------------------------------------------------------ the names

    /** The eighteen names the library knew before the HTML5 table, each with the exact characters it gave. */
    @ParameterizedTest(name = "&{0};")
    @CsvSource(delimiter = '|', value = {
            "amp|0026", "lt|003C", "gt|003E", "quot|0022", "apos|0027", "nbsp|00A0",
            "copy|00A9", "reg|00AE", "trade|2122", "mdash|2014", "ndash|2013", "hellip|2026",
            "lsquo|2018", "rsquo|2019", "ldquo|201C", "rdquo|201D", "laquo|00AB", "raquo|00BB"})
    void theEighteenNamesKnownBeforeReadAsTheyDid(String name, String codePoint) {
        String expected = new String(Character.toChars(Integer.parseInt(codePoint, 16)));

        assertThat(paragraphText("a&" + name + ";b")).isEqualTo("a" + expected + "b");
    }

    @ParameterizedTest(name = "&{0};")
    @CsvSource(delimiter = '|', value = {
            "euro|20AC", "eacute|00E9", "Eacute|00C9", "frac12|00BD", "AElig|00C6",
            "ThinSpace|2009", "Aopf|1D538", "AMP|0026", "fjlig|0066 006A", "NotEqualTilde|2242 0338",
            // a tab (flexmark's table has no value for it) and a line feed both read as a space
            "Tab|0020", "NewLine|0020"})
    void everyHtml5NameReadsAsItsCharacters(String name, String codePoints) {
        String expected = java.util.Arrays.stream(codePoints.split(" "))
                .map(cp -> new String(Character.toChars(Integer.parseInt(cp, 16))))
                .collect(Collectors.joining());

        assertThat(paragraphText("a&" + name + ";b")).isEqualTo("a" + expected + "b");
    }

    @Test
    void anUnknownNameAndAnUnterminatedOneStayAsTyped() {
        assertThat(paragraphText("a &unknownname; b &euro c")).isEqualTo("a &unknownname; b &euro c");
    }

    @Test
    void numericEntitiesReadAsBefore() {
        assertThat(paragraphText("&#8364; &#x20AC; &#X20AC; &#169;")).isEqualTo("€ € € ©");
    }

    // ------------------------------------------------------------ every place, in the PDF and the DOCX

    @ParameterizedTest(name = "{0}")
    @CsvSource(delimiter = '|', value = {
            "paragraph|P &euro; &eacute; &frac12; &AElig; &fjlig;ord|P € é ½ Æ fjord",
            "heading|# H &euro; &eacute;|H € é",
            "table cell|'| a &euro; |\\n|---|\\n| &eacute; c |'|a €\\né c",
            "link text|[link &euro; &eacute;](https://example.com)|link € é",
            "image alt|![alt &euro; &eacute;](missing.png)|alt € é",
            "undefined reference|x [&euro;] [&nbsp;] [&eacute;][missing] y|x [€] [\u00A0] [é][missing] y",
            "undefined reference image|x ![&euro;][missing] y|x ![€][missing] y",
            "undefined footnote reference|x [^&euro;] y ![a [^&eacute;] b](missing.png)|x [^€] y",
            "undefined reference in alt|![a [&euro;] b](missing.png)|a [€] b",
            "tab and line feed|x&Tab;y&NewLine;z &euro;|x y z €",
            "quote|> q &euro; &eacute;|q € é",
            "list item|- i &euro; &eacute;|i € é",
            "footnote note|'Body[^1].\\n\\n[^1]: note &euro; &eacute;'|note € é"})
    void aNamedEntityReadsAsItsCharacterInEveryPlace(String place, String markdown, String expected) {
        ReadBack out = ReadBack.of(lines(markdown));

        // the PDF's text layer gives a no-break space back as a space; the DOCX keeps U+00A0
        assertThat(out.pdfText()).as("PDF text").contains(lines(expected).replace('\u00A0', ' '));
        assertThat(out.docxText()).as("DOCX text").contains(lines(expected));
        assertThat(out.pdfText() + out.docxText()).as("nothing left as typed").doesNotContain("&euro;", "&eacute;");
    }

    @Test
    void theAltTextOfAnImageHoldsTheCharacter() {
        MarkdownDocument doc = mapper.map(parser.parse("![alt &euro; &Aopf; [&eacute;]](x.png)"));

        assertThat(((ImageNode) doc.blocks().get(0)).alt()).isEqualTo("alt € \uD835\uDD38 [é]");
    }

    @Test
    void aHeadingsAnchorIsMadeFromTheCharacter() {
        // GitHub slugs "Price € é" as price--é (the symbol dropped, the letter kept), so a link to
        // #price--é leads to the heading: the DOCX link's anchor is the heading's bookmark.
        ReadBack out = ReadBack.of("# Price &euro; &eacute;\n\n[to](#price--é)");

        assertThat(out.docxAnchors()).hasSize(1);
        assertThat(out.docxBookmarks()).contains(out.docxAnchors().get(0));
        assertThat(out.docxAnchors().get(0)).contains("é").doesNotContain("euro", "eacute");

        // the old anchor, made from the entities as typed, no longer reaches the heading
        ReadBack old = ReadBack.of("# Price &euro; &eacute;\n\n[to](#price-euro-eacute)");
        assertThat(old.docxBookmarks()).doesNotContain(old.docxAnchors().toArray(String[]::new));
    }

    @Test
    void codeKeepsTheEntityAsTyped() {
        ReadBack out = ReadBack.of("`code &euro;` and [`&eacute;`]\n\n```\nblock &euro; &eacute;\n```\n");

        for (String text : List.of(out.pdfText(), out.docxText())) {
            assertThat(text.replace('\u00A0', ' ')).contains("code &euro;", "[`&eacute;`]", "block &euro; &eacute;").doesNotContain("€", "é");
        }
    }

    @Test
    void theLabelOfAnUndefinedFullReferenceStaysAsTyped() {
        // flexmark makes no node for the [label] part, so only the text part is decoded (GitHub: [é][€])
        assertThat(paragraphText("[&eacute;][&euro;]")).isEqualTo("[é][&euro;]");
    }

    @Test
    void anUnknownNameStaysAsTypedInTheOutputs() {
        ReadBack out = ReadBack.of("a &unknownname; [&unknownname;] b");

        assertThat(out.pdfText()).contains("a &unknownname; [&unknownname;] b");
        assertThat(out.docxText()).contains("a &unknownname; [&unknownname;] b");
    }

    @Test
    void aDecodedCharacterThePdfFontCannotDrawIsReportedAndTheDocxKeepsIt() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.create(DefaultMarkdownTheme.light())
                .render("Double-struck &Aopf; here.");

        assertThat(rendered.diagnostics()).filteredOn(MissingGlyph.class::isInstance)
                .map(d -> ((MissingGlyph) d).codePoint())
                .containsExactly(0x1D538);
        ReadBack out = ReadBack.of("Double-struck &Aopf; here.");
        assertThat(out.docxText()).contains("Double-struck \uD835\uDD38 here.");
        assertThat(out.pdfText()).doesNotContain("&Aopf;");
    }

    // ------------------------------------------------------------ helpers

    /** A CSV cell's {@code \n} as a line break. */
    private static String lines(String cell) {
        return cell.replace("\\n", "\n");
    }

    private String paragraphText(String markdown) {
        MarkdownDocument doc = mapper.map(parser.parse(markdown));
        List<InlineNode> content = ((ParagraphNode) doc.blocks().get(0)).content();
        return content.stream().map(run -> ((TextRun) run).text()).collect(Collectors.joining());
    }
}
