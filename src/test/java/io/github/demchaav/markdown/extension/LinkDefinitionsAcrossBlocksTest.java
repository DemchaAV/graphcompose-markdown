package io.github.demchaav.markdown.extension;

import io.github.demchaav.markdown.autolink.ReadBack;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.UnavailableImage;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.diagnostics.UnsupportedKind;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

/**
 * A link reference definition belongs to the whole document, as it does in Markdown without
 * {@code :::} blocks: it reaches across a block's fences both ways, the first definition of a
 * label wins, text in code is never a definition, and a definition shows nothing where it stands.
 */
class LinkDefinitionsAcrossBlocksTest {

    /** No image resolves, so every image names its line in an {@link UnavailableImage}. */
    private static final MarkdownComposer COMPOSER = MarkdownComposer.create(
            MarkdownTheme.builder(DefaultMarkdownTheme.light()).imageResolver(source -> Optional.empty()).build());

    private static List<MarkdownDiagnostic> diagnostics(String markdown) {
        return COMPOSER.render(markdown).diagnostics();
    }

    private static List<UnavailableImage> unavailable(String markdown) {
        return diagnostics(markdown).stream()
                .filter(UnavailableImage.class::isInstance).map(UnavailableImage.class::cast).toList();
    }

    private static List<UnsupportedContent> unsupported(String markdown) {
        return diagnostics(markdown).stream()
                .filter(UnsupportedContent.class::isInstance).map(UnsupportedContent.class::cast).toList();
    }

    /** The external link targets of the PDF and of the DOCX, which must be the same. */
    private static List<String> links(String markdown) {
        ReadBack read = ReadBack.of(markdown);
        assertThat(read.docxLinks()).as("DOCX link targets").isEqualTo(read.pdfLinks());
        return read.pdfLinks();
    }

    /**
     * Both references to {@code [r]} are links to its target (a link whose text holds HTML is
     * drawn in several runs, each with its own link), and neither is left as its source text.
     */
    private static void assertLinkedEverywhere(String markdown) {
        assertThat(links(markdown)).isNotEmpty().containsOnly("http://x.example/");
        assertThat(ReadBack.of(markdown).pdfText()).doesNotContain("[a]", "[r]", "[p]");
    }

    @Test
    void aDefinitionAfterABlockReachesAReferenceBeforeIt() {
        String markdown = """
                See [here][r].

                :::note
                box
                :::

                [r]: http://x.example/
                """;

        ReadBack read = ReadBack.of(markdown);
        assertThat(links(markdown)).containsExactly("http://x.example/");
        assertThat(read.pdfText()).isEqualTo("See here.\nbox");
        assertThat(read.docxText()).isEqualTo("See here.\nbox");
    }

    @Test
    void aDefinitionBeforeABlockReachesIntoItAndPastIt() {
        String markdown = """
                [r]: http://x.example/

                :::note
                In [one][r]
                :::

                After [two][r]
                """;

        assertThat(links(markdown)).containsExactly("http://x.example/", "http://x.example/");
        assertThat(ReadBack.of(markdown).pdfText()).isEqualTo("In one\nAfter two");
    }

    @Test
    void aDefinitionInsideABlockReachesTheWholeDocumentAndShowsNothing() {
        String markdown = """
                See [before][r].

                :::note
                [r]: http://x.example/
                :::

                And [after][r].
                """;

        assertThat(links(markdown)).containsExactly("http://x.example/", "http://x.example/");
        ReadBack read = ReadBack.of(markdown);
        assertThat(read.pdfText()).isEqualTo("See before.\nAnd after.");
        assertThat(read.docxText()).doesNotContain("[r]", "x.example");
    }

    @Test
    void anImageDefinedAfterABlockIsAnImageOnItsOwnLine() {
        String markdown = """
                ![pic][img]

                :::note
                box
                :::

                [img]: missing.png
                """;

        assertThat(unavailable(markdown)).containsExactly(
                new UnavailableImage("missing.png", "pic", OptionalInt.of(1)));
    }

    @Test
    void theFirstDefinitionInTheDocumentWinsOnBothSidesOfABlock() {
        String markdown = """
                [r]: http://one.example/

                A [a][r]

                :::note
                [r]: http://two.example/

                In [b][r]
                :::

                [r]: http://three.example/

                B [c][r]
                """;

        assertThat(links(markdown)).containsExactly(
                "http://one.example/", "http://one.example/", "http://one.example/");
    }

    @Test
    void aFirstDefinitionInsideABlockWinsOverALaterOneOutsideIt() {
        String markdown = """
                See [a][r].

                :::note
                [r]: http://two.example/
                :::

                [r]: http://three.example/
                """;

        assertThat(links(markdown)).containsExactly("http://two.example/");
    }

    @Test
    void labelsMatchWithoutCaseAndWithSpacesCollapsed() {
        String markdown = """
                See [a][Big  Label] and [B][].

                :::note
                [big label]: http://x.example/

                [b]: http://y.example/
                :::
                """;

        assertThat(links(markdown)).containsExactly("http://x.example/", "http://y.example/");
    }

    @Test
    void aFootnoteLabelBesideALinkLabelKeepsBoth() {
        String markdown = """
                See [link][n] and a note[^n].

                :::note
                box
                :::

                [n]: http://x.example/

                [^n]: The note.
                """;

        ReadBack read = ReadBack.of(markdown);
        assertThat(links(markdown)).containsExactly("http://x.example/");
        assertThat(read.pdfText()).startsWith("See link and a note[1].").contains("The note.");
    }

    @Test
    void textInCodeIsNeverADefinition() {
        String markdown = """
                See [a][r] and [b][s].

                :::note
                ```
                [r]: http://x.example/
                ```

                    [s]: http://y.example/
                :::
                """;

        ReadBack read = ReadBack.of(markdown);
        assertThat(links(markdown)).isEmpty();
        assertThat(read.pdfText()).contains("See [a][r] and [b][s].", "[r]: http://x.example/",
                "[s]: http://y.example/");
    }

    @Test
    void aDefinitionReachesTheWordsOnAnOpeningLine() {
        String markdown = """
                :::note See [a][r] ![p][img] [<kbd>k</kbd>][r]
                body
                :::

                [r]: http://x.example/
                [img]: gone.png
                """;

        assertLinkedEverywhere(markdown);
        assertThat(unavailable(markdown)).containsExactly(new UnavailableImage("gone.png", "p", OptionalInt.of(1)));
        assertThat(unsupported(markdown)).extracting(UnsupportedContent::kind, UnsupportedContent::line)
                .containsExactly(tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(1)),
                        tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(1)));
    }

    @Test
    void aDefinitionReachesANestedBlock() {
        String markdown = """
                :::note
                :::tip
                In [a][r] ![p][img] [<kbd>k</kbd>][r]
                :::
                :::

                [r]: http://x.example/
                [img]: gone.png
                """;

        assertLinkedEverywhere(markdown);
        assertThat(unavailable(markdown)).containsExactly(new UnavailableImage("gone.png", "p", OptionalInt.of(3)));
        assertThat(unsupported(markdown)).extracting(UnsupportedContent::kind, UnsupportedContent::line)
                .containsExactly(tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(3)),
                        tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(3)));
    }

    @Test
    void aDefinitionReachesAFootnoteDefinedInABlock() {
        String markdown = """
                Text[^1]

                :::note
                [^1]: Note [a][r] ![p][img] [<kbd>k</kbd>][r]
                :::

                [r]: http://x.example/
                [img]: gone.png
                """;

        assertLinkedEverywhere(markdown);
        assertThat(unavailable(markdown)).containsExactly(new UnavailableImage("gone.png", "p", OptionalInt.of(4)));
        assertThat(unsupported(markdown)).extracting(UnsupportedContent::kind, UnsupportedContent::line)
                .containsExactly(tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(4)),
                        tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(4)));
    }

    @Test
    void aDefinitionReachesATableCellInABlock() {
        String markdown = """
                :::note
                | head |
                |------|
                | [a][r] ![p][img] [<kbd>k</kbd>][r] |
                :::

                [r]: http://x.example/
                [img]: gone.png
                """;

        assertLinkedEverywhere(markdown);
        assertThat(unavailable(markdown)).containsExactly(new UnavailableImage("gone.png", "p", OptionalInt.of(4)));
        assertThat(unsupported(markdown)).extracting(UnsupportedContent::kind, UnsupportedContent::line)
                .containsExactly(tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(4)),
                        tuple(UnsupportedKind.HTML_INLINE, OptionalInt.of(4)));
    }

    @Test
    void aDefinitionInAQuoteCountsAsItDoesWithoutTheBlock() {
        String split = """
                See [a][r].

                :::note
                > [r]: http://x.example/
                :::
                """;
        String unsplit = """
                See [a][r].

                > [r]: http://x.example/
                """;

        assertThat(links(split)).isEqualTo(links(unsplit)).containsExactly("http://x.example/");
    }

    @Test
    void aDefinitionInAFootnoteCountsAsItDoesWithoutTheBlock() {
        String split = """
                See [a][r] and[^1].

                :::note
                box
                :::

                [^1]: The note.

                    [r]: http://x.example/
                """;
        String unsplit = """
                See [a][r] and[^1].

                box

                [^1]: The note.

                    [r]: http://x.example/
                """;

        assertThat(links(split)).isEqualTo(links(unsplit));
        assertThat(ReadBack.of(split).pdfText()).isEqualTo(ReadBack.of(unsplit).pdfText());
    }

    /**
     * A reference inside the brackets of another link is read by Markdown while the line is
     * parsed, before the definitions of other segments are known: when its definition stands in
     * another segment it stays text, as written, inside the outer link (without the block, both
     * are images). Nothing is lost and no link points anywhere else.
     */
    @Test
    void aReferenceInsideAnotherLinkWithItsDefinitionInAnotherSegmentStaysAsWritten() {
        String markdown = """
                [![x][img]](http://y.example/) and [![z][img]][link]

                :::note
                box
                :::

                [img]: pic.png
                [link]: http://l.example/
                """;

        ReadBack read = ReadBack.of(markdown);
        assertThat(read.pdfText()).isEqualTo("![x][img] and ![z][img]\nbox");
        assertThat(read.docxText()).isEqualTo("![x][img] and ![z][img]\nbox");
        assertThat(links(markdown)).containsExactly("http://y.example/", "http://l.example/");
    }

    /**
     * Where a label's being defined decides how the line is read (a link comes before emphasis),
     * a definition on the other side of a fence comes too late: the emphasis is read, as it is
     * when the label is not defined, and no link is made.
     */
    @Test
    void emphasisAroundALabelDefinedInAnotherSegmentIsReadAsEmphasis() {
        String markdown = """
                See *[foo*] here.

                :::note
                box
                :::

                [foo*]: http://x.example/
                """;

        ReadBack read = ReadBack.of(markdown);
        assertThat(links(markdown)).isEmpty();
        assertThat(read.pdfText()).isEqualTo("See [foo] here.\nbox");
    }

    @Test
    void twoParsesAtOnceOverOneParserGiveTheSerialResults() throws Exception {
        CustomBlockParser parser = new CustomBlockParser(new FlexmarkMarkdownParser(), new FlexmarkAstMapper());
        String first = """
                See [a][r].

                :::note
                [r]: http://one.example/
                :::
                """;
        String second = """
                [r]: http://two.example/

                :::tip
                In [b][r]
                :::
                """;
        MarkdownDocument expectedFirst = parser.parse(first);
        MarkdownDocument expectedSecond = parser.parse(second);
        assertThat(expectedFirst).isNotEqualTo(expectedSecond);

        ExecutorService pool = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch start = new CountDownLatch(1);
            Callable<Boolean> a = () -> {
                start.await();
                for (int i = 0; i < 300; i++) {
                    if (!parser.parse(first).equals(expectedFirst)) {
                        return false;
                    }
                }
                return true;
            };
            Callable<Boolean> b = () -> {
                start.await();
                for (int i = 0; i < 300; i++) {
                    if (!parser.parse(second).equals(expectedSecond)) {
                        return false;
                    }
                }
                return true;
            };
            Future<Boolean> fa = pool.submit(a);
            Future<Boolean> fb = pool.submit(b);
            start.countDown();
            assertThat(fa.get()).isTrue();
            assertThat(fb.get()).isTrue();
        } finally {
            pool.shutdownNow();
        }
    }
}
