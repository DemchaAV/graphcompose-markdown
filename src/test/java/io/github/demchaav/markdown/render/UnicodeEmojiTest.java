package io.github.demchaav.markdown.render;

import com.demcha.compose.document.dsl.RichText;
import com.demcha.compose.document.node.ExternalLinkTarget;
import com.demcha.compose.document.node.InlineRun;
import com.demcha.compose.document.node.InlineShapeRun;
import com.demcha.compose.document.node.InlineSvgRun;
import com.demcha.compose.document.node.InlineTextRun;
import com.demcha.compose.document.node.InternalLinkTarget;
import com.demcha.compose.document.style.DocumentTextStyle;
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.diagnostics.RemovedCharacter;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.LinkRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.style.InlineStyle;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.interactive.action.PDActionGoTo;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotation;
import org.apache.pdfbox.pdmodel.interactive.annotation.PDAnnotationLink;
import org.apache.pdfbox.text.PDFTextStripper;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Unicode emoji typed in the text ({@code 🚀}, not {@code :rocket:}) are drawn as the optional
 * {@code graph-compose-emoji} set's vector glyphs in PDF output, copy from the PDF as written, stay
 * text in DOCX (Word draws them itself), and stay text — reported as missing glyphs — when the set
 * lacks them. The set is on the test classpath.
 */
class UnicodeEmojiTest {

    private static final InlineStyle BASE =
            new MarkdownStyles(DefaultMarkdownTheme.light().tokens()).paragraphInline();
    private static final UnicodeEmoji SET = UnicodeEmoji.getDefault();

    private static final String ROCKET = "🚀";              // 🚀
    private static final String CHECK = "✅";                     // ✅
    private static final String WARNING = "⚠️";             // ⚠️
    private static final String PAGE = "📄";                // 📄
    private static final String LAPTOP = "💻";              // 💻
    private static final String TECHNOLOGIST = "👩‍💻";       // 👩‍💻
    private static final String RAINBOW_FLAG = "🏳️‍🌈"; // 🏳️‍🌈
    private static final String THUMBS_UP_MEDIUM = "👍🏽";         // 👍🏽
    private static final String FLAG_UA = "🇺🇦";                 // 🇺🇦
    private static final String KEYCAP_ONE = "1️⃣";                          // 1️⃣

    private static final String FIVE = ROCKET + " " + CHECK + " " + WARNING + " " + PAGE + " " + LAPTOP;

    // ------------------------------------------------------------ the rules of the lookup

    @Test
    void theSetIsOnTheTestClasspath() {
        assertThat(SET.isAvailable()).isTrue();
    }

    @Test
    void anEmojiTheSetHoldsIsFoundByItsShortcode() {
        assertThat(SET.match(ROCKET + " go", 0)).isEqualTo(new UnicodeEmoji.Match(2, "rocket", ROCKET));
        assertThat(SET.match("a " + CHECK, 2)).isEqualTo(new UnicodeEmoji.Match(3, "white_check_mark", CHECK));
    }

    @Test
    void aVariationSelectorSixteenBelongsToTheEmoji() {
        UnicodeEmoji.Match match = SET.match(WARNING + "!", 0);
        assertThat(match.shortcode()).isEqualTo("warning");
        assertThat(match.text()).isEqualTo(WARNING);
        assertThat(match.end()).isEqualTo(2);
    }

    @Test
    void aTextDefaultCharacterIsAnEmojiOnlyWithVariationSelectorSixteen() {
        assertThat(SET.match("⚠ care", 0)).as("bare ⚠ is text").isNull();
        assertThat(SET.match("™", 0)).as("bare ™ is text").isNull();
        assertThat(SET.match("❤", 0)).as("bare ❤ is text").isNull();
        assertThat(SET.match("❤️", 0).shortcode()).isEqualTo("heart");
        assertThat(SET.match("™️", 0).shortcode()).isEqualTo("tm");
    }

    @Test
    void variationSelectorFifteenKeepsTheCharacterText() {
        UnicodeEmoji.Match match = SET.match(ROCKET + "︎ x", 0);
        assertThat(match.drawable()).isFalse();
        assertThat(match.text()).isEqualTo(ROCKET + "︎");
    }

    @Test
    void theLongestSequenceWinsSoAZwjSequenceIsOneGlyph() {
        UnicodeEmoji.Match technologist = SET.match(TECHNOLOGIST + " codes", 0);
        assertThat(technologist.shortcode()).isEqualTo("woman_technologist");
        assertThat(technologist.text()).isEqualTo(TECHNOLOGIST);

        UnicodeEmoji.Match flag = SET.match(RAINBOW_FLAG, 0);
        assertThat(flag.shortcode()).as("U+FE0F inside the sequence is skipped").isEqualTo("rainbow_flag");
        assertThat(flag.end()).isEqualTo(RAINBOW_FLAG.length());
    }

    @Test
    void aSequenceTheSetLacksStaysTextAsAWhole() {
        UnicodeEmoji.Match skinTone = SET.match(THUMBS_UP_MEDIUM + " ok", 0);
        assertThat(skinTone.drawable()).as("no skin tones in the set").isFalse();
        assertThat(skinTone.text()).isEqualTo(THUMBS_UP_MEDIUM);

        UnicodeEmoji.Match zwjTail = SET.match(ROCKET + "‍" + ROCKET, 0);
        assertThat(zwjTail.drawable()).as("a ZWJ after the longest match").isFalse();
        assertThat(zwjTail.end()).isEqualTo(5);

        assertThat(SET.match(FLAG_UA, 0)).as("no regional-indicator flags in the set").isNull();
        assertThat(SET.match(KEYCAP_ONE, 0)).as("no keycaps in the set").isNull();
    }

    @Test
    void withoutTheSetNothingMatches() throws IOException {
        try (URLClassLoader empty = new URLClassLoader(new URL[0], null)) {
            UnicodeEmoji absent = new UnicodeEmoji(empty);
            assertThat(absent.isAvailable()).isFalse();
            assertThat(absent.match(ROCKET, 0)).isNull();

            RichText rich = RichText.empty();
            EmojiShapes.append(rich, "go " + ROCKET, DocumentTextStyle.DEFAULT, 12.0, absent);
            assertThat(rich.runs()).singleElement().isInstanceOfSatisfying(InlineTextRun.class,
                    run -> assertThat(run.text()).isEqualTo("go " + ROCKET));
        }
        assertThat(UnicodeEmoji.none().isAvailable()).isFalse();
        assertThat(UnicodeEmoji.none().match(ROCKET, 0)).isNull();
    }

    @Test
    void theTextDefaultTableIsTheUnicodeDataOfTheRunningJdk() throws Exception {
        Method isEmoji;
        Method isEmojiPresentation;
        try {
            isEmoji = Character.class.getMethod("isEmoji", int.class);
            isEmojiPresentation = Character.class.getMethod("isEmojiPresentation", int.class);
        } catch (NoSuchMethodException olderJdk) {
            return; // Java 17 has no emoji properties to compare with
        }
        List<Integer> fromJdk = new ArrayList<>();
        for (int cp = 0; cp <= Character.MAX_CODE_POINT; cp++) {
            if ((boolean) isEmoji.invoke(null, cp) && !(boolean) isEmojiPresentation.invoke(null, cp)) {
                fromJdk.add(cp);
            }
        }
        List<Integer> held = new ArrayList<>();
        for (int cp : UnicodeEmoji.TEXT_DEFAULT) {
            held.add(cp);
        }
        // a newer JDK may know newer emoji; every code point held here must still be one, and
        // every one the JDK knows up to the last held must be held
        assertThat(fromJdk).containsAll(held);
        int last = held.get(held.size() - 1);
        assertThat(held).containsAll(fromJdk.stream().filter(cp -> cp <= last).toList());
        assertThat(held).isSorted();
    }

    @Test
    void anEmojiTheRunningJavaDoesNotKnowStaysTextInEveryOutput(@TempDir Path dir) throws IOException {
        int unknown = 0x2FFFE; // a noncharacter: unassigned in every Java version
        assertThat(Character.getType(unknown)).isEqualTo((int) Character.UNASSIGNED);
        Path index = dir.resolve(UnicodeEmoji.INDEX);
        Files.createDirectories(index.getParent());
        Files.writeString(index, "future=" + Integer.toHexString(unknown) + "\nrocket=1f680\n");
        try (URLClassLoader loader = new URLClassLoader(new URL[]{dir.toUri().toURL()}, null)) {
            UnicodeEmoji set = new UnicodeEmoji(loader);
            String future = Character.toString(unknown);

            UnicodeEmoji.Match match = set.match(future + " x", 0);
            assertThat(match.drawable()).isFalse();
            assertThat(match.text()).isEqualTo(future);
            assertThat(set.match(ROCKET, 0).shortcode()).isEqualTo("rocket");
        }
    }

    // ------------------------------------------------------------ the inline renderer

    @Test
    void aTypedEmojiBecomesTheSetsGlyphCarryingTheEmojiAsItsText() {
        RichText rich = new InlineRenderer().render(List.of(new TextRun("go " + WARNING + " now")), BASE);

        List<InlineRun> runs = rich.runs();
        assertThat(runs).hasSize(3);
        assertThat(((InlineTextRun) runs.get(0)).text()).isEqualTo("go ");
        assertThat(runs.get(1)).isInstanceOfSatisfying(InlineSvgRun.class,
                svg -> assertThat(svg.icon().text()).isEqualTo(WARNING));
        assertThat(((InlineTextRun) runs.get(2)).text()).isEqualTo(" now");

        // the text is the emoji as written, an optional U+FE0F included, not the set's own text
        RichText selected = new InlineRenderer().render(List.of(new TextRun(ROCKET + "️")), BASE);
        assertThat(selected.runs()).singleElement().isInstanceOfSatisfying(InlineSvgRun.class,
                svg -> assertThat(svg.icon().text()).isEqualTo(ROCKET + "️"));
    }

    @Test
    void anEmojiTheSetLacksStaysInTheText() {
        RichText alone = new InlineRenderer().render(List.of(new TextRun("ok " + THUMBS_UP_MEDIUM + " " + FLAG_UA)), BASE);

        assertThat(alone.runs()).singleElement().isInstanceOfSatisfying(InlineTextRun.class,
                run -> assertThat(run.text()).isEqualTo("ok " + THUMBS_UP_MEDIUM + " " + FLAG_UA));

        // beside a drawn emoji, the text runs around the glyph still hold the lacking ones
        RichText beside = new InlineRenderer().render(
                List.of(new TextRun("ok " + THUMBS_UP_MEDIUM + " " + ROCKET + " " + FLAG_UA)), BASE);

        assertThat(beside.runs()).hasSize(3);
        assertThat(((InlineTextRun) beside.runs().get(0)).text()).isEqualTo("ok " + THUMBS_UP_MEDIUM + " ");
        assertThat(beside.runs().get(1)).isInstanceOf(InlineSvgRun.class);
        assertThat(((InlineTextRun) beside.runs().get(2)).text()).isEqualTo(" " + FLAG_UA);
    }

    @Test
    void keptAsTextEveryTypedEmojiStaysAndGeometricOnesStayShapes() {
        InlineRenderer drawn = new InlineRenderer();
        InlineRenderer kept = drawn.withTypedEmojiDrawn(false);

        RichText rich = kept.render(List.of(new TextRun(ROCKET + " 🔴 " + TECHNOLOGIST)), BASE); // 🚀 🔴 👩‍💻

        assertThat(rich.runs()).noneMatch(InlineSvgRun.class::isInstance);
        assertThat(rich.runs()).filteredOn(InlineShapeRun.class::isInstance).hasSize(1);
        assertThat(texts(rich)).isEqualTo(ROCKET + "  " + TECHNOLOGIST);
        assertThat(kept.typedEmoji()).isSameAs(UnicodeEmoji.none());
        assertThat(drawn.typedEmoji()).isSameAs(UnicodeEmoji.getDefault());
    }

    @Test
    void theSwitchReturnsACopyAndKeepsTheResolvers() {
        InlineRenderer drawn = new InlineRenderer(null, source -> java.util.Optional.of(new byte[]{1}));
        InlineRenderer kept = drawn.withTypedEmojiDrawn(false);

        assertThat(drawn.withTypedEmojiDrawn(true)).as("drawn is the default").isSameAs(drawn);
        assertThat(kept).isNotSameAs(drawn);
        assertThat(kept.imageResolverOrNull()).isSameAs(drawn.imageResolverOrNull());
        assertThat(kept.withTypedEmojiDrawn(true).typedEmoji()).isSameAs(UnicodeEmoji.getDefault());
        assertThat(drawn.typedEmoji()).as("the original is unchanged").isSameAs(UnicodeEmoji.getDefault());
    }

    @Test
    void inAnExternalLinkTheGlyphAndTheWordsCarryTheLink() {
        List<InlineNode> nodes = List.of(new LinkRun("https://example.com", null, List.of(new TextRun(ROCKET + " go"))));

        RichText rich = new InlineRenderer().render(nodes, BASE);

        assertThat(rich.runs()).hasSize(2);
        assertThat(((InlineSvgRun) rich.runs().get(0)).linkTarget()).isInstanceOf(ExternalLinkTarget.class);
        assertThat(((InlineTextRun) rich.runs().get(1)).linkTarget()).isInstanceOf(ExternalLinkTarget.class);
    }

    @Test
    void inAnInDocumentLinkTheWordsKeepTheJump() {
        String markdown = "# Top\n\n[" + ROCKET + " back up](#top)\n";

        byte[] pdf = MarkdownComposer.builder().build().render(markdown).toPdfBytes();

        assertThat(pdfText(pdf)).contains(ROCKET + " back up");
        assertThat(inDocumentJumps(pdf)).as("the words jump to the heading").isPositive();
    }

    @Test
    void anInDocumentLinkOfEmojiAloneKeepsItsJumpAsText() {
        byte[] pdf = MarkdownComposer.builder().build().render("# Top\n\n[" + ROCKET + "](#top)\n").toPdfBytes();

        assertThat(inDocumentJumps(pdf)).as("a glyph takes no jump, so the link stays text").isPositive();
        RichText external = new InlineRenderer().render(
                List.of(new LinkRun("https://example.com", null, List.of(new TextRun(ROCKET)))), BASE);
        assertThat(external.runs()).singleElement().isInstanceOf(InlineSvgRun.class);
    }

    /** The link annotations that jump within the document (not to a URI). */
    private static int inDocumentJumps(byte[] pdf) {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            int jumps = 0;
            for (PDPage page : doc.getPages()) {
                for (PDAnnotation annotation : page.getAnnotations()) {
                    if (annotation instanceof PDAnnotationLink link
                            && (link.getDestination() != null || link.getAction() instanceof PDActionGoTo)) {
                        jumps++;
                    }
                }
            }
            return jumps;
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    // ------------------------------------------------------------ the outputs

    private static final String DOCUMENT = """
            # Status

            Release: %s

            | Item | Done |
            |---|---|
            | Build | %s |

            [%s site](https://example.com) and %s writes code.

            ```
            deploy %s
            ```
            """.formatted(FIVE, CHECK, ROCKET, TECHNOLOGIST, ROCKET);

    @Test
    void thePdfDrawsTheGlyphsAndCopiesAsTheOriginalText() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.builder().build().render(DOCUMENT);

        String text = pdfText(rendered.toPdfBytes());

        assertThat(text).contains("Release: " + FIVE);
        assertThat(text).contains("Build " + CHECK);
        assertThat(text).contains(ROCKET + " site");
        assertThat(text).contains(TECHNOLOGIST + " writes code");
        assertThat(text).contains("deploy " + ROCKET);
        assertThat(text).doesNotContain("?");
        assertThat(rendered.diagnostics()).as("a drawn emoji is no missing glyph").isEmpty();
    }

    @Test
    void theDocxKeepsTypedEmojiAsTextForWordToDraw() {
        byte[] docx = MarkdownComposer.builder().build().render(DOCUMENT).toDocxBytes();

        String xml = entry(docx, "word/document.xml");
        assertThat(xml).contains("Release: " + FIVE);
        assertThat(xml).contains(">" + CHECK + "<");
        assertThat(xml).contains(TECHNOLOGIST + " writes code");
        assertThat(xml).contains("deploy " + ROCKET); // code keeps its spaces as no-break spaces
        assertThat(xml).doesNotContain("<w:drawing>").doesNotContain("<w:drawing ");
        assertThat(entries(docx)).noneMatch(name -> name.startsWith("word/media/"));
    }

    @Test
    void anEmojiTheSetLacksIsAMissingGlyphAndAQuestionMarkInThePdf() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.builder().build()
                .render("Thumbs " + THUMBS_UP_MEDIUM + " and " + ROCKET + "\n");

        List<MarkdownDiagnostic> diagnostics = rendered.diagnostics();

        assertThat(diagnostics).allMatch(MissingGlyph.class::isInstance);
        assertThat(diagnostics).extracting(d -> ((MissingGlyph) d).codePoint())
                .containsExactlyInAnyOrder(0x1F44D, 0x1F3FD);
        assertThat(pdfText(rendered.toPdfBytes())).contains("Thumbs ??").contains(ROCKET);
    }

    @Test
    void diagnosticsComeFromThePdfShapedDocumentEvenWhenTheDocxIsWrittenFirst() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.builder().strictMode(true).build()
                .render("Ship it " + ROCKET + "\n");

        byte[] docx = rendered.toDocxBytes();

        assertThat(entry(docx, "word/document.xml")).contains("Ship it " + ROCKET);
        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(pdfText(rendered.toPdfBytes())).contains("Ship it " + ROCKET);
    }

    @Test
    void strictDocxStillRefusesARemovedCharacterBesideAnEmoji() {
        MarkdownComposer.Rendered rendered = MarkdownComposer.builder().strictMode(true).build()
                .render("Ship " + ROCKET + " \n");

        assertThatThrownBy(rendered::toDocxBytes).isInstanceOf(MarkdownDiagnosticsException.class);
        assertThat(rendered.diagnostics()).singleElement()
                .isInstanceOf(RemovedCharacter.class);
    }

    // ------------------------------------------------------------ helpers

    private static String texts(RichText rich) {
        StringBuilder text = new StringBuilder();
        for (InlineRun run : rich.runs()) {
            if (run instanceof InlineTextRun t) {
                text.append(t.text());
            }
        }
        return text.toString();
    }

    private static String pdfText(byte[] pdf) {
        try (PDDocument doc = Loader.loadPDF(pdf)) {
            return new PDFTextStripper().getText(doc);
        } catch (IOException e) {
            throw new AssertionError(e);
        }
    }

    private static List<String> entries(byte[] zip) {
        List<String> names = new ArrayList<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                names.add(e.getName());
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        return names;
    }

    private static String entry(byte[] zip, String name) {
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                if (e.getName().equals(name)) {
                    return new String(in.readAllBytes(), StandardCharsets.UTF_8);
                }
            }
        } catch (IOException e) {
            throw new AssertionError(e);
        }
        throw new AssertionError("no " + name);
    }
}
