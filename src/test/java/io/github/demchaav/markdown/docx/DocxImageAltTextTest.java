package io.github.demchaav.markdown.docx;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Every picture the library adds to a DOCX carries the image's Markdown alt text, as plain text,
 * as the picture's description ({@code wp:docPr/@descr}): a block image, an inline one, a linked
 * one, in a list, a table cell, a quote, a footnote and a heading. An image without alt text has
 * no description of its own (the engine keeps its default: {@code image} for a block picture,
 * empty for an inline one). An emoji shortcode in an alt text stays {@code :shortcode:}; an emoji
 * picture of the theme's resolver is described by the emoji character when the emoji set knows
 * the shortcode, else by {@code :shortcode:}.
 */
class DocxImageAltTextTest {

    private static final String WP = "http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing";
    private static final String A = "http://schemas.openxmlformats.org/drawingml/2006/main";

    private static final Path IMAGES = images();
    private static final MarkdownComposer COMPOSER = MarkdownComposer.create(
            MarkdownTheme.builder(DefaultMarkdownTheme.light()).imageResolver(new DefaultImageResolver(IMAGES)).build());

    private static Path images() {
        try {
            return Path.of(DocxImageAltTextTest.class.getResource("/images/small.png").toURI()).getParent();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    /** The descriptions of the raster pictures of the document body, in order. */
    private static List<String> pictures(byte[] docx) {
        Document xml = documentXml(docx);
        NodeList drawings = xml.getElementsByTagNameNS(
                "http://schemas.openxmlformats.org/wordprocessingml/2006/main", "drawing");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < drawings.getLength(); i++) {
            Element drawing = (Element) drawings.item(i);
            if (drawing.getElementsByTagNameNS(A, "blip").getLength() == 0) {
                continue;
            }
            Element docPr = (Element) drawing.getElementsByTagNameNS(WP, "docPr").item(0);
            out.add(docPr.getAttribute("descr"));
        }
        return out;
    }

    /** The descriptions of every drawing of the document body, raster or not, in order. */
    private static List<String> drawings(byte[] docx) {
        NodeList docPrs = documentXml(docx).getElementsByTagNameNS(WP, "docPr");
        List<String> out = new ArrayList<>();
        for (int i = 0; i < docPrs.getLength(); i++) {
            out.add(((Element) docPrs.item(i)).getAttribute("descr"));
        }
        return out;
    }

    private static Document documentXml(byte[] docx) {
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(docx))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
                    factory.setNamespaceAware(true);
                    return factory.newDocumentBuilder().parse(new ByteArrayInputStream(zip.readAllBytes()));
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
        throw new IllegalStateException("no word/document.xml");
    }

    private static List<String> pictures(String markdown) {
        return pictures(COMPOSER.render(markdown).toDocxBytes());
    }

    @Test
    void aBlockImageIsDescribedByItsAltText() {
        assertThat(pictures("![GitHub logo](small.png)\n")).containsExactly("GitHub logo");
    }

    @Test
    void anInlineImageIsDescribedByItsAltText() {
        assertThat(pictures("Text with ![a tiny dot](tiny.png) inside.\n")).containsExactly("a tiny dot");
    }

    @Test
    void aLinkedImageIsDescribedByItsAltText() {
        assertThat(pictures("[![Project logo](small.png)](https://example.com/project)\n"))
                .containsExactly("Project logo");
    }

    @Test
    void anImageReferenceIsDescribedByItsAltText() {
        assertThat(pictures("A ![The *logo*][logo] here.\n\n[logo]: small.png\n")).containsExactly("The logo");
    }

    @Test
    void imagesInABulletedAndANumberedListKeepTheirAltText() {
        String markdown = "- A bullet with ![bullet dot](tiny.png) inline.\n- ![Bullet square](square.png)\n\n"
                + "1. A number with ![number dot](tiny.png) inline.\n2. ![Number square](square.png)\n";
        // The bullets are pictures too, drawn by the list with no description: left out here.
        assertThat(pictures(markdown)).filteredOn(descr -> !descr.isEmpty())
                .containsExactly("bullet dot", "Bullet square", "number dot", "Number square");
    }

    @Test
    void anImageInATableCellKeepsItsAltText() {
        String markdown = "| Picture | Note |\n|---|---|\n| ![square in a cell](square.png) | a cell |\n";
        assertThat(pictures(markdown)).containsExactly("square in a cell");
    }

    @Test
    void anImageInAQuoteKeepsItsAltText() {
        assertThat(pictures("> ![Quoted square](square.png)\n>\n> A quoted ![quoted dot](tiny.png).\n"))
                .containsExactly("Quoted square", "quoted dot");
    }

    @Test
    void anImageInAFootnoteKeepsItsAltText() {
        String markdown = "Text with a note.[^1]\n\n[^1]: The note shows ![note dot](tiny.png) here.\n";
        assertThat(pictures(markdown)).containsExactly("note dot");
    }

    @Test
    void anImageInAHeadingKeepsItsAltText() {
        assertThat(pictures("# Title ![heading dot](tiny.png)\n")).containsExactly("heading dot");
    }

    @Test
    void twoPicturesOfOneFileKeepTheirOwnAltTexts() {
        assertThat(pictures("![First use](square.png)\n\n![Second use](square.png)\n\nInline ![one](tiny.png)"
                + " and ![two](tiny.png).\n"))
                .containsExactly("First use", "Second use", "one", "two");
    }

    @Test
    void anImageWithoutAltTextKeepsTheEnginesDefault() {
        // Markdown's empty alt marks a decorative picture; no file name is written in its place.
        assertThat(pictures("![](small.png)\n\nInline ![](tiny.png) here.\n")).containsExactly("image", "");
    }

    @Test
    void formattedAltTextIsWrittenAsPlainText() {
        assertThat(pictures("![a **b** _c_ ~~d~~ `e` [f](https://example.com) <https://g.example>](small.png)\n"))
                .containsExactly("a b c d e f https://g.example");
    }

    @Test
    void escapesAndEntitiesGiveTheirCharacters() {
        assertThat(pictures("![a \\* b](small.png)\n\n![Q&amp;A](small.png)\n\n![A &copy; B](small.png)\n"))
                .containsExactly("a * b", "Q&A", "A © B");
    }

    @Test
    void longAltTextIsWrittenWhole() {
        String alt = "A long description ".repeat(60).strip();
        assertThat(pictures("![" + alt + "](small.png)\n")).containsExactly(alt);
    }

    @Test
    void quotesAmpersandsAndAngleBracketsAreKept() {
        assertThat(pictures("![\"Quoted\" & 'single' 1 \\< 2 > 0](small.png)\n"))
                .containsExactly("\"Quoted\" & 'single' 1 < 2 > 0");
    }

    @Test
    void aLineBreakInTheAltTextBecomesASpace() {
        assertThat(pictures("![first line\nsecond line](small.png)\n")).containsExactly("first line second line");
    }

    @Test
    void arabicJapaneseAndEmojiCharactersAreKept() {
        assertThat(pictures("![مرحبا بالعالم](small.png)\n\n![日本語の説明](small.png)\n\n![Launch 🚀 day](small.png)\n"))
                .containsExactly("مرحبا بالعالم", "日本語の説明", "Launch 🚀 day");
    }

    @Test
    void anEmojiShortcodeInTheAltTextStaysItsShortcode() {
        assertThat(pictures("![Launch :rocket: day, :nosuchcode: kept](small.png)\n"))
                .containsExactly("Launch :rocket: day, :nosuchcode: kept");
    }

    @Test
    void controlCharactersTheEngineDoesNotWriteAreLeftOut() {
        // A bell (U+0007, not allowed in XML) and a soft hyphen in an alt text are passed to the
        // engine as they are; it writes neither in the description. A tab is made a space first
        // (the engine would drop it and join the two words it parts).
        assertThat(pictures("![tab\there bell\u0007here soft\u00ADhyphen](small.png)\n"))
                .containsExactly("tab here bellhere softhyphen");
    }

    @Test
    void anEmojiPictureFromTheResolverIsDescribedByItsCharacterElseItsShortcode() throws IOException {
        byte[] png = Files.readAllBytes(IMAGES.resolve("tiny.png"));
        MarkdownComposer composer = MarkdownComposer.create(MarkdownTheme.builder(DefaultMarkdownTheme.light())
                .emojiResolver(shortcode -> Optional.of(png))
                .build());
        assertThat(pictures(composer.render("Launch :rocket: and :nosuchcode: here.\n").toDocxBytes()))
                .containsExactly("\uD83D\uDE80", ":nosuchcode:");
    }

    @Test
    void aVectorEmojiGlyphDescribesItselfWithItsCharacter() {
        byte[] docx = MarkdownComposer.create(DefaultMarkdownTheme.light()).render("Launch :rocket: now.\n").toDocxBytes();
        assertThat(drawings(docx)).containsExactly("\uD83D\uDE80");
    }
}
