# Architecture

> New here? The [user manual](../assets/readme/manual.md) walks the whole feature set in
> one self-rendered document ([PDF](../assets/readme/manual.pdf)).

graphcompose-markdown is a pipeline of small, decoupled stages. Each stage hands the
next a stable data structure, so any stage can be swapped or driven directly.

```text
MarkdownComposer.render(String)
   │  Flexmark parser  (+ GFM tables, task lists, strikethrough, footnotes;
   │                     emoji, YAML front matter), then bare-address
   │                     autolinking (autolink-java)
   ▼
Flexmark AST                       com.vladsch.flexmark.util.ast.Document
   │  FlexmarkAstMapper            ◀── the boundary: nothing below imports Flexmark
   ▼
MarkdownDocument                   a sealed MarkdownNode tree (the semantic model)
   │  RendererRegistry             one NodeRenderer per node type, supplied by the theme
   ▼
GraphCompose document model        sections, paragraphs, RichText, tables, panels
   │  GraphCompose engine
   ▼
Layout + pagination → PDF / DOCX (beta)
```

## 1. Parsing (Flexmark)

Markdown text is parsed by [Flexmark](https://github.com/vsch/flexmark-java) with the
GFM extensions enabled (tables, task lists, strikethrough, footnotes) plus emoji
shortcodes and YAML front matter. Bare addresses (a URL, a `www.` address, an e-mail
address) are linked right after parsing by the library's own step, with autolink-java,
which keeps an HTML entity next to or inside an address. Flexmark is an implementation
detail — it never leaks past the next stage (with one opt-in exception: the
`render(com.vladsch.flexmark.util.ast.Document)` overload, for callers who already hold a
parsed Flexmark tree).

You can skip this stage: `MarkdownComposer.render(Document)` accepts a Flexmark
`Document` you parsed yourself (with whatever parser options and extensions you want).

## 2. The mapper boundary (`FlexmarkAstMapper`)

`FlexmarkAstMapper` translates the Flexmark AST into the library's own **semantic
model**. This is the single most important design decision: it is the boundary that
keeps the rest of the library free of Flexmark types.

```java
public sealed interface MarkdownNode
        permits HeadingNode, ParagraphNode, ListNode, CodeBlockNode, QuoteNode,
                ThematicBreakNode, ImageNode, TableNode, CustomBlockNode, AlertNode,
                FrontMatterNode, FootnotesNode, TocNode, UnsupportedBlockNode {
}
```

Inline content is its own sealed hierarchy (`InlineNode`: text, code, strong,
emphasis, strikethrough, link, image, line break, footnote reference, emoji, and an
unsupported-inline run). The lists above are the source of truth — see
[`MarkdownNode`](../src/main/java/io/github/demchaav/markdown/model/MarkdownNode.java)
and [`InlineNode`](../src/main/java/io/github/demchaav/markdown/model/inline/InlineNode.java).

Because the model is sealed and parser-independent:

- **Renderers never see Flexmark.** They are typed on `MarkdownNode` subtypes, so the
  parser can be replaced without touching a single renderer.
- **You can build the model by hand.** `MarkdownComposer.render(MarkdownDocument)`
  renders a model you constructed or transformed programmatically — no Markdown text
  required.
- **Switches are exhaustive.** Sealed types let renderers and tests cover every case.

## 3. Rendering (the theme)

A `MarkdownTheme` carries everything needed to turn the semantic model into a
GraphCompose document. It has three layers (see [theming.md](theming.md)):

| Layer | Type | Responsibility |
|-------|------|----------------|
| Design tokens | `MarkdownTokens` | cosmetic values — colors, fonts, sizes, spacing, shapes, page geometry, syntax colors |
| Component styles | `MarkdownStyles` | per-element styles derived from tokens (`CodeBlockStyle`, `QuoteStyle`, `CalloutStyle`, …; headings use an `InlineStyle` via `headingInline(level)`) |
| Node renderers | `NodeRenderer` in a `RendererRegistry` | how each node becomes GraphCompose builders |

Rendering walks the `MarkdownDocument` block by block. For each node, the
`RendererRegistry` looks up the `NodeRenderer` bound to that node's class and calls it
with a `RenderContext` (the theme's styles, tokens, inline renderer, image resolver
and syntax highlighter). Container nodes (quotes, callouts) render their children by
calling back into the context:

```java
ctx.renderBlocks(node.content(), host);    // dispatch child blocks through the registry
ctx.toRich(node.content(), baseStyle);     // convert inline runs to GraphCompose RichText
```

## 4. Layout & output (GraphCompose)

Renderers emit GraphCompose **builders** (sections, paragraphs, `RichText`, tables,
rounded panels) — they never draw to a page or compute coordinates. The GraphCompose
engine owns measurement, line breaking, pagination, keep-together behaviour and the
final PDF (or other backend) output.

The composer wires the theme's page geometry and any bundled fonts into a
`DocumentSession`, then asks it for bytes, a file, or a stream:

```java
composer.render(md).toPdfBytes();
composer.render(md).writePdf(Path.of("out.pdf"));
composer.render(md).writePdf(outputStream);

// Beta: semantic Word (DOCX) export (requires optional graph-compose-render-docx)
composer.render(md).toDocxBytes();
composer.render(md).writeDocx(Path.of("out.docx"));
composer.render(md).writeDocx(outputStream);
```

## Unsupported content, diagnostics & strict mode

A document engine must not lose content silently. When the mapper meets a block or
inline element it does not model (a raw HTML block, unmodelled inline HTML, …) it does
**not** drop it — it preserves the original source in an `UnsupportedBlockNode` /
`UnsupportedInlineRun`, which a renderer surfaces as raw text. Formulas (`$...$`,
`$$...$$`) and Mermaid diagrams are shown as their source too, and an image no output can
show is replaced by its alt text. A footnote definition no output shows (nothing cites it,
or its label is defined earlier) is left out, as on GitHub, and reported.

`Rendered.diagnostics()` reports all of it as a list of `MarkdownDiagnostic`s
(`io.github.demchaav.markdown.diagnostics`), each with a `message()` and, where the source
line is known, a `line()`:

| Diagnostic | Reports | Found |
|---|---|---|
| `UnsupportedContent` | raw HTML, a formula or a Mermaid diagram shown as source, or a footnote definition no output shows (left out) | by `render(...)` |
| `UnavailableImage` | an image the theme's `ImageResolver` gives no drawable bytes for, or a `:shortcode:` emoji the theme's `EmojiResolver` gives empty or undrawable bytes for (shown as an emoji the resolver lacks) | by `render(...)`, which resolves every image and every shortcode once |
| `MissingGlyph` | a character neither the PDF font nor a font it falls back to has a glyph for (the PDF draws `?`) | by a check of the built document |
| `RemovedCharacter` | a private-use, unassigned or control character the outputs drop | by a check of the built document |
| `ClippedContent` | content a PDF page cuts off at its bottom edge: a table body row taller than a page gets a page of its own, and what does not fit is not drawn in the PDF and page images; the DOCX keeps the whole row | by a check of the page layout the PDF output draws |
| `DocxLayoutSkipped` | a DOCX written without page layout, because the document cannot be laid out on pages (a table header row taller than a page, say, since the header repeats on every page the table continues on); Word then breaks the pages without the layout's keep-with-next and keep-together marks, and the page background and the measured line heights and column widths are left out | by DOCX output, which asks the session for its layout just before the export does; listed from the first DOCX written that way |

The character check and the cut-content check run once, on the first `diagnostics()` call or
the first PDF or page-image output, on the document as the PDF output builds it, and their
result is kept. The cut-content check reads the page layout: a first `diagnostics()` call lays
the document out for it, and a PDF written afterwards lays it out again for itself; when a PDF
or page-image output comes first, the check reads that output's layout.
`render(MarkdownDocument)` gives no source lines.

The layout check reuses the engine: `DocumentSession.layoutGraph()` is the call the DOCX
export makes, and the session keeps the layout it computes, so a document that lays out is
laid out once and its DOCX is unchanged. A failed layout is not kept, so the export tries
it once more (only in that case). When the layout fails, the export catches the same
failure and writes the DOCX from the document's structure alone; the diagnostic carries the
engine's reason, which is not a contract and has no source line. PDF and page-image output
never report it: they fail on such a document.

For pipelines that would rather fail than emit unfaithful output,
`MarkdownComposer.builder().strictMode(true)` refuses instead: `render(...)` throws a
`MarkdownDiagnosticsException` (a subclass of `UnsupportedMarkdownException`) listing every
unsupported place and unavailable image, and each output throws it, before writing its first
byte, for the characters it would lose (PDF and page images: missing glyphs and removed
characters; DOCX: removed characters only, since it keeps the others as text), for PDF and page
images for content a page would cut off, and, for DOCX, for a document it would write without
page layout.

## Why decouple the parser?

A plain Markdown→PDF converter bakes the parser, the styling and the layout into one
pass. That makes it impossible to reskin without editing content, to reuse a renderer
across looks, or to feed in a model from somewhere other than Markdown text. Splitting
the pipeline at the semantic model buys all three — at the cost of one mapping stage.

See also: [theming.md](theming.md) · [custom-renderers.md](custom-renderers.md)
