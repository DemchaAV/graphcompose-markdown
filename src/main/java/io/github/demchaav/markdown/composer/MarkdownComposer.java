package io.github.demchaav.markdown.composer;

import com.demcha.compose.GraphCompose;
import com.demcha.compose.document.api.Beta;
import com.demcha.compose.document.api.DocumentSession;
import com.demcha.compose.document.exceptions.DocumentRenderingException;
import com.demcha.compose.document.exceptions.MissingBackendException;
import com.demcha.compose.document.output.DocumentHeaderFooter;
import com.demcha.compose.document.output.DocumentHeaderFooterZone;
import com.demcha.compose.document.output.DocumentPageNumbering;
import com.demcha.compose.document.output.DocumentViewerPreferences;
import com.demcha.compose.document.style.DocumentColor;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnostic;
import io.github.demchaav.markdown.diagnostics.MarkdownDiagnosticsException;
import io.github.demchaav.markdown.diagnostics.MissingGlyph;
import io.github.demchaav.markdown.diagnostics.RemovedCharacter;
import io.github.demchaav.markdown.diagnostics.UnsupportedContent;
import io.github.demchaav.markdown.extension.CustomBlockParser;
import io.github.demchaav.markdown.extension.DefaultImageResolver;
import io.github.demchaav.markdown.extension.ImageResolver;
import io.github.demchaav.markdown.mapper.FlexmarkAstMapper;
import io.github.demchaav.markdown.model.MarkdownDocument;
import io.github.demchaav.markdown.model.MarkdownNode;
import io.github.demchaav.markdown.parser.FlexmarkMarkdownParser;
import io.github.demchaav.markdown.render.InlineRenderer;
import io.github.demchaav.markdown.render.RenderContext;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import io.github.demchaav.markdown.theme.MarkdownTheme;
import io.github.demchaav.markdown.theme.style.MarkdownStyles;
import io.github.demchaav.markdown.theme.tokens.FooterTokens;
import io.github.demchaav.markdown.theme.tokens.PageTokens;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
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
     * Builds a {@link Rendered} after finding the content the document shows as source. Strict
     * mode refuses such content, listing every place; the default mode keeps it as text and
     * reports it through {@link Rendered#diagnostics()}.
     *
     * @param source gives the Flexmark tree the document was mapped from, or {@code null} for a
     *               model built by hand
     */
    private Rendered toRendered(MarkdownDocument document, Supplier<com.vladsch.flexmark.util.ast.Document> source,
                                MarkdownTheme renderTheme) {
        List<UnsupportedContent> unsupported = UnsupportedScanner.scan(document, source, mapper);
        if (strict && !unsupported.isEmpty()) {
            throw new MarkdownDiagnosticsException(unsupported);
        }
        return new Rendered(document, renderTheme, openOutline, strict, unsupported);
    }

    /** Parses and renders Markdown source, honouring the {@code customBlocks} setting. */
    private Rendered renderSource(String markdown, MarkdownTheme renderTheme) {
        String text = markdown == null ? "" : markdown;
        if (customBlocksEnabled) {
            // The ::: pre-pass maps the document in segments; lines come from one parse of the
            // whole text, normalised as the pre-pass does, made only when a place may need it.
            String normalized = text.replace("\r\n", "\n").replace('\r', '\n');
            return toRendered(customBlockParser.parse(text), () -> parser.parse(normalized), renderTheme);
        }
        com.vladsch.flexmark.util.ast.Document source = parser.parse(text);
        return toRendered(mapper.map(source), () -> source, renderTheme);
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
     * @param markdown the Markdown source ({@code null} is treated as empty)
     * @return a {@link Rendered} ready to write to PDF, DOCX (beta), or page images
     * @throws MarkdownDiagnosticsException in {@linkplain Builder#strictMode(boolean) strict mode},
     *                                      if the document holds content the library shows as
     *                                      its source; it lists every such place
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
     * rely on them.</p>
     *
     * @param flexmarkDocument the Flexmark AST root
     * @return a {@link Rendered} ready to write to PDF, DOCX (beta), or page images
     * @throws MarkdownDiagnosticsException in strict mode, as {@link #render(String)}; the
     *                                      lines are those of the tree's own source
     */
    public Rendered render(com.vladsch.flexmark.util.ast.Document flexmarkDocument) {
        Objects.requireNonNull(flexmarkDocument, "flexmarkDocument");
        return toRendered(mapper.map(flexmarkDocument), () -> flexmarkDocument, theme);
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
         * raw HTML block, inline HTML, a formula or a Mermaid diagram. The exception lists every
         * such place, with its source line where it is known. In the default lenient mode that
         * content is kept as text, never dropped, and {@link Rendered#diagnostics()} reports it.
         *
         * <p>Strict mode also refuses output that would lose characters: PDF and page-image
         * output throw a {@link MarkdownDiagnosticsException} when the font has no glyph for a
         * character or a character would be removed, and DOCX output throws it when a character
         * would be removed (DOCX keeps characters the PDF font lacks). The exception is thrown
         * before anything is written. See {@link Rendered#diagnostics()}.</p>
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
     */
    public static final class Rendered {

        private final MarkdownDocument document;
        private final MarkdownTheme theme;
        private final boolean openOutline;
        private final boolean strict;
        /** The content shown as source; found at render time, before anything is built. */
        private final List<UnsupportedContent> unsupported;

        /**
         * The characters the output loses; computed once, at the first {@link #diagnostics()}
         * call or PDF/image/strict output.
         */
        private volatile List<MarkdownDiagnostic> diagnostics;

        /** Guards the one computation of {@link #diagnostics}. */
        private final Object diagnosticsLock = new Object();

        private Rendered(MarkdownDocument document, MarkdownTheme theme, boolean openOutline, boolean strict,
                         List<UnsupportedContent> unsupported) {
            this.document = document;
            this.theme = theme;
            this.openOutline = openOutline;
            this.strict = strict;
            this.unsupported = unsupported;
        }

        /** @return the underlying semantic document tree */
        public MarkdownDocument document() {
            return document;
        }

        /**
         * What this document cannot keep as written: first the content it shows as source, in
         * document order, then the characters its output loses, in the order they first appear.
         *
         * <ul>
         *   <li>{@link UnsupportedContent}: a raw HTML block, inline HTML, a formula
         *       ({@code $...$}, {@code $$...$$}) or a Mermaid diagram, which every output shows
         *       as its source text; with its source line where it is known. Found when the
         *       document is rendered; in strict mode {@code render} refuses it instead.</li>
         *   <li>{@link MissingGlyph}: the PDF font has no glyph for the character, so PDF and
         *       page-image output draw {@code '?'}. DOCX output keeps the character.</li>
         *   <li>{@link RemovedCharacter}: a private-use or unassigned code point, or a control
         *       character such as a tab outside a code block, which PDF and DOCX output both
         *       drop without a trace.</li>
         * </ul>
         *
         * <p>The character check reads the built document and needs no layout; it logs nothing,
         * so it reports the same problems on every call whatever the logging set-up. It runs once,
         * at the first call of this method, the first PDF or page-image output, or (in strict
         * mode) the first DOCX output, and the result is kept. In the default mode the outputs
         * are written as before; in {@linkplain Builder#strictMode(boolean) strict mode} they
         * throw a {@link MarkdownDiagnosticsException} instead.</p>
         *
         * <p>Not checked: text a custom renderer draws inside a chart or barcode node, and the
         * markers of an engine list node a custom renderer adds (the library's own lists are
         * checked, markers included).</p>
         *
         * @return an immutable list, empty when nothing is lost
         * @throws DocumentRenderingException if the document cannot be built
         */
        public List<MarkdownDiagnostic> diagnostics() throws DocumentRenderingException {
            List<MarkdownDiagnostic> characters = diagnostics;
            if (characters == null) {
                try (DocumentSession session = newSession()) {
                    populate(session, false);
                    characters = diagnosticsOf(session);
                }
            }
            if (unsupported.isEmpty()) {
                return characters;
            }
            List<MarkdownDiagnostic> all = new ArrayList<>(unsupported.size() + characters.size());
            all.addAll(unsupported);
            all.addAll(characters);
            return List.copyOf(all);
        }

        /** Computes the character diagnostics from a populated session once, and keeps them. */
        private List<MarkdownDiagnostic> diagnosticsOf(DocumentSession session) {
            List<MarkdownDiagnostic> known = diagnostics;
            if (known == null) {
                synchronized (diagnosticsLock) {
                    known = diagnostics;
                    if (known == null) {
                        known = TextCoverage.check(session.roots(), theme);
                        diagnostics = known;
                    }
                }
            }
            return known;
        }

        /**
         * Before PDF or page-image output: computes the diagnostics and, in strict mode, refuses
         * a document that loses any character.
         */
        private void checkPdf(DocumentSession session) {
            List<MarkdownDiagnostic> found = diagnosticsOf(session);
            if (strict && !found.isEmpty()) {
                throw new MarkdownDiagnosticsException(found);
            }
        }

        /**
         * Before DOCX output: in strict mode, refuses a document whose characters would be
         * removed. DOCX keeps the characters the PDF font lacks, so missing glyphs do not count.
         */
        private void checkDocx(DocumentSession session) {
            if (!strict) {
                return;
            }
            List<MarkdownDiagnostic> removed = diagnosticsOf(session).stream()
                    .filter(d -> d instanceof RemovedCharacter)
                    .toList();
            if (!removed.isEmpty()) {
                throw new MarkdownDiagnosticsException(removed);
            }
        }

        /**
         * Renders to a PDF byte array.
         *
         * @return the PDF bytes
         * @throws MarkdownDiagnosticsException in strict mode, if the PDF would lose characters
         *                                      (see {@link #diagnostics()})
         * @throws DocumentRenderingException   if rendering fails
         */
        public byte[] toPdfBytes() throws DocumentRenderingException {
            try (DocumentSession session = newSession()) {
                populate(session, true);
                checkPdf(session);
                return session.toPdfBytes();
            }
        }

        /**
         * Renders to a PDF file.
         *
         * @param path the output file
         * @throws MarkdownDiagnosticsException in strict mode, if the PDF would lose characters
         *                                      (see {@link #diagnostics()}); no file is written
         * @throws DocumentRenderingException   if rendering fails
         */
        public void writePdf(Path path) throws DocumentRenderingException {
            try (DocumentSession session = newSession()) {
                populate(session, true);
                checkPdf(session);
                session.buildPdf(path);
            }
        }

        /**
         * Renders to a PDF output stream.
         *
         * @param output the output stream
         * @throws MarkdownDiagnosticsException in strict mode, if the PDF would lose characters
         *                                      (see {@link #diagnostics()}); nothing is written
         * @throws DocumentRenderingException   if rendering fails
         */
        public void writePdf(OutputStream output) throws DocumentRenderingException {
            try (DocumentSession session = newSession()) {
                populate(session, true);
                checkPdf(session);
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
         *                                      (see {@link #diagnostics()}); nothing is written
         * @throws DocumentRenderingException if exporting fails or the DOCX backend is absent
         */
        @Beta
        public byte[] toDocxBytes() throws DocumentRenderingException {
            try (DocumentSession session = newSession()) {
                populate(session, false);
                checkDocx(session);
                return session.toDocxBytes();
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
         *                                      (see {@link #diagnostics()}); nothing is written
         * @throws DocumentRenderingException if exporting fails or the DOCX backend is absent
         */
        @Beta
        public void writeDocx(Path path) throws DocumentRenderingException {
            Objects.requireNonNull(path, "path");
            try (DocumentSession session = newSession()) {
                populate(session, false);
                checkDocx(session);
                session.buildDocx(path);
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
         *                                      (see {@link #diagnostics()}); nothing is written
         * @throws DocumentRenderingException if exporting fails or the DOCX backend is absent
         */
        @Beta
        public void writeDocx(OutputStream output) throws DocumentRenderingException {
            Objects.requireNonNull(output, "output");
            try (DocumentSession session = newSession()) {
                populate(session, false);
                checkDocx(session);
                session.writeDocx(output);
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
         *                                      characters (see {@link #diagnostics()})
         * @throws DocumentRenderingException if rendering fails
         */
        public List<BufferedImage> toImages(int dpi) throws DocumentRenderingException {
            try (DocumentSession session = newSession()) {
                populate(session, true);
                checkPdf(session);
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
         *                                      characters (see {@link #diagnostics()})
         * @throws DocumentRenderingException if rendering fails
         */
        public BufferedImage toImage(int pageIndex, int dpi) throws DocumentRenderingException {
            try (DocumentSession session = newSession()) {
                populate(session, true);
                checkPdf(session);
                return session.toImage(pageIndex, dpi);
            }
        }

        private DocumentSession newSession() {
            PageTokens page = theme.tokens().page();
            DocumentSession session = GraphCompose.document().pageSize(page.pageSize()).create();
            session.margin(page.margin());
            theme.fontFamilies().forEach(session::registerFontFamily);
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

        private void populate(DocumentSession session, boolean applyPdfViewerPreferences) {
            MarkdownStyles styles = new MarkdownStyles(theme.tokens());
            RenderContext ctx = new RenderContext(theme, styles,
                    new InlineRenderer(theme.emojiResolver(), theme.imageResolver()), theme.imageResolver());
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
                body.spacing(styles.blockSpacing());
                if (document.blocks().isEmpty()) {
                    body.addParagraph(p -> p.text(" "));
                    return;
                }
                for (MarkdownNode block : document.blocks()) {
                    ctx.renderBlock(block, body);
                }
            }));
        }
    }
}
