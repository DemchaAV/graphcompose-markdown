# Custom renderers

> The [user manual](../assets/readme/manual.md) is rendered with a swapped renderer —
> its page-numbered contents is `BookTocRenderer` replacing the default `[TOC]` renderer.

A `NodeRenderer` decides *how* one kind of semantic node becomes a GraphCompose
document fragment. Override one to restyle a single element; bundle a set into a
`RendererPack` to ship a whole behaviour layer; register one against a `:::` type to
render your own block.

## The contract

```java
@FunctionalInterface
public interface NodeRenderer<N extends MarkdownNode> {
    void render(N node, SectionBuilder host, RenderContext ctx);
}
```

- `node` — the semantic node (a sealed `MarkdownNode` subtype, never a Flexmark type).
- `host` — the GraphCompose `SectionBuilder` to emit into (`addParagraph`, `addRich`,
  `addList`, `addTable`, `addLine`, `addImage`, `addSection`, …).
- `ctx` — the `RenderContext`: everything you need to style and to render children.

A renderer **emits builders**; it never draws to a page or computes geometry. The
engine handles measurement, line breaking and pagination.

## The `RenderContext` API

| Method | Returns | Use |
|--------|---------|-----|
| `styles()` | `MarkdownStyles` | per-element component styles (derived from tokens) |
| `tokens()` | `MarkdownTokens` | raw design tokens |
| `toRich(nodes, base)` | `RichText` | convert inline runs → GraphCompose `RichText` |
| `paragraphInline()` / `headingInline(level)` | `InlineStyle` | base inline style for body / a heading level |
| `renderBlock(node, host)` | `void` | dispatch one child block through the registry |
| `renderBlocks(nodes, host)` | `void` | dispatch a list of child blocks |
| `highlighter()` | `SyntaxHighlighter` | tokenize code for highlighting |
| `images()` | `ImageResolver` | the theme's own resolver, for a custom `ImageNode` renderer: it gets every source's bytes, an SVG's included |
| `withTextColor(color)` | `RenderContext` | a context whose inline text defaults to `color` |
| `availableWidth()` | `double` | the width in points a block may take here: the theme's content width at the top level, less the insets of every container around it |
| `withAvailableWidth(width)` | `RenderContext` | a context for a container's children whose content area is `width` points wide |
| `footnoteBackAnchor(content)` | `String` | the anchor a block that cites footnotes declares so each note can link back to it, or `null` (see below) |

**Always read styling from `ctx`, never hard-code values** — that is what lets a token
change cascade across the whole theme.

`render(...)` resolves every image once and the built-in renderers draw exactly the bytes
found drawable then. A custom `ImageNode` renderer that draws a format the built-ins cannot
(an SVG, say) still works, but `Rendered.diagnostics()` reports that image as an
`UnavailableImage`, and strict mode refuses the document, because the check judges by what
the built-in renderers draw.

`:shortcode:` emoji follow the same rule. `render(...)` asks the theme's `EmojiResolver` once
per shortcode, and `ctx.toRich(...)` draws the bytes found drawable then. An emoji whose bytes
are empty or not a picture the outputs can draw is shown as one the resolver lacks (the
`graph-compose-emoji` glyph, else the `:shortcode:` text), reported as an `UnavailableImage`,
and refused in strict mode. An `EmojiRun` a custom renderer builds itself, for a shortcode the
document does not hold, is not checked by `render(...)`: `ctx.toRich(...)` resolves it through
the theme's `EmojiResolver` when the output is built, so damaged bytes there are not reported,
and building the PDF or DOCX fails with an `IllegalArgumentException`.

`ImageNode.alt` and `ImageRun.alt` are plain text, the alt text's Markdown formatting removed
(`![a **b**](x)` gives `a b`). The built-in image renderers pass it to the image builder's
`altText(...)`, which the DOCX writes as the picture's description; a custom `ImageNode`
renderer passes it the same way to keep it.

A note links back to the block that cites it only when that block declares the note's anchor. A
block renderer whose text cites footnotes calls `ctx.footnoteBackAnchor(content)` until it
returns `null`, and declares every anchor it gets: each call marks its anchor placed and returns
the block's next footnote not yet placed. One node declares one anchor, so the built-in
renderers keep the first on the block itself (`anchor(...)` on its builder) and wrap the block
in a bare section for each other one; the way back then lands at the top of the block. A note
whose anchor is never handed out (cited only in an image's alt text, or only by a renderer that
does not call this method) gets its number as plain text, with no link back. One exception:
notes are drawn in number order, so a note cited only inside a note drawn after it is linked on
the assumption that the citing block calls this method, as every built-in renderer does.

## Example: a labelled code block

Override `CodeBlockNode` to add a language label bar above the panel, reusing the
theme's code styling:

```java
NodeRenderer<CodeBlockNode> labelled = (node, host, ctx) -> {
    if (!node.language().isBlank()) {
        host.addParagraph(p -> p.text(node.language().toUpperCase())
                .textStyle(/* a small muted style from ctx.styles()/tokens() */));
    }
    // delegate the body to the built-in behaviour, or emit your own using
    // ctx.highlighter() + ctx.styles().syntaxColor(type)
};

MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
        .renderer(CodeBlockNode.class, labelled)
        .build();
```

## Example: a container that renders children

Container nodes recurse through the context. A blockquote-like renderer:

```java
NodeRenderer<QuoteNode> quote = (node, host, ctx) -> {
    var style = ctx.styles().quote();
    double padding = style.padding();
    // the children get the width left inside the padding (see the next section)
    RenderContext inner = ctx.withAvailableWidth(ctx.availableWidth() - 2 * padding);
    host.addSection(panel -> {
        panel.accentLeft(style.barColor(), style.barWidth());  // drawn over the left padding
        panel.padding(DocumentInsets.of(padding));
        inner.renderBlocks(node.content(), panel);  // ← child blocks dispatch back through the registry
    });
};
```

### Passing the width to children

Tables and thematic breaks (`---`) size themselves from `ctx.availableWidth()`, not from the page.
A container that insets its children — padding, a margin, an indent — hands them a context
with that much less width, so a table inside it fits instead of failing the PDF render or
running past the margin in DOCX:

```java
NodeRenderer<QuoteNode> boxed = (node, host, ctx) -> {
    double inset = 30;                                    // left and right padding of the box
    RenderContext inner = ctx.withAvailableWidth(ctx.availableWidth() - 2 * inset);
    host.addSection(box -> {
        box.padding(new DocumentInsets(0, inset, 0, inset));
        inner.renderBlocks(node.content(), box);          // children get the narrower width
    });
};
```

Subtract exactly what the container takes from the width — its left and right padding,
margin or indent. An accent bar drawn with `accentLeft` sits over the left padding and takes
no width of its own; the built-in blockquote subtracts its bar only because it adds the bar's
width to its own left padding. The derived context keeps the inherited text colour and the document's
heading anchors and footnotes; `withTextColor` keeps the width in the same way.

A renderer that does not call `withAvailableWidth` works as before: its children get the
width of the context it was given, which at the top level is the theme's content width.

## Renderer packs

A `RendererPack` bundles renderers so a project can ship and compose its own set:

```java
public interface RendererPack {
    void registerInto(RendererRegistry registry);
}
```

`StandardPack` registers every built-in renderer. Apply packs in order (later packs
override earlier bindings for the same node type), then override individuals:

```java
MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
        .pack(new MyAlertsPack())                 // bundle from another source
        .renderer(CodeBlockNode.class, labelled)  // override one node type
        .build();
```

```java
public final class MyAlertsPack implements RendererPack {
    @Override public void registerInto(RendererRegistry registry) {
        registry.register(QuoteNode.class, new FancyQuoteRenderer());
        registry.registerCustomBlock("note", new NoteRenderer());
    }
}
```

## Custom `:::` block types

A fenced custom block —

```markdown
:::chart bar
revenue, 120
margin, 22
:::
```

— is parsed into a `CustomBlockNode(String type, String variant, List<MarkdownNode> content)`
(here `type = "chart"`, `variant = "bar"`, and the body lines are the nested
`content`). Anything after the type on the opening line other than one plain-name word (more
words, one word of another shape such as `*bar*` or `$x$`, or text glued to the type such as
`:::note[Title]`) is the first paragraph of `content()`; `variant()` is still the first word set
apart by white space (text glued to the type gives none), so a renderer that prints its variant
shows that word twice. Register a renderer for a specific `type`:

```java
MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
        .customBlock("chart", new ChartRenderer())   // type-specific
        .build();
```

`.customBlock(type, renderer)` (and `RendererRegistry.registerCustomBlock(type, r)`)
dispatch by the block's `type`. Any unregistered `:::` type falls back to the built-in
**callout** style, so `:::callout warning` works out of the box. Custom-block
extraction is a text-level pre-pass, so it runs only for `render(String)` (not for the
bring-your-own-AST entry points).

> The semantic model is **sealed**, so a `:::` block (`CustomBlockNode`) is the only way to
> introduce a block type of your own. You can override or replace the renderer for any existing
> node type, but you cannot add a new `MarkdownNode` subtype — the `NodeRenderer<N>` /
> `MarkdownTheme.Builder.renderer(Class<N>, …)` generics bind to the existing node classes, not
> to types you define.

## Syntax highlighting

Code highlighting is a pluggable SPI:

```java
@FunctionalInterface
public interface SyntaxHighlighter {
    List<CodeToken> highlight(String code, String language);
}
```

The default `RegexSyntaxHighlighter` covers ~15 common languages with no extra
dependency. To plug a grammar-based engine (TextMate, a real lexer, …), implement the
interface and set it on the theme:

```java
MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
        .highlighter(new MyTextMateHighlighter())
        .build();
```

Each returned `CodeToken` carries a `CodeTokenType`; the renderer colors it via
`ctx.styles().syntaxColor(type)`, which resolves to the theme's `SyntaxColors`. The
concatenation of all token texts must equal the input verbatim (the renderer relies on
this to preserve whitespace and indentation).

See also: [architecture.md](architecture.md) · [theming.md](theming.md)

## Swapping a built-in renderer

Every built-in is replaceable per node type. The library ships one such alternative
itself: `BookTocRenderer` turns the `[TOC]` marker into a print-style contents page with
dot leaders and live page numbers, in place of the default clickable link list:

```java
MarkdownTheme book = MarkdownTheme.builder(DefaultMarkdownTheme.light())
        .renderer(TocNode.class, new BookTocRenderer("Contents"))
        .build();
```

The same seam accepts your own renderer for any node type — tables, code blocks,
headings — while every other component is reused.

A heading or TOC renderer needs the anchors the built-ins plan up front (so its links stay
navigable). Those are on `RenderContext`: `ctx.headingSlug(headingNode)` returns the planned,
document-unique slug for a heading — use it rather than `ctx.headingAnchor(title)`, which
allocates a *fresh* slug and would desync your anchor from what `[TOC]` and `[text](#slug)`
jump to; the slug follows GitHub's rule, so `## Install & Run` gets `install--run` — and
`ctx.tocEntries()` returns the document's headings (level, text, slug) as public
`TocEntry` records for a custom `NodeRenderer<TocNode>` to lay out. `BookTocRenderer` is built on
exactly these.
