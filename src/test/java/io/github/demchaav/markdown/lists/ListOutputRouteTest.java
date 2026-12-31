package io.github.demchaav.markdown.lists;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.packs.EmbeddedFontsTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * A numbered, bulleted or task list is a Word list in the DOCX, while the PDF, the page images
 * and the diagnostics are those of the one-item-list route, byte for byte: the reference is the
 * same renderer with
 * engine lists off, whose route is the one the library had before engine lists.
 */
class ListOutputRouteTest {

    static final MarkdownTheme LIGHT = DefaultMarkdownTheme.light();

    static final List<MarkdownTheme> THEMES = List.of(LIGHT, DefaultMarkdownTheme.dark(), EmbeddedFontsTheme.light());

    static final String WRAP = "is long enough to wrap onto a second line of the page so the hanging indent "
            + "shows where the wrapped text starts.";

    /** Numbered lists the engine draws: each case is a Word list in DOCX. */
    static Stream<Arguments> numbered() {
        StringBuilder pageBreak = new StringBuilder(filler());
        pageBreak.append("1. First\n2. ");
        for (int i = 0; i < 300; i++) {
            pageBreak.append("long").append(i).append(' ');
        }
        pageBreak.append("\n3. Third\n");
        StringBuilder codeBreak = new StringBuilder(filler()).append("1. Text\n   ```\n");
        for (int i = 0; i < 40; i++) {
            codeBreak.append("   code line ").append(i).append('\n');
        }
        codeBreak.append("   ```\n2. Next\n");
        StringBuilder subItemsBreak = new StringBuilder(filler()).append("1. Parent\n");
        for (int i = 1; i <= 40; i++) {
            subItemsBreak.append("   ").append(i).append(". sub-item ").append(i).append('\n');
        }
        subItemsBreak.append("2. Next\n");
        return Stream.of(
                Arguments.of("one to ten, wrapped", "Intro.\n\n1. One\n2. Two\n3. Three " + WRAP
                        + "\n4. Four\n5. Five\n6. Six\n7. Seven\n8. Eight\n9. Nine\n10. Ten\n"),
                Arguments.of("start 7", "Intro.\n\n7. Seven\n8. Eight\n9. Nine\n10. Ten\n"),
                Arguments.of("start 0", "Intro.\n\n0. Zero\n1. One\n"),
                Arguments.of("nested three levels", "Intro.\n\n1. One\n   1. One one " + WRAP
                        + "\n      1. Deep\n      2. Deeper\n   2. One two\n2. Two\n"),
                Arguments.of("two adjacent lists", "Intro.\n\n1. A\n2. B\n\nBetween.\n\n1. C\n2. D\n"),
                Arguments.of("block first and empty", "Intro.\n\n1. ```\n   code first\n   ```\n2.\n3. After\n"),
                Arguments.of("tight item with code", "Intro.\n\n1. Text\n   ```\n   code\n   ```\n2. Next\n"),
                Arguments.of("tight item with quote and table", "Intro.\n\n1. Text\n   > quoted\n2. Next\n"
                        + "   | A | B |\n   |---|---|\n   | 1 | 2 |\n3. Last\n"),
                Arguments.of("formatted and linked", "Intro.\n\n1. **Bold** start and *italic* " + WRAP
                        + "\n2. Some `inline code` here\n3. A [link](https://example.com) and ~~gone~~\n"),
                Arguments.of("in a quote", "Intro.\n\n> 1. In a quote\n> 2. Second " + WRAP + "\n"),
                Arguments.of("in a custom block", "Intro.\n\n:::callout tip\n1. In a block\n2. Second\n:::\n"),
                Arguments.of("in an alert", "Intro.\n\n> [!NOTE]\n> 1. In an alert\n> 2. Second\n"),
                Arguments.of("loose without blocks", "Intro.\n\n1. One\n\n2. Two\n\n3. Three\n"),
                Arguments.of("an item over a page break", pageBreak.toString()),
                Arguments.of("an item's code block over a page break", codeBreak.toString()),
                Arguments.of("sub-items over a page break", subItemsBreak.toString()),
                Arguments.of("an item that is only a sub-list", "Intro.\n\n1. 1. inner a\n   2. inner b\n2. Two\n"),
                Arguments.of("numbered parent, bulleted child", "Intro.\n\n1. One\n   - child a\n   - child b\n2. Two\n"),
                Arguments.of("bulleted parent, numbered child", "Intro.\n\n- One\n  1. child a\n  2. child b\n- Two\n"),
                Arguments.of("numbered parent, child with a footnote", "Intro.\n\n1. One\n   1. child[^1]\n"
                        + "   2. child b\n2. Two\n\n[^1]: The note.\n"),
                Arguments.of("numbered parent, task child", "Intro.\n\n1. One\n   - [ ] task\n   - [x] done\n2. Two\n"),
                Arguments.of("sibling sub-lists of different widths", "Intro.\n\n1. a\n   1. x1\n   2. x2\n   3. x3\n"
                        + "   4. x4\n   5. x5\n   6. x6\n   7. x7\n   8. x8\n   9. x9\n   10. x10\n2. b\n   1. y1\n   2. y2\n"),
                Arguments.of("sibling sub-lists with different starts", "Intro.\n\n1. a\n   1. x\n2. b\n   3. y\n   4. z\n"),
                Arguments.of("ten levels deep", "Intro.\n\n1. l0\n   1. l1\n      1. l2\n         1. l3\n            1. l4\n"
                        + "               1. l5\n                  1. l6\n                     1. l7\n"
                        + "                        1. l8\n                           1. l9\n"),
                Arguments.of("sub-list followed by a block", "Intro.\n\n1. Parent\n   - child a\n   - child b\n"
                        + "   ```\n   after the sub-list\n   ```\n2. Next\n"),
                Arguments.of("numbered sub-list followed by a quote and a sub-list", "Intro.\n\n1. Parent " + WRAP
                        + "\n   1. child a\n   2. child b\n   > after the sub-list\n   1. last child\n2. Next\n"),
                Arguments.of("a footnote cited before the list", "Text[^1].\n\n1. Again[^1]\n2. Two\n\n[^1]: Note.\n"));
    }

    /** Paragraphs enough to bring what follows them near the end of the first page. */
    private static String filler() {
        StringBuilder filler = new StringBuilder("Intro.\n\n");
        for (int i = 0; i < 33; i++) {
            filler.append("Filler paragraph ").append(i).append(".\n\n");
        }
        return filler.toString();
    }

    /**
     * The PDF is built on the one-item-list route alone: byte for byte the PDF of a renderer
     * whose engine lists are off, in every theme. The page-break cases are the ones an engine
     * list would draw differently, so this fails if the PDF ever takes the engine route.
     */
    @ParameterizedTest(name = "{0}")
    @MethodSource("numbered")
    void aNumberedListIsAWordListAndThePdfIsTheOtherRoutesByteForByte(String name, String markdown) {
        for (MarkdownTheme theme : THEMES) {
            assertThat(ListRoutes.samePdf(ListRoutes.pdfBefore(theme, markdown), ListRoutes.pdf(theme, markdown)))
                    .as("the PDF of the other route: " + name).isTrue();
            assertThat(wordList(ListRoutes.docx(theme, markdown))).as("a Word list: " + name).isTrue();
        }
    }

    /** Lists that stay on the one-item-list route in both outputs, each for its reason. */
    static Stream<Arguments> fallbacks() {
        return Stream.of(
                Arguments.of("a footnote cited first in an item", "Intro.\n\n1. Item with a note[^1]\n2. Two\n\n"
                        + "[^1]: The note.\n"),
                Arguments.of("a footnote cited first in a bulleted item", "Intro.\n\n- Item with a note[^1]\n- Two\n\n"
                        + "[^1]: The note.\n"),
                Arguments.of("a numbered list with tasks", "Intro.\n\n1. [ ] task one\n2. plain two\n3. [x] task three\n"
                        + "4. plain four\n"),
                Arguments.of("tasks and bullets", "Intro.\n\n- [ ] Todo task\n- [x] Done task\n- Plain item\n"));
    }

    /**
     * Bulleted lists, task lists and loose lists whose items hold blocks: a Word list in the DOCX
     * (text bullets, more space around an item's inner blocks), the PDF unchanged.
     */
    static Stream<Arguments> bulletedAndLoose() {
        StringBuilder pageBreak = new StringBuilder(filler());
        pageBreak.append("- First\n- ");
        for (int i = 0; i < 300; i++) {
            pageBreak.append("long").append(i).append(' ');
        }
        pageBreak.append("\n- Third\n");
        return Stream.of(
                Arguments.of("bulleted, three levels", "Intro.\n\n- One " + WRAP + "\n  - Two\n    - Three\n- Back\n"),
                Arguments.of("bulleted, four levels", "Intro.\n\n- a\n  - b\n    - c\n      - d\n"),
                Arguments.of("loose bullets", "Intro.\n\n- One\n\n- Two\n\n- Three\n"),
                Arguments.of("tasks", "Intro.\n\n- [ ] Todo task\n- [x] Done task\n"),
                Arguments.of("bullets in a quote", "Intro.\n\n> - In a quote\n> - Second " + WRAP + "\n"),
                Arguments.of("bullets in a custom block", "Intro.\n\n:::callout tip\n- In a block\n- Second\n:::\n"),
                Arguments.of("formatted and linked bullets", "Intro.\n\n- **Bold** and *italic*\n"
                        + "- A [link](https://example.com) and `code`\n"),
                Arguments.of("a bulleted item over a page break", pageBreak.toString()),
                Arguments.of("a loose item with blocks", "Intro.\n\n1. First paragraph.\n\n   Second paragraph.\n\n"
                        + "   ```java\n   int x = 1;\n   ```\n\n   > A quote inside.\n\n2. Next item\n"),
                Arguments.of("a loose bulleted item with blocks", "Intro.\n\n- First paragraph.\n\n  Second paragraph.\n\n"
                        + "  | A | B |\n  |---|---|\n  | 1 | 2 |\n\n- Next item\n"),
                Arguments.of("a loose item with a sub-list", "Intro.\n\n1. One\n\n   - sub a\n   - sub b\n\n2. Two\n"),
                Arguments.of("a task item with a sub-list", "Intro.\n\n- [ ] Todo\n  - child a\n  - child b\n- [x] Done\n"));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("bulletedAndLoose")
    void aBulletedOrLooseListIsAWordListAndThePdfIsTheOtherRoutesByteForByte(String name, String markdown) {
        for (MarkdownTheme theme : THEMES) {
            assertThat(ListRoutes.samePdf(ListRoutes.pdfBefore(theme, markdown), ListRoutes.pdf(theme, markdown)))
                    .as("the PDF of the other route: " + name).isTrue();
            assertThat(wordList(ListRoutes.docx(theme, markdown))).as("a Word list: " + name).isTrue();
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("fallbacks")
    void aListAWordListWouldChangeStaysParagraphsAndThePdfIsTheOtherRoutes(String name, String markdown) {
        for (MarkdownTheme theme : THEMES) {
            assertThat(ListRoutes.samePdf(ListRoutes.pdfBefore(theme, markdown), ListRoutes.pdf(theme, markdown)))
                    .as(name).isTrue();
            assertThat(wordList(ListRoutes.docx(theme, markdown))).as("no Word list: " + name).isFalse();
        }
    }

    @Test
    void theOtherRouteWritesNoWordList() {
        String markdown = "1. One\n2. Two\n";
        assertThat(wordList(ListRoutes.docxBefore(LIGHT, markdown))).isFalse();
        assertThat(wordList(ListRoutes.docx(LIGHT, markdown))).isTrue();
    }

    /** Both benchmark documents: the same PDF, page images and diagnostics as the other route's. */
    @Test
    void theBenchmarkDocumentsHaveTheOtherRoutesPdfPageImagesAndDiagnostics() throws IOException {
        Path base = Path.of(System.getProperty("basedir", ""), "src/test/resources/markdown");
        String benchmark = Files.readString(base.resolve("benchmark/rendering-benchmark.md"), StandardCharsets.UTF_8);
        byte[] picture = Files.readAllBytes(base.resolve("benchmark/images/landscape.png"));
        Path features = base.resolve("features/feature-benchmark.md");
        for (MarkdownTheme theme : THEMES) {
            // the benchmark's remote images are one local picture, so nothing is fetched
            MarkdownTheme local = MarkdownTheme.builder(theme).imageResolver(address -> Optional.of(picture)).build();
            MarkdownComposer.Rendered now = ListRoutes.render(local, benchmark);
            MarkdownComposer.Rendered before = ListRoutes.render(ListRoutes.before(local), benchmark);
            assertThat(ListRoutes.samePdf(before.toPdfBytes(), now.toPdfBytes())).as("benchmark PDF").isTrue();
            assertThat(now.diagnostics()).as("benchmark diagnostics").isEqualTo(before.diagnostics());
            MarkdownComposer.Rendered featuresNow = MarkdownComposer.builder().theme(theme).build().renderFile(features);
            MarkdownComposer.Rendered featuresBefore = MarkdownComposer.builder().theme(ListRoutes.before(theme)).build()
                    .renderFile(features);
            assertThat(ListRoutes.samePdf(featuresBefore.toPdfBytes(), featuresNow.toPdfBytes()))
                    .as("feature benchmark PDF").isTrue();
            assertThat(featuresNow.diagnostics()).as("feature benchmark diagnostics")
                    .isEqualTo(featuresBefore.diagnostics());
        }
        String pageBreak = (String) numbered().filter(a -> a.get()[0].equals("an item over a page break"))
                .findFirst().orElseThrow().get()[1];
        List<BufferedImage> now = ListRoutes.render(LIGHT, pageBreak).toImages(72);
        List<BufferedImage> before = ListRoutes.render(ListRoutes.before(LIGHT), pageBreak).toImages(72);
        assertThat(now).hasSameSizeAs(before);
        for (int i = 0; i < now.size(); i++) {
            assertThat(ListRoutes.samePixels(now.get(i), before.get(i))).as("page image " + (i + 1)).isTrue();
        }
    }

    /** Whether the DOCX holds a Word list: a paragraph with numbering properties. */
    static boolean wordList(byte[] docx) {
        return documentXml(docx).contains("<w:numPr>");
    }

    static String documentXml(byte[] docx) {
        try (var zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(docx))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (entry.getName().equals("word/document.xml")) {
                    return new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (java.io.IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        throw new AssertionError("no document.xml");
    }
}
