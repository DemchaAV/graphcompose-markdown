package io.github.demchaav.markdown.benchmark;

import com.demcha.compose.document.dsl.SectionBuilder;
import com.demcha.compose.document.style.DocumentInsets;
import com.demcha.compose.document.style.DocumentRowColumn;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Broken;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Failed;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.NotReached;
import io.github.demchaav.markdown.benchmark.BenchmarkCheck.Reads;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.TableNode;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.render.RenderContext;
import io.github.demchaav.markdown.render.TableRenderer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.tokens.FontFamily;
import io.github.demchaav.markdown.theme.tokens.MarkdownTokens;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSFloat;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.documentinterchange.markedcontent.PDPropertyList;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.common.function.PDFunctionType2;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.color.PDDeviceRGB;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShading;
import org.apache.pdfbox.pdmodel.graphics.shading.PDShadingType2;
import org.apache.pdfbox.pdmodel.graphics.state.RenderingMode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.awt.geom.Rectangle2D;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Checks the benchmark harness itself. It works in memory or on copies and changes no committed
 * file. None of it relies on a failure that the library has today, so fixing one never breaks it.
 */
class BenchmarkHarnessTest {

    private static final BenchmarkSource SOURCE = BenchmarkSource.load();
    private static final MarkdownTheme THEME = DefaultMarkdownTheme.light();

    // ---- the source ----

    @Test
    void changedByteIsRefused() {
        byte[] original = BenchmarkSource.resource("rendering-benchmark.md");
        for (int at : new int[]{0, original.length / 2, original.length - 1}) {
            byte[] changed = original.clone();
            changed[at] ^= 1;
            assertThatThrownBy(() -> BenchmarkSource.verified(changed)).hasMessageContaining("SHA-256");
        }
        byte[] windowsLineEnds = new String(original, StandardCharsets.UTF_8).replace("\n", "\r\n")
                .getBytes(StandardCharsets.UTF_8);
        assertThatThrownBy(() -> BenchmarkSource.verified(windowsLineEnds)).hasMessageContaining("SHA-256");
    }

    @Test
    void partsAreTheWholeSourceAndHoldWhatTheyReferTo() {
        assertThat(SOURCE.parts()).hasSize(BenchmarkSource.PARTS);
        assertThat(String.join("", SOURCE.parts()).getBytes(StandardCharsets.UTF_8))
                .isEqualTo(BenchmarkSource.resource("rendering-benchmark.md"));
        for (int section = 1; section < BenchmarkSource.PARTS; section++) {
            assertThat(SOURCE.parts().get(section)).startsWith("## " + section + ". ");
        }
        assertThat(SOURCE.parts().get(6)).contains("[CommonMark specification][commonmark]", "\n[commonmark]: ");
        assertThat(SOURCE.parts().get(7)).contains("calculations.[^1]", "\n[^1]: ");
    }

    @Test
    void headingsInsideFencesAreText() {
        String markdown = """
                # One

                ````text
                ## not a heading
                ```
                ## not a heading either
                ````

                1. Item

                   ```json
                ## still code
                   ```

                ## Two
                """;

        assertThat(BenchmarkSource.cut(markdown)).hasSize(2).last().isEqualTo("## Two\n");
        assertThat(String.join("", BenchmarkSource.cut(markdown))).isEqualTo(markdown);
        assertThat(BenchmarkSource.headings(markdown)).extracting(BenchmarkSource.Heading::text)
                .containsExactly("One", "Two");
        assertThat(BenchmarkSource.codeBlocks(markdown)).extracting(BenchmarkSource.Code::language)
                .containsExactly("text", "json");
    }

    @Test
    void everyExpectedLineIsNoticedWhenItIsLost() {
        for (int part = BenchmarkRenders.WHOLE; part < BenchmarkSource.PARTS; part++) {
            List<String> expected = BenchmarkSource.expectedText(part);
            assertThat(expected).as("expected text of part %d", part).isNotEmpty();
            assertThat(BenchmarkSource.missing(expected, String.join(" ", expected))).isEmpty();
            for (int lost = 0; lost < expected.size(); lost++) {
                List<String> rest = new ArrayList<>(expected);
                rest.remove(lost);
                assertThat(BenchmarkSource.missing(expected, String.join(" ", rest)))
                        .as("part %d without '%s'", part, expected.get(lost)).isNotEmpty();
            }
        }
    }

    @Test
    void unknownImageAddressIsRefused() {
        assertThat(BenchmarkRenders.images().resolve(BenchmarkRenders.LANDSCAPE_URL)).isPresent();
        assertThat(BenchmarkRenders.images().resolve(BenchmarkRenders.SQUARE_URL)).isPresent();
        assertThatThrownBy(() -> BenchmarkRenders.images().resolve(BenchmarkRenders.SQUARE_URL + "?x"))
                .hasMessageContaining("no local image");
    }

    @Test
    void pinnedFontsDoNotFollowTheTheme() {
        MarkdownTokens tokens = THEME.tokens();
        BenchmarkRenders renders = new BenchmarkRenders(SOURCE, MarkdownTheme.builder(THEME)
                .tokens(tokens.withTypography(tokens.typography().withBodyFamily(FontFamily.SERIF)
                        .withHeadingFamily(FontFamily.SERIF).withCodeFamily(FontFamily.SERIF))).build());

        PdfInk pinned = renders.pdfWithPinnedFonts(5).get(0).output();
        PdfInk pinnedOnA5 = renders.pdfWithPinnedFontsOnA5(5).get(0).output();
        assertThat(renders.pdf(5).get(0).output().glyphs()).allMatch(g -> g.font().startsWith("Times"));
        for (PdfInk ink : List.of(pinned, pinnedOnA5)) {
            assertThat(ink.glyphs()).allMatch(g -> g.font().startsWith("Helvetica") || g.font().startsWith("Courier"))
                    .anyMatch(g -> g.font().startsWith("Courier"));
        }
        assertThat(pinned.pages()).allMatch(p -> Math.abs(p.width() - 595.28) < 0.1);
        assertThat(pinnedOnA5.pages()).allMatch(p -> Math.abs(p.width() - 419.53) < 0.1);
    }

    // ---- the checks, on rendered copies that are changed on purpose ----

    @Test
    void changedContentFailsTheCheckThatCoversIt() {
        String[][] changes = {
                {"reliable rendering engine must", "reliable engine must",
                        "pdf.text-drawn", "pdf.text-extracted", "docx.text"},
                {"clipped content,", "clipped? content,", "pdf.other-characters"},
                {"### JSON\n", "#### JSON\n", "pdf.outline"},
                {"### Plain Text and Whitespace", "Plain Text and Whitespace", "docx.headings"},
                {"**bold text**", "bold text", "pdf.bold-and-italic", "docx.bold-and-italic"},
                {"~~strikethrough text~~", "strikethrough text", "pdf.strikethrough", "docx.strikethrough"},
                {"and `inline code`.", "and inline code.", "pdf.inline-code", "docx.inline-code"},
                {"Генерація", "Генерацiя", "docx.languages-and-symbols"},
                {"Emoji: 🚀", "Emoji:", "docx.emoji"},
                {"output | ✅ Complete", "output | Complete", "docx.emoji-in-table"},
                {"  - PDF export", "- PDF export", "pdf.list-nesting", "docx.list-nesting"},
                {"7. Seventh item", "6. Seventh item", "pdf.list-numbers", "docx.list-numbers"},
                {"- [x] Generate", "- [ ] Generate", "pdf.list-markers", "docx.task-boxes"},
                {"(https://example.com/docs)", "(https://example.org/docs)",
                        "pdf.links", "pdf.links-in-whole-document", "docx.links"},
                {"[Read more](https://example.com)", "Read more", "pdf.links-in-tables"},
                {"<developer@example.com>", "`developer@example.com`", "pdf.links-in-text"},
                {"> > This is a nested", "> This is a nested", "pdf.quotes", "docx.quotes"},
                {"First line.  \n", "First line.\n", "docx.hard-line-breaks-in-paragraph"},
                {"1.0.0  \n", "1.0.0\n", "docx.hard-line-breaks-in-metadata"},
                {"        Double indented", "    Double indented", "pdf.code-layout", "docx.code-lines"},
                {"|:---|:---:|---:|", "|:---|---|---:|", "pdf.table-alignment", "docx.table-alignment"},
                {"| 17 | Transformations | Graphics | Testing | Coordinate transformations |\n", "",
                        "pdf.table-rows", "docx.tables"},
                {BenchmarkRenders.LANDSCAPE_URL, BenchmarkRenders.SQUARE_URL, "pdf.images", "docx.images"},
                {"calculations.[^1]", "calculations.", "pdf.footnote", "docx.footnote-text"},
                {"1. **Document preparation**", "4. **Document preparation**", "pdf.list-numbers-of-nested-blocks"},
                // Without this table the whole document renders, so its checks are reached as well.
                {"   | Parameter | Value |\n", "   Parameter or Value\n",
                        "pdf.table-in-list-item", "docx.table-in-list-item"},
                {"> [!NOTE]\n", "", "pdf.admonitions", "docx.admonitions"}};
        BenchmarkRenders renders = new BenchmarkRenders(SOURCE, THEME, text -> {
            String changed = text;
            for (String[] change : changes) {
                changed = changed.replace(change[0], change[1]);
            }
            return changed;
        });
        List<BenchmarkCheck> checks = new ArrayList<>(PdfChecks.run(renders));
        checks.addAll(DocxChecks.run(renders));
        Set<String> failed = failed(checks);

        for (String[] change : changes) {
            assertThat(SOURCE.whole()).contains(change[0]);
            assertThat(failed).as("after changing '%s'", change[0])
                    .contains(List.of(change).subList(2, change.length).toArray(String[]::new));
        }
        // The whole document also lost the nested table, so the lost row is looked for in section 8 alone.
        assertThat(failures(checks, "docx.tables")).contains(
                "section 8 DOCX: missing rows or columns: the table with [ID, Component, Module, Status, Description]");
        assertThat(failures(checks, "pdf.table-rows")).anyMatch(f -> f.startsWith("section 8 PDF: "));
        assertThat(BenchmarkVerdict.problems(checks, List.of()))
                .anyMatch(p -> p.startsWith("pdf.text-drawn [section 10 PDF] is a new failure: missing"))
                .anyMatch(p -> p.startsWith("docx.text [section 10 DOCX] is a new failure: missing"));
    }

    @Test
    void renderFailureExplainsMissingOutputOnlyWhenItIsTheListedOne() {
        List<BenchmarkCheck> checks = PdfChecks.run(new BenchmarkRenders(SOURCE, failingNestedTable("no room")));
        String thrown = "java.lang.IllegalStateException: no room";
        String unexplained = "pdf.text-drawn [section 9 PDF] was not reached";

        assertThat(BenchmarkVerdict.problems(checks, List.of(listing("pdf.renders-table-in-list", thrown))))
                .noneMatch(p -> p.contains("pdf.renders") || p.contains("was not reached"));
        assertThat(BenchmarkVerdict.problems(checks,
                List.of(listing("pdf.renders-table-in-list", thrown + " here"))))
                .anyMatch(p -> p.startsWith("pdf.renders-table-in-list [section 9 PDF] differs from"))
                .anyMatch(p -> p.startsWith(unexplained));
        assertThat(BenchmarkVerdict.problems(checks, List.of()))
                .anyMatch(p -> p.startsWith("pdf.renders-table-in-list [section 9 PDF] is a new failure: " + thrown))
                .anyMatch(p -> p.startsWith(unexplained));
    }

    private static MarkdownTheme failingNestedTable(String message) {
        TableRenderer tables = new TableRenderer();
        return MarkdownTheme.builder(THEME).renderer(TableNode.class, (node, host, ctx) -> {
            if (ctx.inline().plainText(node.header().get(0).content()).equals("Parameter")) {
                throw new IllegalStateException(message);
            }
            tables.render(node, host, ctx);
        }).build();
    }

    /** Markers may also be in a column of their own, where the text has its own indent. */
    @Test
    void listChecksAcceptMarkersInTheirOwnColumn() {
        MarkdownTheme columns = MarkdownTheme.builder(THEME).renderer(ListNode.class,
                (node, host, ctx) -> renderInColumns(node, host, ctx, 0)).build();
        BenchmarkRenders renders = new BenchmarkRenders(SOURCE, columns, text -> text.replace(
                "   | Parameter | Value |\n", "   Parameter or Value\n"));

        Set<String> failed = failed(BenchmarkChecks.run(renders));

        assertThat(failed).doesNotContain("pdf.list-numbers", "pdf.list-numbers-of-nested-blocks", "pdf.list-nesting",
                "pdf.list-markers", "pdf.list-item-spacing", "docx.list-numbers", "docx.list-nesting",
                "docx.task-boxes", "docx.list-item-spacing", "list-hanging-indent");
        // No item is a Word list item, so every document fails, and the numbered items that are Word
        // list items in the library's own rendering are named as well.
        assertThat(DocxChecks.run(renders)).filteredOn(c -> c.id().equals("docx.native-lists"))
                .flatExtracting(BenchmarkCheck::results).hasSize(4)
                .allMatch(r -> r instanceof Failed f && f.observation().contains("not Word list items"))
                .anyMatch(r -> ((Failed) r).observation().contains("| Seventh item |"));
    }

    private static void renderInColumns(ListNode list, SectionBuilder host, RenderContext ctx, double left) {
        double column = 22;
        int number = list.startNumber();
        for (ListItemNode item : list.items()) {
            String marker = item.isTask() ? "[" + (item.checked() ? "x" : " ") + "]"
                    : list.ordered() ? number++ + "." : "-";
            ParagraphNode first = (ParagraphNode) item.content().get(0);
            host.addRow(row -> row.margin(new DocumentInsets(0, 0, 0, left))
                    .columns(DocumentRowColumn.fixed(column), DocumentRowColumn.weight(1))
                    .addParagraph(p -> p.rich(ctx.inline().render(List.of(new TextRun(marker)), ctx.paragraphInline())))
                    .addParagraph(p -> p.rich(ctx.inline().render(first.content(), ctx.paragraphInline()))));
            for (MarkdownNode block : item.content().subList(1, item.content().size())) {
                if (block instanceof ListNode nested) {
                    renderInColumns(nested, host, ctx, left + column);
                } else {
                    host.addSection(section -> {
                        section.margin(new DocumentInsets(0, 0, 0, left + column));
                        ctx.renderBlock(block, section);
                    });
                }
            }
        }
    }

    @Test
    void onlyAStrictModeErrorOfThisLibraryIsARefusal() {
        BenchmarkRenders renders = new BenchmarkRenders(SOURCE, THEME);
        assertThat(BenchmarkChecks.refuses(renders, "Text.")).isFalse();
        assertThat(BenchmarkChecks.refuses(renders, "Text in <blink>a tag</blink>.")).isTrue();

        BenchmarkRenders failing = new BenchmarkRenders(SOURCE, failingNestedTable("no room"));
        assertThatThrownBy(() -> BenchmarkChecks.refuses(failing, "| Parameter |\n|---|\n| Width |\n"))
                .hasMessage("no room");
    }

    /** These must tell a fixed output from today's one and from other failures. */
    @Test
    void measurementsAreDescribedByTheirFailure() {
        assertThat(PdfChecks.hangingIndent(10, 25, 25.4)).isNull();
        assertThat(PdfChecks.hangingIndent(10, 25, 10)).contains("starts under the number");
        assertThat(PdfChecks.hangingIndent(10, 25, 18)).contains("starts neither");
        assertThat(PdfChecks.itemSpacing(14.0, 14.4)).isNull();
        assertThat(PdfChecks.itemSpacing(17.0, 14.0)).startsWith("bulleted items are further");
        assertThat(PdfChecks.itemSpacing(14.0, 17.0)).startsWith("numbered items are further");
        assertThat(PdfChecks.lineSpacing(11, 11)).isNull();
        assertThat(PdfChecks.lineSpacing(10.17, 11)).contains("0.9");
        assertThat(PdfChecks.lineSpacing(8, 11)).contains("0.7");
        assertThat(PdfChecks.columnWidths(40, 180)).isNull();
        assertThat(PdfChecks.columnWidths(96, 96)).contains("as wide as");
        assertThat(PdfChecks.columnWidths(180, 40)).contains("wider than");
        assertThat(PdfChecks.smallImage(32, 480)).isNull();
        assertThat(PdfChecks.smallImage(480, 480)).contains("to the full content width");
        assertThat(PdfChecks.smallImage(100, 480)).contains("not to the full content width");
        assertThat(PdfChecks.proportions(new int[]{1200, 750}, 480, 300, 483)).isNull();
        assertThat(PdfChecks.proportions(new int[]{1200, 750}, 480, 400, 483)).startsWith("wrong proportions");
        assertThat(PdfChecks.proportions(new int[]{1200, 750}, 560, 350, 483)).startsWith("wider than");
        assertThat(PdfChecks.space(false, false)).isNull();
        assertThat(PdfChecks.space(true, true)).contains("above and below");
        assertThat(PdfChecks.space(false, true)).contains("space below");
    }

    private static Set<String> failed(List<BenchmarkCheck> checks) {
        assertThat(checks).as("every check must reach every document and not break").allSatisfy(c ->
                assertThat(c.results()).noneMatch(r -> r instanceof Broken || r instanceof NotReached));
        return checks.stream().filter(c -> c.results().stream().anyMatch(r -> r instanceof Failed))
                .map(BenchmarkCheck::id).collect(Collectors.toCollection(TreeSet::new));
    }

    /** The failures of one check, each as "document: observation". */
    private static List<String> failures(List<BenchmarkCheck> checks, String id) {
        return checks.stream().filter(c -> c.id().equals(id)).flatMap(c -> c.results().stream())
                .filter(r -> r instanceof Failed).map(r -> (Failed) r)
                .map(f -> f.target() + ": " + f.observation()).toList();
    }

    // ---- the verdict ----

    @Test
    void newFailureIsAProblem() {
        assertThat(BenchmarkVerdict.problems(List.of(check("a", "wrong")), List.of()))
                .containsExactly("a [document] is a new failure: wrong");
    }

    @Test
    void listedFailureIsAcceptedOnlyWithItsExactObservation() {
        assertThat(BenchmarkVerdict.problems(List.of(check("a", "wrong")), List.of(listing("a", "wrong")))).isEmpty();
        assertThat(BenchmarkVerdict.problems(List.of(check("a", "worse")), List.of(listing("a", "wrong"))))
                .containsExactly("a [document] differs from 9.9-a.txt: worse",
                        "9.9-a.txt is out of date: a no longer fails as listed");
    }

    @Test
    void aDifferentFailureInAnotherDocumentIsNotHidden() {
        BenchmarkCheck check = check("a", "wrong").on(List.of(output("other")), o -> "different");

        assertThat(BenchmarkVerdict.problems(List.of(check), List.of(listing("a", "wrong"))))
                .containsExactly("a [other] differs from 9.9-a.txt: different");
    }

    @Test
    void fixedFailureThatIsStillListedIsAProblem() {
        assertThat(BenchmarkVerdict.problems(List.of(check("a", null)), List.of(listing("a", "wrong"))))
                .containsExactly("9.9-a.txt is out of date: a no longer fails as listed");
    }

    @Test
    void listingCoversEveryDocumentWithTheSameFailure() {
        BenchmarkCheck check = check("a", null).on(List.of(output("other")), o -> "wrong");

        assertThat(BenchmarkVerdict.problems(List.of(check), List.of(listing("a", "wrong")))).isEmpty();
    }

    @Test
    void listingOfAnUnknownCheckIsAProblem() {
        assertThat(BenchmarkVerdict.problems(List.of(check("a", null)), List.of(listing("b", "wrong"))))
                .containsExactly("9.9-b.txt lists an unknown check b");
    }

    @Test
    void twoListingsOfOneCheckAreAProblem() {
        assertThat(BenchmarkVerdict.problems(List.of(check("a", "wrong")),
                List.of(listing("a", "wrong"), new KnownFailure("9.8-a.txt", "a", "wrong"))))
                .containsExactly("9.9-a.txt and 9.8-a.txt list the same check a");
    }

    @Test
    void checksNeedAUniqueIdAndSomethingToLookAt() {
        assertThat(BenchmarkVerdict.problems(List.of(check("a", null), check("a", null)), List.of()))
                .containsExactly("two checks have the id a");
        assertThat(BenchmarkVerdict.problems(
                List.of(new BenchmarkCheck("a", Reads.STRUCTURE, "requirement")), List.of()))
                .containsExactly("a looked at nothing");
    }

    @Test
    void brokenCheckIsNeverAKnownFailure() {
        BenchmarkCheck broken = new BenchmarkCheck("a", Reads.STRUCTURE, "requirement")
                .on(List.of(output("document")), o -> {
                    throw new IllegalStateException("wrong");
                });

        assertThat(BenchmarkVerdict.problems(List.of(broken), List.of(listing("a", "wrong"))))
                .contains("a [document] broke: java.lang.IllegalStateException: wrong");
    }

    @Test
    void missingOutputIsExplainedOnlyByARenderCheckOfTheSameDocument() {
        Rendering<String> missing = new Rendering<>("document", null, "boom");
        BenchmarkCheck check = new BenchmarkCheck("a", Reads.STRUCTURE, "requirement").on(List.of(missing), o -> null);
        BenchmarkCheck sameDocument = new BenchmarkCheck("r", Reads.RENDER, "renders").rendered(List.of(missing));
        BenchmarkCheck otherDocument = new BenchmarkCheck("r", Reads.RENDER, "renders")
                .rendered(List.of(new Rendering<>("other", null, "boom")));
        BenchmarkCheck notARender = new BenchmarkCheck("r", Reads.STRUCTURE, "requirement").rendered(List.of(missing));
        List<KnownFailure> known = List.of(listing("r", "boom"));
        String problem = "a [document] was not reached, and no known failure explains it: boom";

        assertThat(BenchmarkVerdict.problems(List.of(check, sameDocument), known)).isEmpty();
        assertThat(BenchmarkVerdict.problems(List.of(check, otherDocument), known)).containsExactly(problem);
        assertThat(BenchmarkVerdict.problems(List.of(check, notARender), known)).containsExactly(problem);
        assertThat(BenchmarkVerdict.problems(List.of(check, sameDocument),
                List.of(listing("r", "boom"), listing("a", "wrong"))))
                .containsExactly("9.9-a.txt lists a, which was reached nowhere");
        assertThat(BenchmarkCorpusTest.summary(List.of(check, sameDocument), known))
                .contains("not reached: a (STRUCTURE) in document");
        assertThat(check.results()).containsExactly(new NotReached("document", "boom"));
    }

    @Test
    void renderFailureIsDescribedByItsCauseWithoutNumbers() {
        assertThat(Rendering.describe(new IllegalStateException("width 480.27559055118115\n exceeds 465.27563, not 1")))
                .isEqualTo("java.lang.IllegalStateException: width # exceeds #, not #");
        assertThat(Rendering.describe(new IllegalStateException("width 9 exceeds 8")))
                .isEqualTo(Rendering.describe(new IllegalStateException("width 480.28 exceeds 465.28")))
                .isNotEqualTo(Rendering.describe(new IllegalArgumentException("width 9 exceeds 8")))
                .isNotEqualTo(Rendering.describe(new IllegalStateException("height 9 exceeds 8")));
    }

    private static Rendering<String> output(String target) {
        return new Rendering<>(target, "output", null);
    }

    private static BenchmarkCheck check(String id, String observation) {
        return new BenchmarkCheck(id, Reads.STRUCTURE, "requirement")
                .on(List.of(output("document")), o -> observation);
    }

    private static KnownFailure listing(String check, String observed) {
        return new KnownFailure("9.9-" + check + ".txt", check, observed);
    }

    // ---- the files of known failures ----

    @Test
    void knownFailuresAreReadFromTheFolderWithAnyLineEnds(@TempDir Path folder) throws IOException {
        Path first = folder.resolve("9.7-first.txt");
        Files.writeString(first, "check: a\r\nobserved: wrong: \"x\" ≤\r\n");
        Files.writeString(folder.resolve("10.1-second-one.txt"), "check: b\nobserved: bad");

        assertThat(KnownFailure.load(folder)).containsExactlyInAnyOrder(
                new KnownFailure("9.7-first.txt", "a", "wrong: \"x\" ≤"),
                new KnownFailure("10.1-second-one.txt", "b", "bad"));

        Files.delete(first);
        assertThat(KnownFailure.load(folder)).extracting(KnownFailure::check).containsExactly("b");
        assertThat(KnownFailure.load(folder.resolve("missing"))).isEmpty();
    }

    @Test
    void malformedKnownFailuresAreRefused(@TempDir Path folder) throws IOException {
        String valid = "check: a\nobserved: wrong\n";
        for (String name : List.of("first.txt", "1-first.txt", "9.7.txt", "9.7-.txt", "9.7-First.txt", "9.7-first.md")) {
            assertThatThrownBy(() -> KnownFailure.parse(name, valid)).as(name).hasMessageContaining("malformed name");
        }
        for (String content : List.of("", "check: a\n", "observed: wrong\ncheck: a\n", valid + "check: b\n",
                "check: \nobserved: wrong\n", "check: a\nobserved: \n", "check: a\n\nobserved: wrong\n")) {
            assertThatThrownBy(() -> KnownFailure.parse("9.7-first.txt", content)).as(content)
                    .isInstanceOf(IllegalArgumentException.class);
        }
        Files.writeString(folder.resolve("notes.txt"), valid);
        assertThatThrownBy(() -> KnownFailure.load(folder)).hasMessageContaining("malformed name");
    }

    // ---- reading what a PDF draws ----

    /** Draws on one A4 page. */
    @FunctionalInterface
    private interface Drawing {
        void on(PDPageContentStream page) throws IOException;
    }

    private static PdfInk draw(PDRectangle size, Drawing drawing) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(size);
            document.addPage(page);
            try (PDPageContentStream content = new PDPageContentStream(document, page)) {
                drawing.on(content);
            }
            document.save(out);
            return new PdfInk(out.toByteArray());
        }
    }

    private static void text(PDPageContentStream page, String text, float x, float y) throws IOException {
        page.beginText();
        page.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 10);
        page.newLineAtOffset(x, y);
        page.showText(text);
        page.endText();
    }

    private static void fill(PDPageContentStream page, float x, float y, float width, float height)
            throws IOException {
        page.addRect(x, y, width, height);
        page.fill();
    }

    @Test
    void replacedCharactersAreFoundWhateverTheExtractedText() throws IOException {
        COSDictionary actualText = new COSDictionary();
        actualText.setString(COSName.ACTUAL_TEXT, "ab");
        PdfInk ink = draw(PDRectangle.A4, page -> {
            page.beginMarkedContent(COSName.getPDFName("Span"), PDPropertyList.create(actualText));
            text(page, "??", 100, 500);
            page.endMarkedContent();
        });

        assertThat(ink.extractedText().strip()).isEqualTo("ab");
        assertThat(ink.drawnText()).isEqualTo("??");
        assertThat(ink.glyphs()).hasSize(2).allMatch(PdfInk.Glyph::isReplaced);
    }

    @Test
    void missingCharactersAreNamed() throws IOException {
        PdfInk ink = draw(PDRectangle.A4, page -> text(page, "ba??", 100, 500));

        assertThat(PdfChecks.notDrawn("ab", ink.glyphs())).isNull();
        assertThat(PdfChecks.notDrawn("abcd", ink.glyphs())).isEqualTo("not drawn: U+0063 U+0064");
        assertThat(PdfChecks.notDrawn("aab", ink.glyphs())).isEqualTo("not drawn: U+0061");
    }

    @Test
    void emojiIsFoundAsAShapeAndNamedWhenReplaced() throws IOException {
        Drawing fourSymbols = page -> {
            text(page, "Emoji:", 100, 500);
            fill(page, 140, 498, 10, 10);
            text(page, "?", 155, 500);
            text(page, "??", 165, 500);
            fill(page, 180, 498, 10, 10);
        };
        PdfInk ink = draw(PDRectangle.A4, page -> {
            fourSymbols.on(page);
            text(page, "x", 195, 500);
        });

        assertThat(PdfChecks.emoji(ink, 0)).isNull();
        assertThat(PdfChecks.emoji(ink, 1)).isEqualTo("not drawn: U+2705");
        assertThat(PdfChecks.emoji(ink, 2)).isEqualTo("not drawn: U+26A0 U+FE0F");
        assertThat(PdfChecks.emoji(ink, 3)).isNull();
        assertThat(PdfChecks.emoji(ink, 4)).isEqualTo("neither the emoji nor a replacement is drawn");
        assertThat(PdfChecks.emoji(draw(PDRectangle.A4, fourSymbols), 0))
                .isEqualTo("expected 5 separate symbols but found 4");
    }

    /** A gradient from red to blue across x 0..100, as an axial shading. */
    private static PDShadingType2 redToBlue() {
        COSDictionary function = new COSDictionary();
        function.setInt(COSName.FUNCTION_TYPE, 2);
        function.setItem(COSName.DOMAIN, floats(0, 1));
        function.setItem(COSName.C0, floats(1, 0, 0));
        function.setItem(COSName.C1, floats(0, 0, 1));
        function.setInt(COSName.N, 1);
        PDShadingType2 shading = new PDShadingType2(new COSDictionary());
        shading.setShadingType(PDShading.SHADING_TYPE2);
        shading.setColorSpace(PDDeviceRGB.INSTANCE);
        shading.setCoords(floats(0, 0, 100, 0));
        shading.setFunction(new PDFunctionType2(function));
        return shading;
    }

    private static COSArray floats(float... values) {
        COSArray array = new COSArray();
        for (float value : values) {
            array.add(new COSFloat(value));
        }
        return array;
    }

    @Test
    void shadingIsAFillOverItsClipAndOtherMarksKeepTheirSize() throws IOException {
        PdfInk ink = draw(PDRectangle.A4, page -> {
            page.saveGraphicsState();
            page.addRect(140, 498, 10, 10);
            page.clip();
            page.shadingFill(redToBlue());
            text(page, "Clipped", 100, 500);
            fill(page, 100, 400, 50, 20);
            page.restoreGraphicsState();
            fill(page, 200, 300, 30, 30);
        });

        assertThat(ink.marks()).hasSize(10);
        PdfInk.Fill shading = (PdfInk.Fill) ink.marks().get(0);
        assertThat(shading.bounds()).isEqualTo(new Rectangle2D.Double(140, 498, 10, 10));
        assertThat(shading.opaque()).isTrue();
        assertThat(shading.rgb() & 0xFFFFFF).isEqualTo(0xFF0000);
        // A glyph and a fill inside the clip are still recorded at their full size.
        assertThat(ink.drawnText()).isEqualTo("Clipped");
        assertThat(ink.find("Clipped").get(0).x()).isEqualTo(100.0);
        assertThat(ink.marks().get(8).bounds()).isEqualTo(new Rectangle2D.Double(100, 400, 50, 20));
        assertThat(ink.marks().get(9).bounds()).isEqualTo(new Rectangle2D.Double(200, 300, 30, 30));

        PdfInk unclipped = draw(PDRectangle.A4, page -> page.shadingFill(redToBlue()));
        assertThat(unclipped.marks()).singleElement().extracting(PdfInk.Mark::bounds)
                .isEqualTo(new Rectangle2D.Double(0, 0, PDRectangle.A4.getWidth(), PDRectangle.A4.getHeight()));
    }

    @Test
    void emojiDrawnAsAGradientIsFound() throws IOException {
        PdfInk ink = draw(PDRectangle.A4, page -> {
            text(page, "Emoji:", 100, 500);
            for (int slot = 0; slot < 5; slot++) {
                page.saveGraphicsState();
                page.addRect(140 + 15 * slot, 498, 10, 10);
                page.clip();
                page.shadingFill(redToBlue());
                page.restoreGraphicsState();
            }
        });

        for (int slot = 0; slot < 5; slot++) {
            assertThat(PdfChecks.emoji(ink, slot)).isNull();
        }
    }

    @Test
    void invisibleTextIsExtractedButNotDrawn() throws IOException {
        PdfInk ink = draw(PDRectangle.A4, page -> {
            text(page, "Emoji:", 100, 500);
            page.setRenderingMode(RenderingMode.NEITHER);
            for (int slot = 0; slot < 5; slot++) {
                text(page, "x", 140 + 15 * slot, 500);
            }
            page.setRenderingMode(RenderingMode.NEITHER_CLIP);
            text(page, "Clip", 100, 400);
            page.setRenderingMode(RenderingMode.STROKE);
            text(page, "Outline", 100, 300);
        });

        assertThat(ink.extractedText()).contains("x", "Clip");
        assertThat(ink.drawnText()).isEqualTo("Emoji:Outline");
        assertThat(PdfChecks.emoji(ink, 0)).isEqualTo("expected 5 separate symbols but found 0");
    }

    @Test
    void textUnderALaterBackgroundIsCovered() throws IOException {
        assertThat(PdfChecks.textNotCovered(draw(PDRectangle.A4, page -> {
            text(page, "Text", 100, 500);
            fill(page, 90, 490, 100, 12);
        }))).isEqualTo("a background covers text: Text");
        assertThat(PdfChecks.textNotCovered(draw(PDRectangle.A4, page -> {
            fill(page, 90, 490, 100, 12);
            text(page, "Text", 100, 500);
            fill(page, 90, 502, 100, 1);
            fill(page, 90, 470, 100, 12);
        }))).isNull();
    }

    @Test
    void rowLineUnderALaterBackgroundIsPartlyCovered() throws IOException {
        Drawing line = page -> {
            page.moveTo(100, 500);
            page.lineTo(300, 500);
            page.stroke();
        };
        assertThat(PdfChecks.rowLines(draw(PDRectangle.A4, page -> {
            line.on(page);
            fill(page, 100, 480, 200, 20);
        }))).endsWith("in percent: [50]");
        assertThat(PdfChecks.rowLines(draw(PDRectangle.A4, page -> {
            fill(page, 100, 480, 200, 20);
            line.on(page);
        }))).isNull();
        assertThat(PdfChecks.rowLines(draw(PDRectangle.A4, page -> {
            line.on(page);
            fill(page, 100, 480, 200, 20);
            line.on(page);
        }))).isNull();
        assertThat(PdfChecks.rowLines(draw(PDRectangle.A4, page -> text(page, "Text", 100, 500))))
                .isEqualTo("no lines between rows are found");
    }

    @Test
    void marksOutsideTheMarginsAreFound() throws IOException {
        DocumentInsets margin = new DocumentInsets(50, 50, 50, 50);

        assertThat(PdfChecks.insideMargins(draw(PDRectangle.A4, page -> text(page, "Text", 100, 500)), margin))
                .isNull();
        assertThat(PdfChecks.insideMargins(draw(PDRectangle.A4, page -> text(page, "Text", 530, 500)), margin))
                .isEqualTo("outside the margins: the text Text");
        assertThat(PdfChecks.insideMargins(draw(PDRectangle.A4, page -> fill(page, 40, 500, 20, 20)), margin))
                .isEqualTo("outside the margins: a fill");
    }

    @Test
    void headingAtTheEndOfItsPageIsFound() throws IOException {
        List<BenchmarkSource.Heading> headings = List.of(new BenchmarkSource.Heading(2, "Heading"));

        assertThat(PdfChecks.headingsBeforeContent(draw(PDRectangle.A4, page -> {
            text(page, "Heading", 100, 500);
            text(page, "Text", 100, 480);
        }), headings)).isNull();
        assertThat(PdfChecks.headingsBeforeContent(draw(PDRectangle.A4, page -> {
            text(page, "Text", 100, 520);
            text(page, "Heading", 100, 500);
        }), headings)).isEqualTo("1 headings have nothing below them on their page");
    }

    @Test
    void blankAndWronglySizedPagesAreFound() throws IOException {
        assertThat(PdfChecks.pages(draw(PDRectangle.A4, page -> text(page, "Text", 100, 500)))).isNull();
        assertThat(PdfChecks.pages(draw(PDRectangle.A4, page -> fill(page, 100, 500, 20, 20))))
                .isEqualTo("a page is blank");
        assertThat(PdfChecks.pages(draw(PDRectangle.LETTER, page -> text(page, "Text", 100, 500))))
                .isEqualTo("a page is not A4");
    }
}
