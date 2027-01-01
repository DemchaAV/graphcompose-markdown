package io.github.demchaav.markdown.composer;

import com.demcha.compose.GraphCompose;
import com.demcha.compose.document.api.Beta;
import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.exceptions.DocumentRenderingException;
import com.demcha.compose.document.exceptions.MissingBackendException;
import com.demcha.compose.document.layout.LayoutGraph;
import com.demcha.compose.document.output.DocumentHeaderFooter;
import com.demcha.compose.document.output.DocumentHeaderFooterZone;
import com.demcha.compose.document.output.DocumentPageNumbering;
import com.demcha.compose.document.output.DocumentViewerPreferences;
import com.demcha.compose.document.style.DocumentColor;
import com.demcha.compose.document.style.DocumentTextStyle;
import com.demcha.compose.font.DefaultFonts;
import com.demcha.compose.font.FontFamilyDefinition;
import com.demcha.compose.font.FontName;
import io.github.demchaav.markdown.diagnostics.ClippedContent;
import io.github.demchaav.markdown.diagnostics.DocxLayoutSkipped;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.diagnostics.RemovedCharacter;
import io.github.demchaav.markdown.diagnostics.UnavailableImage;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.extension.CustomBlockParser;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.extension.EmojiResolver;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.AlertNode;
import io.github.demchaav.markdown.model.CustomBlockNode;
import io.github.demchaav.markdown.model.FootnoteDefinitionNode;
import io.github.demchaav.markdown.model.FootnotesNode;
import io.github.demchaav.markdown.model.HeadingNode;
import io.github.demchaav.markdown.model.ImageNode;
import io.github.demchaav.markdown.model.ListItemNode;
import io.github.demchaav.markdown.model.ListNode;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.model.ParagraphNode;
import io.github.demchaav.markdown.model.QuoteNode;
import io.github.demchaav.markdown.model.TableCellNode;
import io.github.demchaav.markdown.model.TableNode;
import io.github.demchaav.markdown.model.inline.EmojiRun;
import io.github.demchaav.markdown.model.inline.EmphasisRun;
import io.github.demchaav.markdown.model.inline.ImageRun;
import io.github.demchaav.markdown.model.inline.InlineNode;
import io.github.demchaav.markdown.model.inline.LinkRun;
import io.github.demchaav.markdown.model.inline.StrikethroughRun;
import io.github.demchaav.markdown.model.inline.StrongRun;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.render.InlineRenderer;
import io.github.demchaav.markdown.render.RenderContext;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;
import io.github.demchaav.markdown.theme.tokens.PageTokens;

import com.vladsch.flexmark.ast.Image;
import com.vladsch.flexmark.ast.ImageRef;
import com.vladsch.flexmark.ast.LinkRef;
import com.vladsch.flexmark.ast.Reference;
import com.vladsch.flexmark.ext.emoji.Emoji;
import com.vladsch.flexmark.ext.footnotes.FootnoteBlock;
import com.vladsch.flexmark.util.ast.Node;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * The library's entry point: parse Markdown, apply a {@link MarkdownTheme}, and
 * render a GraphCompose document.
 *
 * <pre>{@code
 * MarkdownComposer composer = MarkdownComposer.builder()
 *         .theme(DefaultMarkdownTheme.light())
 *         .build();
 * composer.render("# Hello\n\nWorld").writePdf(Path.of("out.pdf"));
 * }</pre>
 *
 * <p>A composer is immutable and thread-safe; the parser and mapper it holds are
 * reusable across calls.</p>
 */
public final class MarkdownComposer {

    private final FlexmarkMarkdownParser parser;
    private final FlexmarkAstMapper mapper;
    private final CustomBlockParser customBlockParser;
    private final boolean customBlocksEnabled;
    private final boolean strict;
    private final boolean openOutline;
    private final MarkdownTheme theme;

    private MarkdownComposer(Builder builder) {
        this.parser = new FlexmarkMarkdownParser(builder.smartPunctuation);
        this.mapper = new FlexmarkAstMapper();
        this.customBlockParser = new CustomBlockParser(parser, mapper);
        this.customBlocksEnabled = builder.customBlocks;
        this.strict = builder.strict;
        this.openOutline = builder.openOutline;
        this.theme = builder.theme;
    }

    /**
     * Builds a {@link Rendered} after finding the content the document shows as source and the
     * images it cannot show. Strict mode refuses both, listing every place; the default mode
     * shows the source text or the alt text and reports them through {@link Rendered#diagnostics()}.
     *
     * @param source the Flexmark trees the document was mapped from, or {@code null} for a model
     *               built by hand
     */
    private Rendered toRendered(MarkdownDocument document, SourceTrees source, MarkdownTheme renderTheme) {
        List<UnsupportedContent> unsupported = UnsupportedScanner.scan(document, source, mapper);
        ImageCheck images = ImageCheck.of(document, source, mapper, renderTheme.imageResolver(),
                renderTheme.emojiResolver());
        if (strict && !(unsupported.isEmpty() && images.unavailable().isEmpty())) {
            List<MarkdownDiagnostic> refused = new ArrayList<>(unsupported);
            refused.addAll(images.unavailable());
            throw new MarkdownDiagnosticsException(refused);
        }
        return new Rendered(document, renderTheme, openOutline, strict, unsupported, images,
                ClippedRows.Tables.later(document, source, mapper));
    }

    /**
     * How the DOCX export names a layout failure: its message, or its class name when the message
     * is blank.
     */
    static String reasonOf(RuntimeException failure) {
        String message = failure.getMessage();
        return message == null || message.isBlank() ? failure.getClass().getName() : message;
    }

    /** Parses and renders Markdown source, honouring the {@code customBlocks} setting. */
    private Rendered renderSource(String markdown, MarkdownTheme renderTheme) {
        String text = markdown == null ? "" : markdown;
        if (customBlocksEnabled) {
            // The ::: pre-pass maps the body in segments, and each segment's tree gives the lines
            // of its places. The pre-pass numbers footnotes on a parse of the whole text; the
            // notes shown are the segments' definitions, the whole text's only for a numbered
            // label no segment defines. SourceTrees makes its own parse of the whole text,
            // normalised as the pre-pass does, only when asked and when the text holds "[^".
            // A non-blank text with no custom block is one segment,
            // the pre-pass's own parse of the whole text from line 1, which SourceTrees takes as
            // that tree too; with custom blocks the pre-pass keeps its whole-text tree to itself.
            List<com.vladsch.flexmark.util.ast.Document> segments = new ArrayList<>();
            Map<com.vladsch.flexmark.util.ast.Document, Integer> firstLines = new IdentityHashMap<>();
            MarkdownDocument document = customBlockParser.parse(text, (tree, firstLine) -> {
                segments.add(tree);
                firstLines.put(tree, firstLine);
            });
            String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
            return toRendered(document, SourceTrees.of(segments, firstLines, normalized, parser::parse),
                    renderTheme);
        }
        com.vladsch.flexmark.util.ast.Document source = parser.parse(text);
        return toRendered(mapper.map(source), SourceTrees.of(source), renderTheme);
    }

    /**
     * Starts a composer builder (defaults to {@link DefaultMarkdownTheme#light()}).
     *
     * @return a new builder
     */
    public static Builder builder() {
        return new Builder();
    }

    /**
     * Creates a composer for a theme.
     *
     * @param theme the theme to render with; must not be {@code null}
     * @return a new composer
     * @throws NullPointerException if {@code theme} is {@code null}
     */
    public static MarkdownComposer create(MarkdownTheme theme) {
        return builder().theme(theme).build();
    }

    /** @return the theme this composer renders with */
    public MarkdownTheme theme() {
        return theme;
    }

    /**
     * Parses Markdown into a renderable document.
     *
     * <p>Every image is resolved once here, through the theme's image resolver, to find the
     * images the outputs cannot show (see {@link UnavailableImage}); every picture but a JPEG is
     * decoded once, at a small size, to check it. Every {@code :shortcode:} emoji is resolved and
     * checked the same way, once per shortcode, through the theme's emoji resolver. An exception
     * either resolver throws is thrown from here. The outputs draw the bytes found here; the
     * {@code Rendered} keeps them.</p>
     *
     * @param markdown the Markdown source ({@code null} is treated as empty)
     * @return a {@link Rendered} ready to write to PDF, DOCX (beta), or page images
     * @throws MarkdownDiagnosticsException in {@linkplain Builder#strictMode(boolean) strict mode},
     *                                      if the document holds content the library shows as
     *                                      its source, an image it cannot show or a footnote
     *                                      definition not used (nothing cites it, or its label
     *                                      is defined earlier); it lists every such place
     */
    public Rendered render(String markdown) {
        return renderSource(markdown, theme);
    }

    /**
     * Reads a Markdown <em>file</em> (UTF-8) and renders it, resolving relative image paths in the
     * document against the file's own directory — so a {@code ![](diagram.png)} sitting next to the
     * {@code .md} just works without wiring an {@code ImageResolver} by hand.
     *
     * <pre>{@code
     * MarkdownComposer.create(theme).renderFile(Path.of("doc.md")).writePdf(Path.of("doc.pdf"));
     * }</pre>
     *
     * <p>The file's directory is used as the image base for this render only; the composer and its
     * theme are unchanged. Every other theme setting (emoji resolver, renderers, tokens, fonts) is
     * kept as-is. To supply a custom {@code ImageResolver} instead of the file's directory, use
     * {@link #renderFile(Path, ImageResolver)}.</p>
     *
     * @param file the Markdown file to read and render; must not be {@code null}
     * @return a {@link Rendered} ready to write to PDF, DOCX (beta), or page images
     * @throws IOException                  if the file cannot be read
     * @throws NullPointerException         if {@code file} is {@code null}
     * @throws MarkdownDiagnosticsException in strict mode, as {@link #render(String)}
     */
    public Rendered renderFile(Path file) throws IOException {
        Objects.requireNonNull(file, "file");
        Path dir = file.toAbsolutePath().getParent();
        ImageResolver resolver = dir == null ? theme.imageResolver() : new DefaultImageResolver(dir);
        return renderFile(file, resolver);
    }

    /**
     * Reads a Markdown file (UTF-8) and renders it, resolving relative images through the given
     * {@code imageResolver} — the explicit form of {@link #renderFile(Path)} for callers who want
     * a custom resolver (classpath, CDN, …) instead of the file's own directory.
     *
     * <p>The resolver applies to this render only; the composer and its theme are unchanged. Every
     * other theme setting (emoji resolver, renderers, tokens, fonts) is kept as-is.</p>
     *
     * @param file          the Markdown file to read and render; must not be {@code null}
     * @param imageResolver the resolver for relative image sources; must not be {@code null}
     * @return a {@link Rendered} ready to write to PDF, DOCX (beta), or page images
     * @throws IOException                  if the file cannot be read
     * @throws NullPointerException         if {@code file} or {@code imageResolver} is {@code null}
     * @throws MarkdownDiagnosticsException in strict mode, as {@link #render(String)}
     */
    public Rendered renderFile(Path file, ImageResolver imageResolver) throws IOException {
        Objects.requireNonNull(file, "file");
        Objects.requireNonNull(imageResolver, "imageResolver");
        String markdown = Files.readString(file, StandardCharsets.UTF_8);
        MarkdownTheme themeForFile = MarkdownTheme.builder(theme).imageResolver(imageResolver).build();
        return renderSource(markdown, themeForFile);
    }

    /**
     * Renders an already-parsed Flexmark document — for callers who already hold a
     * {@code com.vladsch.flexmark.util.ast.Document} (e.g. parsed with their own Flexmark
     * parser and extensions) and want a rendered document without a string round-trip.
     *
     * <p>The tree is mapped and rendered as-is. {@code :::} custom blocks are a text-level
     * pre-pass, so they are <em>not</em> extracted here — use {@link #render(String)} if you
     * rely on them. Front matter is what the tree's parser made of it: a text that starts with
     * a {@code ---} line that is not front matter is read as Markdown by
     * {@link io.github.demchaav.markdown.parser.FlexmarkMarkdownParser}, while a parser of the
     * caller's own with Flexmark's front-matter extension may hide it.</p>
     *
     * @param flexmarkDocument the Flexmark AST root
     * @return a {@link Rendered} ready to write to PDF, DOCX (beta), or page images
     * @throws MarkdownDiagnosticsException in strict mode, as {@link #render(String)}; the
     *                                      lines are those of the tree's own source
     */
    public Rendered render(com.vladsch.flexmark.util.ast.Document flexmarkDocument) {
        Objects.requireNonNull(flexmarkDocument, "flexmarkDocument");
        return toRendered(mapper.map(flexmarkDocument), SourceTrees.of(flexmarkDocument), theme);
    }

    /**
     * Renders a pre-built semantic document — the stable hand-off point if you construct or
     * transform the {@link MarkdownDocument} model yourself.
     *
     * <p>A model has no source: the content it shows as source is reported without line
     * numbers, and formulas are recognised in its text as it stands.</p>
     *
     * @param document the semantic document
     * @return a {@link Rendered} ready to write to PDF, DOCX (beta), or page images
     * @throws MarkdownDiagnosticsException in strict mode, as {@link #render(String)}
     */
    public Rendered render(MarkdownDocument document) {
        return toRendered(Objects.requireNonNull(document, "document"), null, theme);
    }

    /** Builder for {@link MarkdownComposer}. */
    public static final class Builder {

        private MarkdownTheme theme = DefaultMarkdownTheme.light();
        private boolean customBlocks = true;
        private boolean strict = false;
        private boolean openOutline = true;
        private boolean smartPunctuation = false;

        private Builder() {
        }

        /**
         * Sets the theme.
         *
         * @param newTheme the theme
         * @return this builder
         */
        public Builder theme(MarkdownTheme newTheme) {
            this.theme = Objects.requireNonNull(newTheme, "theme");
            return this;
        }

        /**
         * Enables or disables {@code :::} custom-block parsing (default enabled).
         *
         * @param enabled whether to extract {@code :::} fenced blocks
         * @return this builder
         */
        public Builder customBlocks(boolean enabled) {
            this.customBlocks = enabled;
            return this;
        }

        /**
         * Enables strict mode (default off). In strict mode {@link #render} throws a
         * {@link MarkdownDiagnosticsException} (an {@link UnsupportedMarkdownException}) if the
         * document contains content the library shows as its source instead of rendering it: a
         * raw HTML block, inline HTML, a formula or a Mermaid diagram, or an image the outputs
         * cannot show ({@link UnavailableImage}), or a footnote definition not used (nothing
         * cites it, or its label is defined earlier), which the outputs leave out. The exception
         * lists every such place, with its source line where it is known. In the default
         * lenient mode that content is kept as text, an image as its alt text, an unused
         * footnote definition left out as GitHub leaves it out, and
         * {@link Rendered#diagnostics()} reports it.
         *
         * <p>Strict mode also refuses output that would lose content: PDF and page-image
         * output throw a {@link MarkdownDiagnosticsException} when the font has no glyph for a
         * character, a character would be removed, or a page would cut content off at its bottom
         * edge ({@link ClippedContent}, a table row taller than a page), and DOCX output throws
         * it when a character would be removed (DOCX keeps characters the PDF font lacks, and the
         * whole of a tall row) or when the DOCX would be written without page layout
         * ({@link DocxLayoutSkipped}).
         * The exception is thrown before anything is written, so an existing output file is left
         * as it was. See {@link Rendered#diagnostics()}.</p>
         *
         * @param enabled whether to reject unsupported content
         * @return this builder
         */
        public Builder strictMode(boolean enabled) {
            this.strict = enabled;
            return this;
        }

        /**
         * Enables typographic smart punctuation (default off, matching GitHub's rendering):
         * straight quotes become curly quotes, apostrophes curl ({@code don't} → {@code don’t}),
         * {@code --} becomes an en-dash, {@code ---} an em-dash, {@code ...} (and spaced
         * {@code . . .}) an ellipsis, and {@code <<text>>} becomes {@code «text»} guillemets.
         * Code spans and code blocks always stay verbatim.
         *
         * @param enabled whether to apply typographic replacements
         * @return this builder
         */
        public Builder smartPunctuation(boolean enabled) {
            this.smartPunctuation = enabled;
            return this;
        }

        /**
         * Controls whether a rendered PDF asks the viewer to open its bookmark/outline panel
         * (default on). The preference is only written when the document actually has at least
         * one bookmarkable heading, so heading-less documents are unaffected either way.
         *
         * @param enabled whether to open the outline panel in the PDF viewer
         * @return this builder
         */
        public Builder openOutline(boolean enabled) {
            this.openOutline = enabled;
            return this;
        }

        /**
         * Builds the composer.
         *
         * @return a new {@link MarkdownComposer}
         */
        public MarkdownComposer build() {
            return new MarkdownComposer(this);
        }
    }

    /**
     * A parsed, themed document ready to be written to PDF, DOCX (beta), or page images.
     * May be rendered to more than one sink; each call builds a fresh session.
     *
     * <p>A {@code Rendered} may be used from several threads at once, as long as the theme's
     * resolvers and custom renderers allow it.</p>
     *
     * <p>It keeps a copy of the bytes of every image it shows, read once when it was rendered,
     * so each output draws the same pictures without resolving them again.</p>
     */
    public static final class Rendered {

        private final MarkdownDocument document;
        private final MarkdownTheme theme;
        /**
         * The theme the PDF, the page images and the checks are built from: {@link #theme} with
         * the built-in fonts' fallback chains added (see {@link PdfFallbacks}); the DOCX is built
         * from {@link #theme} itself.
         */
        private final MarkdownTheme pdfTheme;
        private final boolean openOutline;
        private final boolean strict;
        /** The content shown as source; found at render time, before anything is built. */
        private final List<UnsupportedContent> unsupported;
        /** The images the outputs cannot show; found at render time, before anything is built. */
        private final ImageCheck images;
        /**
         * Gives the document's tables and their source lines, which name the line of a cut row;
         * asked for only when a page cuts something.
         */
        private final Supplier<ClippedRows.Tables> tables;

        /**
         * The characters the PDF loses, then the content its pages cut; computed once, at the
         * first {@link #diagnostics()} call or PDF/image/strict output.
         */
        private volatile List<MarkdownDiagnostic> diagnostics;

        /** Guards the one computation of {@link #diagnostics}. */
        private final Object diagnosticsLock = new Object();

        /**
         * Set when a DOCX output was written without page layout; {@code null} until then. Every
         * DOCX output builds the same document, so each finds the same failure.
         */
        private volatile DocxLayoutSkipped layoutSkipped;

        private Rendered(MarkdownDocument document, MarkdownTheme theme, boolean openOutline, boolean strict,
                         List<UnsupportedContent> unsupported, ImageCheck images, Supplier<ClippedRows.Tables> tables) {
            this.document = document;
            this.theme = theme;
            this.pdfTheme = PdfFallbacks.addTo(theme);
            this.openOutline = openOutline;
            this.strict = strict;
            this.unsupported = unsupported;
            this.images = images;
            this.tables = tables;
        }

        /** @return the underlying semantic document tree */
        public MarkdownDocument document() {
            return document;
        }

        /**
         * What this document cannot keep as written: first the content it shows as source and
         * the footnote definitions not used, then
         * the images it cannot show, each in document order, then the characters its output
         * loses, in the order they first appear, then the content its pages cut, in page order,
         * and last a DOCX written without page layout.
         *
         * <ul>
         *   <li>{@link UnsupportedContent}: a raw HTML block, inline HTML, a formula
         *       ({@code $...$}, {@code $$...$$}) or a Mermaid diagram, which every output shows
         *       as its source text; or a footnote definition not used (nothing cites it, or its
         *       label is defined earlier), which every output leaves out; with its source line
         *       where it is known. Found when the document is rendered; in strict mode
         *       {@code render} refuses it instead.</li>
         *   <li>{@link UnavailableImage}: an image the theme's resolver gives no bytes for, or
         *       whose bytes are not a picture the outputs can draw; every output shows its alt
         *       text instead. Also an emoji the theme's emoji resolver gives empty or undrawable
         *       bytes for, shown as an emoji the resolver lacks. Found when the document is
         *       rendered, by resolving each image and shortcode once; in strict mode
         *       {@code render} refuses it instead.</li>
         *   <li>{@link MissingGlyph}: the PDF font has no glyph for the character, and neither
         *       has any font it falls back to, so PDF and page-image output draw {@code '?'}. DOCX
         *       output keeps the character.</li>
         *   <li>{@link RemovedCharacter}: a private-use or unassigned code point, or a control
         *       character such as the bell, {@code U+0007}, which PDF and DOCX output both
         *       drop without a trace.</li>
         *   <li>{@link ClippedContent}: content that runs past the bottom edge of a page, which
         *       PDF and page-image output cut off: a table row taller than a page is laid out
         *       whole on a page of its own, and what does not fit is not drawn. One per cut row,
         *       with its page, its source line where it is known, and its first words. A DOCX
         *       keeps the whole row: listed whatever the output, it concerns only the PDF and
         *       page images, as a {@link MissingGlyph} does.</li>
         *   <li>{@link DocxLayoutSkipped}: a DOCX output was written without page layout, because
         *       the document cannot be laid out on pages (a table header row taller than a page,
         *       which would repeat on every page the table continues on, for instance), so Word
         *       breaks its pages without the layout's page-break hints, and
         *       the page background and what the layout measures are left out. Found by DOCX
         *       output alone, just before it writes; listed last, once a DOCX output has been
         *       written that way. PDF and page-image output never report it.</li>
         * </ul>
         *
         * <p>The character check reads the built document; the check for cut content reads its
         * page layout, the one a PDF output makes, so the first call lays the document out. A
         * document that cannot be laid out (a table header row taller than a page, for
         * instance) is not reported here for that: its PDF output fails, and the list holds what
         * it would hold without the layout. Neither check reads a log (the engine may log while it
         * lays the document out), so each finds the same problems on every call whatever the
         * logging set-up (a DOCX written without page layout is added to the list once it is
         * written). They run once, at the first call of this
         * method or the first PDF or page-image output (which draws the layout the check made),
         * and the result is kept; in strict mode a DOCX output written before then checks
         * its own document for removed characters and keeps nothing. In the default mode the
         * outputs are written as before; in {@linkplain Builder#strictMode(boolean) strict mode}
         * they throw a {@link MarkdownDiagnosticsException} instead.</p>
         *
         * <p>Every list is checked, a custom renderer's engine list nodes included: the items'
         * text, the blocks an item holds, its sub-items, and the markers drawn as text. Not
         * checked: text a custom renderer draws inside a chart or barcode node.</p>
         *
         * @return an immutable list, empty when nothing is lost
         * @throws DocumentRenderingException if the document cannot be built
         */
        public List<MarkdownDiagnostic> diagnostics() throws DocumentRenderingException {
            List<MarkdownDiagnostic> characters = diagnostics;
            if (characters == null) {
                try (DocumentSession session = newSession(Output.CHECK)) {
                    populate(session, Output.CHECK);
                    characters = diagnosticsOf(session);
                }
            }
            DocxLayoutSkipped skipped = layoutSkipped;
            if (unsupported.isEmpty() && images.unavailable().isEmpty() && skipped == null) {
                return characters;
            }
            List<MarkdownDiagnostic> all = new ArrayList<>(unsupported);
            all.addAll(images.unavailable());
            all.addAll(characters);
            if (skipped != null) {
                all.add(skipped);
            }
            return List.copyOf(all);
        }

        /**
         * Computes the diagnostics of the PDF from a populated session once, and keeps them: the
         * characters it loses, then the content its pages cut.
         */
        private List<MarkdownDiagnostic> diagnosticsOf(DocumentSession session) {
            List<MarkdownDiagnostic> known = diagnostics;
            if (known == null) {
                synchronized (diagnosticsLock) {
                    known = diagnostics;
                    if (known == null) {
                        List<MarkdownDiagnostic> characters = TextCoverage.check(session.roots(), pdfTheme);
                        List<ClippedContent> clipped = clippedIn(session);
                        if (clipped.isEmpty()) {
                            known = characters;
                        } else {
                            List<MarkdownDiagnostic> all = new ArrayList<>(characters);
                            all.addAll(clipped);
                            known = List.copyOf(all);
                        }
                        diagnostics = known;
                    }
                }
            }
            return known;
        }

        /**
         * The content the pages of the session's layout cut. The session keeps its layout, so an
         * output of the same session draws this layout without laying the document out again.
         * A document that cannot be laid out cuts nothing here: its PDF output meets the same
         * failure and throws it, and a session keeps no failed layout, so that output tries once
         * more.
         */
        private List<ClippedContent> clippedIn(DocumentSession session) {
            LayoutGraph layout;
            try {
                layout = session.layoutGraph();
            } catch (RuntimeException cannotBeLaidOut) {
                return List.of();
            }
            return ClippedRows.find(layout, tables);
        }

        /**
         * Before PDF or page-image output: computes the diagnostics and, in strict mode, refuses
         * a document that loses any character or whose pages cut content.
         */
        private void checkPdf(DocumentSession session) {
            List<MarkdownDiagnostic> found = diagnosticsOf(session);
            if (strict && !found.isEmpty()) {
                throw new MarkdownDiagnosticsException(found);
            }
        }

        /**
         * A session for PDF or page-image output: built, populated and checked. When the check
         * lays it out, the session keeps that layout and the output draws it, so the document is
         * laid out once. The caller closes it.
         */
        DocumentSession pdfSession() {
            DocumentSession session = newSession(Output.PDF);
            try {
                populate(session, Output.PDF);
                checkPdf(session);
                return session;
            } catch (RuntimeException | Error failure) {
                session.close();
                throw failure;
            }
        }

        /**
         * Before DOCX output: in strict mode, refuses a document whose characters would be
         * removed. DOCX keeps the characters the PDF font lacks, so missing glyphs do not count.
         *
         * <p>The DOCX session keeps typed emoji as text, where the PDF-shaped one draws them, so
         * its findings are not the document's diagnostics and are never kept: they are used when
         * none are known yet, for the removed characters alone, which both sessions share: a
         * drawn emoji is an assigned character, and one the running Java does not know stays
         * text in both.</p>
         *
         * <p>It also lays the DOCX session out, as the export is about to: the export asks the
         * session for the same layout, which the session keeps, so a document that lays out is
         * laid out once. A document that cannot be laid out is exported without layout; strict
         * mode refuses it here, with the removed characters. A failed layout is not kept, so in
         * the default mode the export tries it a second time (and the session logs its layout
         * failure twice); the session gives no way to learn of the failure before the export
         * writes.</p>
         *
         * @return the layout failure the export will meet, or {@code null} when there is none
         */
        private DocxLayoutSkipped checkDocx(DocumentSession docxSession) {
            DocxLayoutSkipped skipped = layoutFailure(docxSession);
            if (!strict) {
                return skipped;
            }
            List<MarkdownDiagnostic> known = diagnostics;
            List<MarkdownDiagnostic> found = known != null ? known : TextCoverage.check(docxSession.roots(), theme);
            List<MarkdownDiagnostic> refused = new ArrayList<>();
            found.stream().filter(d -> d instanceof RemovedCharacter).forEach(refused::add);
            if (skipped != null) {
                refused.add(skipped);
            }
            if (!refused.isEmpty()) {
                throw new MarkdownDiagnosticsException(refused);
            }
            return null;
        }

        /**
         * Lays the session out and reports a failure the way the DOCX export meets it: the export
         * catches any {@link RuntimeException} from the layout and writes the DOCX without one,
         * naming the failure by its message, or by its class name when the message is blank.
         */
        private static DocxLayoutSkipped layoutFailure(DocumentSession docxSession) {
            try {
                docxSession.layoutGraph();
                return null;
            } catch (RuntimeException failure) {
                return new DocxLayoutSkipped(reasonOf(failure));
            }
        }

        /** After a DOCX output is written: keeps the layout failure it was written with, if any. */
        private void wroteDocx(DocxLayoutSkipped skipped) {
            if (skipped != null) {
                layoutSkipped = skipped;
            }
        }

        /**
         * Renders to a PDF byte array.
         *
         * @return the PDF bytes
         * @throws MarkdownDiagnosticsException in strict mode, if the PDF would lose characters
         *                                      or cut content (see {@link #diagnostics()})
         * @throws DocumentRenderingException   if rendering fails
         */
        public byte[] toPdfBytes() throws DocumentRenderingException {
            try (DocumentSession session = pdfSession()) {
                return session.toPdfBytes();
            }
        }

        /**
         * Renders to a PDF file.
         *
         * @param path the output file
         * @throws MarkdownDiagnosticsException in strict mode, if the PDF would lose characters
         *                                      or cut content (see {@link #diagnostics()}); no file is written
         * @throws DocumentRenderingException   if rendering fails
         */
        public void writePdf(Path path) throws DocumentRenderingException {
            try (DocumentSession session = pdfSession()) {
                session.buildPdf(path);
            }
        }

        /**
         * Renders to a PDF output stream.
         *
         * @param output the output stream
         * @throws MarkdownDiagnosticsException in strict mode, if the PDF would lose characters
         *                                      or cut content (see {@link #diagnostics()}); nothing is written
         * @throws DocumentRenderingException   if rendering fails
         */
        public void writePdf(OutputStream output) throws DocumentRenderingException {
            try (DocumentSession session = pdfSession()) {
                session.writePdf(output);
            }
        }

        /**
         * <strong>Beta:</strong> exports the rendered document to a Word (DOCX) byte array.
         *
         * <p>Requires the optional {@code io.github.demchaav:graph-compose-render-docx}
         * artifact on the runtime classpath; if absent, throws {@link DocumentRenderingException}
         * wrapping {@link MissingBackendException}.
         * DOCX output is in beta — layout fidelity and API details may evolve.</p>
         *
         * @return the DOCX bytes
         * @throws MarkdownDiagnosticsException in strict mode, if the DOCX would remove characters
         *                                      or be written without page layout (see
         *                                      {@link #diagnostics()}); nothing is written
         * @throws DocumentRenderingException if exporting fails or the DOCX backend is absent
         */
        @Beta
        public byte[] toDocxBytes() throws DocumentRenderingException {
            try (DocumentSession session = newSession(Output.DOCX)) {
                populate(session, Output.DOCX);
                DocxLayoutSkipped skipped = checkDocx(session);
                byte[] docx = session.toDocxBytes();
                wroteDocx(skipped);
                return docx;
            } catch (MissingBackendException e) {
                throw new DocumentRenderingException(e.getMessage(), e);
            }
        }

        /**
         * <strong>Beta:</strong> exports the rendered document to a Word (DOCX) file.
         *
         * <p>Requires the optional {@code io.github.demchaav:graph-compose-render-docx}
         * artifact on the runtime classpath; if absent, throws {@link DocumentRenderingException}
         * wrapping {@link MissingBackendException}.
         * DOCX output is in beta — layout fidelity and API details may evolve.</p>
         *
         * @param path the output file; must not be {@code null}
         * @throws NullPointerException       if {@code path} is {@code null}
         * @throws MarkdownDiagnosticsException in strict mode, if the DOCX would remove characters
         *                                      or be written without page layout (see
         *                                      {@link #diagnostics()}); nothing is written
         * @throws DocumentRenderingException if exporting fails or the DOCX backend is absent
         */
        @Beta
        public void writeDocx(Path path) throws DocumentRenderingException {
            Objects.requireNonNull(path, "path");
            try (DocumentSession session = newSession(Output.DOCX)) {
                populate(session, Output.DOCX);
                DocxLayoutSkipped skipped = checkDocx(session);
                session.buildDocx(path);
                wroteDocx(skipped);
            } catch (MissingBackendException e) {
                throw new DocumentRenderingException(e.getMessage(), e);
            }
        }

        /**
         * <strong>Beta:</strong> exports the rendered document to a Word (DOCX) output stream.
         *
         * <p>Requires the optional {@code io.github.demchaav:graph-compose-render-docx}
         * artifact on the runtime classpath; if absent, throws {@link DocumentRenderingException}
         * wrapping {@link MissingBackendException}.
         * DOCX output is in beta — layout fidelity and API details may evolve.</p>
         *
         * @param output the output stream; must not be {@code null}
         * @throws NullPointerException       if {@code output} is {@code null}
         * @throws MarkdownDiagnosticsException in strict mode, if the DOCX would remove characters
         *                                      or be written without page layout (see
         *                                      {@link #diagnostics()}); nothing is written
         * @throws DocumentRenderingException if exporting fails or the DOCX backend is absent
         */
        @Beta
        public void writeDocx(OutputStream output) throws DocumentRenderingException {
            Objects.requireNonNull(output, "output");
            try (DocumentSession session = newSession(Output.DOCX)) {
                populate(session, Output.DOCX);
                DocxLayoutSkipped skipped = checkDocx(session);
                session.writeDocx(output);
                wroteDocx(skipped);
            } catch (MissingBackendException e) {
                throw new DocumentRenderingException(e.getMessage(), e);
            }
        }

        /**
         * Rasterizes the document straight to one image per page — no PDF write / re-parse
         * round-trip — for thumbnails, web previews, or visual snapshots.
         *
         * @param dpi the render resolution in dots per inch (e.g. 96 for screen, 150+ for print)
         * @return one {@link BufferedImage} per page, in page order
         * @throws IllegalArgumentException   if {@code dpi <= 0}
         * @throws MarkdownDiagnosticsException in strict mode, if the page images would lose
         *                                      characters or cut content (see
         *                                      {@link #diagnostics()})
         * @throws DocumentRenderingException if rendering fails
         */
        public List<BufferedImage> toImages(int dpi) throws DocumentRenderingException {
            try (DocumentSession session = pdfSession()) {
                return session.toImages(dpi);
            }
        }

        /**
         * Rasterizes a single page to an image.
         *
         * @param pageIndex the 0-based page index
         * @param dpi       the render resolution in dots per inch
         * @return the page as a {@link BufferedImage}
         * @throws IllegalArgumentException   if {@code dpi <= 0}
         * @throws IndexOutOfBoundsException  if {@code pageIndex} is out of range
         * @throws MarkdownDiagnosticsException in strict mode, if the page images would lose
         *                                      characters or cut content (see
         *                                      {@link #diagnostics()})
         * @throws DocumentRenderingException if rendering fails
         */
        public BufferedImage toImage(int pageIndex, int dpi) throws DocumentRenderingException {
            try (DocumentSession session = pdfSession()) {
                return session.toImage(pageIndex, dpi);
            }
        }

        /** The theme a session for {@code output} is built from: see {@link #pdfTheme}. */
        private MarkdownTheme themeFor(Output output) {
            return output == Output.DOCX ? theme : pdfTheme;
        }

        private DocumentSession newSession(Output output) {
            PageTokens page = theme.tokens().page();
            DocumentSession session = GraphCompose.document().pageSize(page.pageSize()).create();
            session.margin(page.margin());
            themeFor(output).fontFamilies().forEach(session::registerFontFamily);
            DocumentColor surface = theme.tokens().colors().surface();
            if (surface != null) {
                session.pageBackground(surface);
            }
            FooterTokens footer = theme.tokens().footer();
            if (footer.enabled()) {
                session.footer(DocumentHeaderFooter.builder()
                        .zone(DocumentHeaderFooterZone.FOOTER)
                        .leftText(footer.leftText())
                        .centerText(footer.centerText())
                        .rightText(footer.rightText())
                        .fontSize((float) footer.fontSize())
                        .textColor(footer.color())
                        .numbering(DocumentPageNumbering.builder()
                                .showOnFirstPage(footer.showOnFirstPage())
                                .build())
                        .build());
            }
            return session;
        }

        /** What a session is built for; each output draws the document slightly differently. */
        private enum Output {
            /** PDF or page images: viewer preferences applied, typed emoji drawn. */
            PDF,
            /**
             * The character check and the cut check: drawn and laid out as for PDF, without
             * viewer preferences.
             */
            CHECK,
            /** DOCX: typed emoji kept as text, no viewer preferences. */
            DOCX
        }

        private void populate(DocumentSession session, Output output) {
            MarkdownStyles styles = new MarkdownStyles(theme.tokens());
            // The built-in renderers draw through the inline renderer's resolver: the bytes found
            // drawable at render time, nothing for an unavailable image, so they show its alt
            // text instead of handing the engine bytes it cannot draw. ctx.images() stays the
            // theme's own resolver, so a custom image renderer still gets every source's bytes.
            ImageResolver shown = images.shown(theme.imageResolver());
            // Likewise for :shortcode: emoji: an emoji whose bytes cannot be drawn gets nothing,
            // so it falls back as an emoji the resolver lacks does.
            EmojiResolver shownEmoji = images.shownEmoji(theme.emojiResolver());
            // DOCX keeps typed emoji as text, which Word draws itself; the emoji set's glyph
            // would become a picture there.
            InlineRenderer inline = new InlineRenderer(shownEmoji, shown)
                    .withTypedEmojiDrawn(output != Output.DOCX);
            // the context measures table columns in the same fonts as the session draws them
            RenderContext ctx = new RenderContext(themeFor(output), styles, inline, theme.imageResolver());
            boolean applyPdfViewerPreferences = output == Output.PDF;
            // Plan heading slugs (and the TOC entry list) up front so a [TOC] above its headings
            // links to the same anchors the headings declare.
            ctx.planHeadings(document);
            // Ask a PDF viewer to open its bookmark panel — only for PDF/fixed-layout outputs and
            // only when there is an outline to show (DOCX ignores viewer preferences and reports
            // them as DROPPED).
            if (applyPdfViewerPreferences && openOutline && ctx.hasBookmarkableHeading()) {
                session.viewerPreferences(DocumentViewerPreferences.openOutline());
            }
            session.pageFlow(flow -> flow.addSection("Body", body -> {
                if (document.blocks().isEmpty()) {
                    body.spacing(styles.blockSpacing());
                    // the engine's default style in the theme's body font, as every paragraph's own
                    // style (BuiltinRenderers.ownStyle, package-private there; keep the two in step):
                    // unstyled, the space would name Helvetica whatever fonts the theme uses
                    DocumentTextStyle own = DocumentTextStyle.builder()
                            .fontName(theme.tokens().typography().bodyFamily().resolve(false, false))
                            .build();
                    body.addParagraph(p -> p.text(" ").textStyle(own));
                    return;
                }
                // Sets the block spacing and renders each block; the tables and lists of the
                // document measure their text in one probe session, closed when this returns.
                ctx.renderBlocks(document.blocks(), body);
            }));
        }
    }

    /**
     * The bundled fonts a PDF draws a character in when the built-in font it is set in has no
     * glyph for it: Helvetica falls back to Fira Sans, Times to Tinos, Courier to Cousine, and
     * each of them then to Amiri, for Arabic. The chains are GraphCompose's font fallback (an
     * engine API marked {@code @Beta}) on the standard families, registered again in the sessions
     * of the PDF, the page images and the checks; the engine draws a character in a fallback
     * family only when the family's own face cannot, in the same bold or italic face, so text
     * the built-in fonts draw stays as it was and no bundled font is embedded for it. Tinos is a
     * serif like Times, and every Cousine glyph is 600 units wide, as every Courier glyph is, so
     * a code line that mixes both keeps its columns. The DOCX session gets no chain: Word keeps
     * choosing the font itself, and no bundled font is embedded.
     *
     * <p>The bundled fonts are the optional {@code graph-compose-fonts} artifact. A family of
     * a chain is kept only when its four faces open from the classpath, so an older or
     * partial artifact keeps the families it has whole (1.0.0 has no Amiri, and Arabic stays
     * {@code ?} and reported), and without the artifact nothing is registered. A theme that
     * registers a family of the same name itself keeps its own. Footer text is drawn without
     * the chain.</p>
     */
    static final class PdfFallbacks {

        /** Each standard family and the bundled families it falls back to, in order. */
        private static final Map<FontName, List<FontName>> CHAINS = chains();

        /** The chained standard families, found once: which bundled faces open does not change. */
        private static volatile List<FontFamilyDefinition> available;

        private PdfFallbacks() {
        }

        private static Map<FontName, List<FontName>> chains() {
            Map<FontName, List<FontName>> chains = new LinkedHashMap<>();
            chains.put(FontName.HELVETICA, List.of(FontName.FIRA_SANS, FontName.AMIRI));
            chains.put(FontName.TIMES_ROMAN, List.of(FontName.TINOS, FontName.AMIRI));
            chains.put(FontName.COURIER, List.of(FontName.COUSINE, FontName.AMIRI));
            return Collections.unmodifiableMap(chains);
        }

        /**
         * The theme to build a PDF from: {@code theme} with a chained standard family for each
         * built-in font it does not register itself, or {@code theme} when there is none.
         */
        static MarkdownTheme addTo(MarkdownTheme theme) {
            List<FontFamilyDefinition> chains = available;
            if (chains == null) {
                chains = families(PdfFallbacks::opens);
                available = chains;
            }
            return addTo(theme, chains);
        }

        /** {@code theme} with each of {@code chains} whose name it does not register itself. */
        static MarkdownTheme addTo(MarkdownTheme theme, List<FontFamilyDefinition> chains) {
            List<FontFamilyDefinition> added = new ArrayList<>(chains.size());
            for (FontFamilyDefinition chain : chains) {
                if (theme.fontFamilies().stream().noneMatch(own -> own.name().sameFamily(chain.name()))) {
                    added.add(chain);
                }
            }
            return added.isEmpty() ? theme : MarkdownTheme.builder(theme).fontFamilies(added).build();
        }

        /**
         * The standard families with the members of their chains that {@code opens} accepts; a
         * family none of whose fallbacks opens is left out.
         */
        static List<FontFamilyDefinition> families(Predicate<FontName> opens) {
            Map<FontName, Boolean> opened = new HashMap<>();
            List<FontFamilyDefinition> families = new ArrayList<>(CHAINS.size());
            for (Map.Entry<FontName, List<FontName>> chain : CHAINS.entrySet()) {
                List<FontName> kept = chain.getValue().stream()
                        .filter(font -> opened.computeIfAbsent(font, opens::test))
                        .toList();
                if (!kept.isEmpty()) {
                    families.add(standard(chain.getKey()).withFallbacks(kept));
                }
            }
            return List.copyOf(families);
        }

        private static FontFamilyDefinition standard(FontName font) {
            return DefaultFonts.standardFamilies().stream()
                    .filter(definition -> definition.name().sameFamily(font))
                    .findFirst()
                    .orElseThrow(() -> new IllegalStateException("no standard font family " + font.name()));
        }

        /**
         * Whether all four faces of the bundled family open from the classpath: the engine loads
         * the face the text's decoration asks for, and fails the render when its file is missing.
         * (BundledFontCheck and EmbeddedFontsTheme open a regular face the same way, for their
         * own checks.)
         */
        static boolean opens(FontName font) {
            for (FontFamilyDefinition definition : DefaultFonts.bundledFamilies()) {
                if (font.equals(definition.name()) && definition.fontSourceSet().isPresent()) {
                    FontFamilyDefinition.FontSourceSet faces = definition.fontSourceSet().get();
                    return opens(faces.regular()) && opens(faces.bold()) && opens(faces.italic())
                            && opens(faces.boldItalic());
                }
            }
            return false;
        }

        private static boolean opens(FontFamilyDefinition.FontBinarySource face) {
            try (InputStream in = face.openStream()) {
                return in != null && in.read() >= 0;
            } catch (IOException | RuntimeException missing) {
                return false;
            }
        }
    }

    /**
     * The images of one document that the outputs cannot show, found once when it is rendered.
     *
     * <p>An image is shown when the resolver gives bytes that the PDF and DOCX backends can
     * draw: a JPEG, PNG, GIF, BMP or TIFF picture (the formats the PDF backend accepts) whose
     * size an image reader reads and, for every format but JPEG, whose data it reads to the end.
     * The PDF backend copies JPEG data as it is but may decode the other formats, so a damaged
     * PNG would otherwise stop the output. Each distinct source is resolved once here, and the
     * bytes found drawable are kept for the outputs, so they draw exactly the bytes checked.</p>
     *
     * <p>A {@code :shortcode:} emoji is an image too when the theme's emoji resolver gives bytes
     * for it, and is checked the same way, once per shortcode. When the bytes cannot be drawn
     * (or are empty) the outputs get none, so the emoji falls back as one the resolver lacks does,
     * and it is reported, named by its shortcode with the {@code :shortcode:} text as its alt
     * text. An emoji the resolver gives nothing for is not reported: it is not an image.</p>
     *
     * <p>The model gives each image and the order it is rendered in, but no position. When the
     * Flexmark trees of the source are at hand, each model image is matched, in that order, to
     * the next image of the trees with the same address, which gives its line; each emoji
     * likewise to the next emoji of the trees with the same shortcode. With {@code :::} custom
     * blocks the trees are the segments the body was mapped from, so a reference resolves, and a
     * fence line is left out, as in the model, except the text after the type on an opening
     * line that the block shows as a Markdown paragraph: that text is a segment of its own,
     * searched on the opening line (text shown as plain text instead holds no image).</p>
     */
    private static final class ImageCheck {

        private static final ImageCheck NONE = new ImageCheck(List.of(), Map.of(), Map.of());

        /** The image reader format names the PDF backend draws. */
        private static final Set<String> DRAWN_FORMATS = Set.of("jpeg", "png", "gif", "bmp", "tif");

        private final List<UnavailableImage> unavailable;
        /** Each source of the document: its drawable bytes, or {@code null} when it is unavailable. */
        private final Map<String, byte[]> checked;
        /** Each shortcode of the document: its drawable bytes, or {@code null} when none are shown. */
        private final Map<String, byte[]> emoji;

        private ImageCheck(List<UnavailableImage> unavailable, Map<String, byte[]> checked,
                           Map<String, byte[]> emoji) {
            this.unavailable = unavailable;
            this.checked = checked;
            this.emoji = emoji;
        }

        /**
         * An image or emoji of the model, in render order: an image's source and alt text, or an
         * emoji's shortcode and {@code :shortcode:} text.
         */
        private record Place(String source, String alt, boolean emoji) {
        }

        /** An image (its address) or emoji (its shortcode) of the Flexmark tree, and its 1-based line. */
        private record SourceImage(String address, int line, boolean emoji) {
        }

        static ImageCheck of(MarkdownDocument document, SourceTrees source,
                             FlexmarkAstMapper mapper, ImageResolver resolver, EmojiResolver emojiResolver) {
            List<Place> places = new ArrayList<>();
            blocks(document.blocks(), places);
            if (places.isEmpty()) {
                return NONE;
            }
            Map<String, byte[]> checked = new HashMap<>();
            Map<String, byte[]> emoji = new HashMap<>();
            // A null in emoji is either a shortcode the resolver lacks (not reported) or one whose
            // bytes cannot be drawn (reported); only this set tells the two apart.
            Set<String> brokenEmoji = new HashSet<>();
            for (Place place : places) {
                if (place.emoji()) {
                    if (!emoji.containsKey(place.source())) {
                        byte[] bytes = emojiResolver.resolve(place.source()).orElse(null);
                        boolean shown = drawable(bytes);
                        emoji.put(place.source(), shown ? bytes.clone() : null);
                        if (bytes != null && !shown) {
                            brokenEmoji.add(place.source());
                        }
                    }
                } else if (!checked.containsKey(place.source())) {
                    byte[] bytes = resolver.resolve(place.source()).orElse(null);
                    // A copy, so a resolver that reuses its array cannot change what was checked.
                    checked.put(place.source(), drawable(bytes) ? bytes.clone() : null);
                }
            }
            if (!checked.containsValue(null) && brokenEmoji.isEmpty()) {
                return new ImageCheck(List.of(), checked, emoji);
            }
            List<SourceImage> sourceImages = source == null ? List.of() : sourceImages(source, mapper);
            List<UnavailableImage> found = new ArrayList<>();
            int imageCursor = 0;
            int emojiCursor = 0;
            for (Place place : places) {
                OptionalInt line = OptionalInt.empty();
                for (int i = place.emoji() ? emojiCursor : imageCursor; i < sourceImages.size(); i++) {
                    SourceImage candidate = sourceImages.get(i);
                    if (candidate.emoji() == place.emoji() && candidate.address().equals(place.source())) {
                        line = OptionalInt.of(candidate.line());
                        if (place.emoji()) {
                            emojiCursor = i + 1;
                        } else {
                            imageCursor = i + 1;
                        }
                        break;
                    }
                }
                boolean unshown = place.emoji()
                        ? brokenEmoji.contains(place.source())
                        : checked.get(place.source()) == null;
                if (unshown) {
                    found.add(new UnavailableImage(place.source(), place.alt(), line));
                }
            }
            return new ImageCheck(List.copyOf(found), checked, emoji);
        }

        /** @return the images and emoji images the outputs cannot show, in document order */
        List<UnavailableImage> unavailable() {
            return unavailable;
        }

        /**
         * The resolver the built-in renderers use: the checked bytes of a source of the document,
         * nothing for an unavailable one, and {@code resolver}'s bytes for any other source.
         */
        ImageResolver shown(ImageResolver resolver) {
            if (checked.isEmpty()) {
                return resolver;
            }
            return s -> checked.containsKey(s) ? Optional.ofNullable(checked.get(s)) : resolver.resolve(s);
        }

        /**
         * The emoji resolver the inline renderer uses: the checked bytes of a shortcode of the
         * document, nothing for one whose bytes cannot be drawn or that the resolver lacks, and
         * {@code resolver}'s bytes for any other shortcode.
         */
        EmojiResolver shownEmoji(EmojiResolver resolver) {
            if (emoji.isEmpty()) {
                return resolver;
            }
            return s -> emoji.containsKey(s) ? Optional.ofNullable(emoji.get(s)) : resolver.resolve(s);
        }

        /** Whether the backends can draw these bytes; see the class comment. */
        static boolean drawable(byte[] bytes) {
            if (bytes == null || bytes.length == 0) {
                return false;
            }
            try (ImageInputStream in = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
                Iterator<ImageReader> readers = in == null ? null : ImageIO.getImageReaders(in);
                if (readers == null || !readers.hasNext()) {
                    return false;
                }
                ImageReader reader = readers.next();
                try {
                    reader.setInput(in, true, true);
                    String format = reader.getFormatName().toLowerCase(Locale.ROOT);
                    int width = reader.getWidth(0);
                    int height = reader.getHeight(0);
                    if (!DRAWN_FORMATS.contains(format) || width < 1 || height < 1) {
                        return false;
                    }
                    if (!format.equals("jpeg")) {
                        // Every row is still read, so a picture cut short fails, but at most
                        // 64 x 64 pixels are kept in memory.
                        ImageReadParam sample = reader.getDefaultReadParam();
                        sample.setSourceSubsampling(
                                Math.max(1, (width + 63) / 64), Math.max(1, (height + 63) / 64), 0, 0);
                        reader.read(0, sample);
                    }
                    return true;
                } finally {
                    reader.dispose();
                }
            } catch (IOException | RuntimeException notAPicture) {
                return false;
            }
        }

        private static void blocks(List<MarkdownNode> blocks, List<Place> places) {
            for (MarkdownNode block : blocks) {
                if (block instanceof ImageNode image) {
                    places.add(new Place(image.source(), image.alt(), false));
                } else if (block instanceof HeadingNode heading) {
                    inlines(heading.content(), places);
                } else if (block instanceof ParagraphNode paragraph) {
                    inlines(paragraph.content(), places);
                } else if (block instanceof QuoteNode quote) {
                    blocks(quote.content(), places);
                } else if (block instanceof CustomBlockNode custom) {
                    blocks(custom.content(), places);
                } else if (block instanceof AlertNode alert) {
                    blocks(alert.content(), places);
                } else if (block instanceof ListNode list) {
                    for (ListItemNode item : list.items()) {
                        blocks(item.content(), places);
                    }
                } else if (block instanceof TableNode table) {
                    for (TableCellNode cell : table.header()) {
                        inlines(cell.content(), places);
                    }
                    for (List<TableCellNode> row : table.bodyRows()) {
                        for (TableCellNode cell : row) {
                            inlines(cell.content(), places);
                        }
                    }
                } else if (block instanceof FootnotesNode footnotes) {
                    for (FootnoteDefinitionNode definition : footnotes.definitions()) {
                        blocks(definition.content(), places);
                    }
                }
            }
        }

        private static void inlines(List<InlineNode> nodes, List<Place> places) {
            for (InlineNode node : nodes) {
                if (node instanceof ImageRun image) {
                    places.add(new Place(image.source(), image.alt(), false));
                } else if (node instanceof EmojiRun emoji) {
                    places.add(new Place(emoji.shortcode(), ":" + emoji.shortcode() + ":", true));
                } else if (node instanceof StrongRun strong) {
                    inlines(strong.children(), places);
                } else if (node instanceof EmphasisRun emphasis) {
                    inlines(emphasis.children(), places);
                } else if (node instanceof StrikethroughRun strike) {
                    inlines(strike.children(), places);
                } else if (node instanceof LinkRun link) {
                    inlines(link.children(), places);
                }
            }
        }

        /**
         * The images of the source trees, in the order the model renders them: the body's
         * segments (footnote definitions left out), then the notes {@code SourceTrees.footnotes}
         * gives, by number. A reference image ({@code ![alt][ref]}) counts when its reference
         * is defined anywhere in the document, inside or outside a {@code :::} block (the trees
         * share their definitions); an image's alt text is not searched.
         */
        private static List<SourceImage> sourceImages(SourceTrees source, FlexmarkAstMapper mapper) {
            List<SourceImage> found = new ArrayList<>();
            for (com.vladsch.flexmark.util.ast.Document segment : source.segments()) {
                collect(segment, source, found);
            }
            for (FootnoteBlock definition : source.footnotes(mapper)) {
                for (Node child = definition.getFirstChild(); child != null; child = child.getNext()) {
                    collect(child, source, found);
                }
            }
            return found;
        }

        private static void collect(Node node, SourceTrees source, List<SourceImage> found) {
            if (node instanceof Image image) {
                found.add(new SourceImage(image.getUrl().toString(), source.line(node), false));
                return;
            }
            if (node instanceof Emoji emoji) {
                found.add(new SourceImage(emoji.getText().toString(), source.line(node), true));
                return;
            }
            if (node instanceof ImageRef ref) {
                Reference definition = ref.getReferenceNode(ref.getDocument());
                if (definition != null) {
                    found.add(new SourceImage(definition.getUrl().toString(), source.line(node), false));
                }
                return;
            }
            if (node instanceof LinkRef ref && ref.getReferenceNode(ref.getDocument()) == null) {
                return; // a reference with no definition is shown as its source text, images and all
            }
            for (Node child = node.getFirstChild(); child != null; child = child.getNext()) {
                if (!(child instanceof FootnoteBlock)) {
                    collect(child, source, found);
                }
            }
        }
    }
}
