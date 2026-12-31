package io.github.demchaav.markdown.media;

import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.diagnostics.UnavailableImage;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.model.ImageNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.inline.ImageRun;
import io.github.demchaav.markdown.model.inline.TextRun;
import io.github.demchaav.markdown.render.BuiltinRenderers;
import io.github.demchaav.markdown.render.InlineRenderer;
import io.github.demchaav.markdown.render.NodeRenderer;
import io.github.demchaav.markdown.render.RenderContext;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/**
 * Images the outputs cannot show: a source the resolver gives nothing for, or bytes that are not
 * a picture the outputs can draw. Each is reported as an {@link UnavailableImage} with its line,
 * every output shows its alt text instead, and strict mode refuses the document.
 */
class ImageDiagnosticsTest {

    private static MarkdownTheme theme(ImageResolver resolver) {
        return MarkdownTheme.builder(DefaultMarkdownTheme.light()).imageResolver(resolver).build();
    }

    private static final MarkdownTheme THEME = theme(new DefaultImageResolver(ImageReadBack.IMAGES));
    private static final MarkdownComposer COMPOSER = MarkdownComposer.create(THEME);
    private static final MarkdownComposer STRICT = MarkdownComposer.builder().theme(THEME).strictMode(true).build();

    private static List<UnavailableImage> unavailable(MarkdownComposer.Rendered rendered) {
        return rendered.diagnostics().stream()
                .filter(UnavailableImage.class::isInstance).map(UnavailableImage.class::cast).toList();
    }

    @Test
    void aMissingImageIsReportedWithItsLineAndEveryOutputKeepsItsAltText() {
        String markdown = "# Title\n\n![Missing figure](missing.png)\n\nText with ![missing icon](gone.png) inside.\n";

        MarkdownComposer.Rendered rendered = COMPOSER.render(markdown);

        assertThat(unavailable(rendered)).containsExactly(
                new UnavailableImage("missing.png", "Missing figure", OptionalInt.of(3)),
                new UnavailableImage("gone.png", "missing icon", OptionalInt.of(5)));
        assertThat(unavailable(rendered)).extracting(MarkdownDiagnostic::message).containsExactly(
                "line 3: image not shown: missing.png (alt text kept)",
                "line 5: image not shown: gone.png (alt text kept)");
        byte[] pdf = rendered.toPdfBytes();
        assertThat(ImageReadBack.pdfImages(pdf)).isEmpty();
        assertThat(ImageReadBack.pdfText(pdf)).contains("[Missing figure]", "Text with missing icon inside.");
        assertThat(ImageReadBack.docxText(rendered.toDocxBytes()))
                .contains("[Missing figure]", "Text with missing icon inside.");
    }

    @Test
    void bytesThatAreNotAPictureAreReportedAndNoOutputFails() {
        // Resolved, but not drawable: random bytes, a PNG cut short after its header, an SVG.
        String markdown = """
                ![Corrupt](corrupt.png)

                ![Cut short](truncated.png)

                ![Vector](vector.svg)

                Inline ![corrupt icon](corrupt.png), ![cut icon](truncated.png) and ![svg icon](vector.svg).
                """;

        MarkdownComposer.Rendered rendered = COMPOSER.render(markdown);

        assertThat(unavailable(rendered)).extracting(UnavailableImage::source, UnavailableImage::line)
                .containsExactly(
                        tuple("corrupt.png", OptionalInt.of(1)),
                        tuple("truncated.png", OptionalInt.of(3)),
                        tuple("vector.svg", OptionalInt.of(5)),
                        tuple("corrupt.png", OptionalInt.of(7)),
                        tuple("truncated.png", OptionalInt.of(7)),
                        tuple("vector.svg", OptionalInt.of(7)));
        byte[] pdf = rendered.toPdfBytes();
        assertThat(ImageReadBack.pdfImages(pdf)).isEmpty();
        assertThat(ImageReadBack.pdfText(pdf)).contains("[Corrupt]", "[Cut short]", "[Vector]",
                "Inline corrupt icon, cut icon and svg icon.");
        assertThat(ImageReadBack.docxImages(rendered.toDocxBytes())).isEmpty();
        assertThat(rendered.toImages(36)).hasSize(1);
    }

    @Test
    void aFormatTheJdkReadsButThePdfCannotDrawIsReported() {
        // WBMP has a reader in the JDK, but the PDF backend refuses it; TIFF it draws.
        MarkdownComposer.Rendered rendered = COMPOSER.render("![Wireless](picture.wbmp)\n\n![Scan](picture.tiff)\n");

        assertThat(unavailable(rendered)).containsExactly(
                new UnavailableImage("picture.wbmp", "Wireless", OptionalInt.of(1)));
        byte[] pdf = rendered.toPdfBytes();
        assertThat(ImageReadBack.pdfImages(pdf)).extracting(ImageReadBack.Drawn::pixelWidth).containsExactly(60);
        assertThat(ImageReadBack.pdfText(pdf)).contains("[Wireless]");
        assertThat(ImageReadBack.docxImages(rendered.toDocxBytes())).hasSize(1);
    }

    @Test
    void anImageInsideAnUndefinedReferenceIsNotCountedForLines() {
        // [..][nope] has no definition, so it is shown as text and its image is not rendered.
        List<UnavailableImage> found = unavailable(COMPOSER.render("[![x](a.png)][nope]\n\n![y](a.png)\n"));

        assertThat(found).containsExactly(new UnavailableImage("a.png", "y", OptionalInt.of(3)));
    }

    @Test
    void aDrawableImageIsNotReported() {
        MarkdownComposer.Rendered rendered = STRICT.render(
                "![Logo](small.png)\n\n![Photo](photo.jpg) and ![clear](transparent.png)\n");

        assertThat(rendered.diagnostics()).isEmpty();
        assertThat(ImageReadBack.pdfImages(rendered.toPdfBytes())).hasSize(3);
    }

    @Test
    void anImageWithoutAltTextShowsItsSourceAndSaysSo() {
        MarkdownComposer.Rendered rendered = COMPOSER.render("![](missing.png)\n\nA ![](gone.png) here.\n");

        assertThat(unavailable(rendered)).extracting(MarkdownDiagnostic::message).containsExactly(
                "line 1: image not shown: missing.png (no alt text, the source is shown)",
                "line 3: image not shown: gone.png (no alt text, the source is shown)");
        assertThat(ImageReadBack.pdfText(rendered.toPdfBytes())).contains("[missing.png]", "A gone.png here.");
    }

    @Test
    void anImageWrittenLikeAnEmojiReadsAsOneAndShowsItsShortcodeText() {
        // An alt text that is the source between colons is how an emoji is reported, so the
        // message cannot tell this image from one; the ":a.png:" text it names is what shows.
        // An alt text is plain text, so a shortcode the emoji set knows is its emoji character
        // there: ":rocket:" is no longer the source between colons, and reads as an image.
        MarkdownComposer.Rendered rendered = COMPOSER.render(
                "![:rocket:](rocket)\n\n![:a.png:](a.png)\n\n![Rocket](rocket.png)\n");

        assertThat(unavailable(rendered)).extracting(MarkdownDiagnostic::message).containsExactly(
                "line 1: image not shown: rocket (alt text kept)",
                "line 3: emoji image not shown: a.png (shown as the emoji or as :a.png: text)",
                "line 5: image not shown: rocket.png (alt text kept)");
        assertThat(unavailable(rendered)).extracting(UnavailableImage::alt)
                .containsExactly("\uD83D\uDE80", ":a.png:", "Rocket");
        // The emoji character stands in place of the first image; the body face has no glyph
        // for it, which is reported (MissingGlyph), so the shortcode text is no longer drawn.
        assertThat(ImageReadBack.pdfText(rendered.toPdfBytes())).contains(":a.png:", "Rocket").doesNotContain(":rocket:");
        assertThat(rendered.diagnostics()).filteredOn(MissingGlyph.class::isInstance)
                .extracting(d -> ((MissingGlyph) d).codePoint()).containsExactly(0x1F680);
    }

    @Test
    void everyPlaceIsReportedInDocumentOrderWithItsLine() {
        String markdown = """
                # Places

                - ![in a list](gone-1.png)

                > ![in a quote](gone-2.png)

                | a |
                |---|
                | ![in a cell](gone-3.png) |

                [![in a link](gone-4.png)](https://example.com) and ![ref][logo]

                Again ![ok](small.png) ![in a list](gone-1.png) and a note[^1].

                [logo]: gone-5.png
                [^1]: A note ![in a note](gone-6.png)
                """;

        List<UnavailableImage> found = unavailable(COMPOSER.render(markdown));

        assertThat(found).containsExactly(
                new UnavailableImage("gone-1.png", "in a list", OptionalInt.of(3)),
                new UnavailableImage("gone-2.png", "in a quote", OptionalInt.of(5)),
                new UnavailableImage("gone-3.png", "in a cell", OptionalInt.of(9)),
                new UnavailableImage("gone-4.png", "in a link", OptionalInt.of(11)),
                new UnavailableImage("gone-5.png", "ref", OptionalInt.of(11)),
                new UnavailableImage("gone-1.png", "in a list", OptionalInt.of(13)),
                new UnavailableImage("gone-6.png", "in a note", OptionalInt.of(16)));
    }

    @Test
    void aModelBuiltByHandIsReportedWithoutLines() {
        MarkdownDocument document = new MarkdownDocument(List.of(
                new ImageNode("gone.png", "block", null),
                new ParagraphNode(List.of(new TextRun("see "), new ImageRun("small.png", "ok", null),
                        new ImageRun("gone-too.png", "inline", null)))));

        assertThat(unavailable(COMPOSER.render(document))).containsExactly(
                new UnavailableImage("gone.png", "block", OptionalInt.empty()),
                new UnavailableImage("gone-too.png", "inline", OptionalInt.empty()));
    }

    @Test
    void eachSourceIsResolvedOnceWhenTheDocumentIsRendered() {
        AtomicInteger calls = new AtomicInteger();
        byte[] small = ImageReadBack.bytes("small.png");
        ImageResolver counting = source -> {
            calls.incrementAndGet();
            return source.equals("small.png") ? Optional.of(small) : Optional.empty();
        };
        MarkdownComposer composer = MarkdownComposer.create(theme(counting));

        MarkdownComposer.Rendered rendered = composer.render(
                "![a](x.png) ![b](x.png) ![c](y.png)\n\n![shown](small.png)\n\nand ![inline](small.png)\n");

        assertThat(calls).hasValue(3);
        assertThat(unavailable(rendered)).hasSize(3);
        // The outputs draw the bytes checked at render time: no source is resolved again.
        byte[] pdf = rendered.toPdfBytes();
        rendered.toDocxBytes();
        assertThat(calls).hasValue(3);
        assertThat(ImageReadBack.pdfImages(pdf)).hasSize(2);
    }

    @Test
    void theBuiltInImageRendererResolvesThroughTheContextWhenTheInlineRendererHasNoResolver() {
        byte[] small = ImageReadBack.bytes("small.png");
        MarkdownTheme[] holder = new MarkdownTheme[1];
        // A context built by hand: its inline renderer has no resolver, its own resolver has the image.
        NodeRenderer<ImageNode> delegating = (node, host, ctx) -> new BuiltinRenderers.ImageRenderer().render(
                node, host, new RenderContext(holder[0], ctx.styles(), new InlineRenderer(), s -> Optional.of(small)));
        holder[0] = MarkdownTheme.builder(theme(new DefaultImageResolver(ImageReadBack.IMAGES)))
                .renderer(ImageNode.class, delegating).build();

        byte[] pdf = MarkdownComposer.create(holder[0]).render("![Small](small.png)\n").toPdfBytes();

        assertThat(ImageReadBack.pdfImages(pdf)).hasSize(1);
    }

    @Test
    void aCustomImageRendererStillGetsTheBytesOfEverySource() {
        byte[] svg = ImageReadBack.bytes("vector.svg");
        AtomicReference<byte[]> given = new AtomicReference<>();
        NodeRenderer<ImageNode> custom = (node, host, ctx) -> {
            given.set(ctx.images().resolve(node.source()).orElse(null));
            host.addParagraph(p -> p.text("drawn by the custom renderer"));
        };
        MarkdownTheme theme = MarkdownTheme.builder(theme(source -> Optional.of(svg)))
                .renderer(ImageNode.class, custom).build();

        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme).render("![Vector](vector.svg)\n");
        byte[] pdf = rendered.toPdfBytes();

        // The built-in renderers cannot draw SVG, so it is reported; a renderer of its own still
        // gets the bytes from ctx.images() and decides what to draw.
        assertThat(unavailable(rendered)).containsExactly(
                new UnavailableImage("vector.svg", "Vector", OptionalInt.of(1)));
        assertThat(given.get()).isEqualTo(svg);
        assertThat(ImageReadBack.pdfText(pdf)).contains("drawn by the custom renderer");
    }

    @Test
    void strictModeRefusesAnUnavailableImageBeforeAnythingIsWritten(@TempDir Path dir) throws IOException {
        String markdown = "<u>under</u>\n\n![Missing figure](missing.png)\n";
        Path source = dir.resolve("doc.md");
        Files.writeString(source, "# Only an image is wrong\n\n![Missing figure](missing.png)\n");
        Path pdf = dir.resolve("doc.pdf");
        Path docx = dir.resolve("doc.docx");

        assertThatThrownBy(() -> STRICT.render(markdown))
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> {
                    // the opening and closing tag, then the image
                    assertThat(e.diagnostics()).hasSize(3);
                    assertThat(e.diagnostics().subList(0, 2)).allMatch(UnsupportedContent.class::isInstance);
                    assertThat(e.diagnostics().get(2))
                            .isEqualTo(new UnavailableImage("missing.png", "Missing figure", OptionalInt.of(3)));
                    assertThat(e.getMessage()).contains("line 3: image not shown: missing.png (alt text kept)");
                });
        // The refusal comes from render itself, so no output method is ever reached; here the
        // missing image is the document's only problem.
        MarkdownComposer strictForFile = MarkdownComposer.builder().strictMode(true).build();
        assertThatThrownBy(() -> strictForFile.renderFile(source))
                .isInstanceOfSatisfying(MarkdownDiagnosticsException.class, e -> assertThat(e.diagnostics())
                        .containsExactly(new UnavailableImage("missing.png", "Missing figure", OptionalInt.of(3))));
        assertThatThrownBy(() -> strictForFile.renderFile(source).writePdf(pdf))
                .isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> strictForFile.renderFile(source).writeDocx(docx))
                .isInstanceOf(MarkdownDiagnosticsException.class);
        assertThatThrownBy(() -> strictForFile.renderFile(source).toImages(36))
                .isInstanceOf(MarkdownDiagnosticsException.class);
        assertThat(pdf).doesNotExist();
        assertThat(docx).doesNotExist();
    }

    @Test
    void theSandboxStillRefusesPathsOutsideItsFolder(@TempDir Path base, @TempDir Path outside) throws IOException {
        Files.write(base.resolve("inside.png"), ImageReadBack.bytes("small.png"));
        Files.write(outside.resolve("secret.png"), ImageReadBack.bytes("small.png"));
        DefaultImageResolver sandbox = DefaultImageResolver.sandboxed(base);
        String traversal = "../" + outside.getFileName() + "/secret.png";
        String absolute = outside.resolve("secret.png").toAbsolutePath().toString().replace('\\', '/');

        assertThat(sandbox.resolve("inside.png")).isPresent();
        assertThat(sandbox.resolve(traversal)).isEmpty();
        assertThat(sandbox.resolve(absolute)).isEmpty();
        assertThat(new DefaultImageResolver(base).resolve(traversal)).as("not sandboxed").isPresent();

        MarkdownComposer.Rendered rendered = MarkdownComposer.create(theme(sandbox)).render(
                "![Inside](inside.png)\n\n![Up](" + traversal + ")\n\n![Absolute](<" + absolute + ">)\n");

        assertThat(unavailable(rendered)).extracting(UnavailableImage::source).containsExactly(traversal, absolute);
        byte[] pdf = rendered.toPdfBytes();
        assertThat(ImageReadBack.pdfImages(pdf)).hasSize(1);
        assertThat(ImageReadBack.pdfText(pdf)).contains("[Up]", "[Absolute]");
    }
}
