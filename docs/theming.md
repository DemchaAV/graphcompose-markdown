# Theming

> Want to *see* every theming feature in one rendered document? Open the
> [user manual](../assets/readme/manual.md) and its PDFs —
> [light](../assets/readme/manual.pdf) / [dark](../assets/readme/manual-dark.pdf) are the
> **same Markdown source** through two themes.

A `MarkdownTheme` decides how a document looks. It is built from three layers so you
override exactly what you need and reuse everything else.

```text
MarkdownTokens   (cosmetic values)
      │  derives
MarkdownStyles   (per-element component styles)
      │  read by
NodeRenderer…    (behaviour, in a RendererRegistry)
```

## Layer 1 — design tokens (`MarkdownTokens`)

Pure cosmetic values, grouped:

| Group | Holds |
|-------|-------|
| `ColorTokens` | text, muted text, accent, links, surface (the page background), code background, quote bar, rules, table row background |
| `TypographyTokens` | body / heading / code font families, body & code sizes, line spacing, the six heading sizes |
| `SpacingTokens` | block gaps, paddings, the top-level list indent (`listIndent`), table cell padding |
| `ShapeTokens` | corner radii, border/line weights |
| `PageTokens` | page size, margins, content width, `keepHeadingWithNext` |
| `SyntaxColors` | code highlight colors (keyword, string, comment, number, annotation, function) |

Swap a token group to reskin everything that derives from it. Tokens are immutable
records with `withX` copy methods:

```java
MarkdownTokens tokens = base.tokens()
        .withColors(base.tokens().colors().withAccent(DocumentColor.rgb(0, 120, 212)))
        .withSyntax(SyntaxColors.defaultDark());
```

`PageTokens.keepHeadingWithNext` (default `true`) is the one non-cosmetic token: it
decides whether a heading may be left stranded as the last block on a page, apart
from the content it introduces. Set it to `false` for the plain flow:

```java
PageTokens page = base.tokens().page();
MarkdownTokens tokens = base.tokens().withPage(
        new PageTokens(page.pageSize(), page.margin(), page.contentWidth(), false));
```

## Layer 2 — component styles (`MarkdownStyles`)

`MarkdownStyles` derives per-element styles (`CodeBlockStyle`, `QuoteStyle`,
`ListStyle`, `RuleStyle`, `CalloutStyle`, `TableStyle`) from the tokens; headings use an
`InlineStyle` via `headingInline(level)`. Renderers read styling exclusively from here
(via the `RenderContext`), never from literal values — so a token change cascades
everywhere automatically.

`ListStyle.indent` (from `SpacingTokens.listIndent`) places only a **top-level** list's
markers. A nested list's markers stand at its parent item's text column, so each level
steps in by its parent's marker and gap, not by a fixed amount. A `[TOC]` still indents
each level by `indent`. Item text hangs: wrapped lines and an item's later paragraphs,
code blocks and tables start where its text starts, not under the marker.

## Layer 3 — node renderers

The behaviour layer. See [custom-renderers.md](custom-renderers.md).

## Building a theme

### Derive from an existing theme (recommended)

`MarkdownTheme.builder(base)` copies the base theme's tokens, renderers, image
resolver, syntax highlighter and registered fonts — you override only what differs:

```java
MarkdownTheme custom = MarkdownTheme.builder(DefaultMarkdownTheme.light())
        .tokens(base.tokens().withColors(myColors))   // reskin tokens
        .renderer(CodeBlockNode.class, myCodeRenderer) // swap one renderer
        .build();
```

### From scratch

`MarkdownTheme.builder()` starts empty. Supply tokens and a set of renderers (usually
via `.pack(new StandardPack())` to get all the built-ins), then override:

```java
MarkdownTheme theme = MarkdownTheme.builder()
        .tokens(myTokens)
        .pack(new StandardPack())
        .build();
```

`DefaultMarkdownTheme.of(MarkdownTokens)` is a shortcut: a token bundle plus the
standard renderers.

## Ready-made theme packs

`io.github.demchaav.markdown.theme.packs`:

| Pack | Look |
|------|------|
| `GitHubTheme.light()` / `.dark()` | GitHub Primer palette, sans + monospace |
| `AcademicTheme.light()` | serif body, generous leading, wide margins |
| `MinimalTheme.light()` | monochrome, hairline rules, lots of whitespace |
| `BusinessReportTheme.light()` | serif headings over a sans body, navy + teal |
| `EmbeddedFontsTheme.light()` / `.dark()` | the default theme in embedded Fira Sans and JetBrains Mono, for Cyrillic, Arabic and symbols (needs `graph-compose-fonts`, see [Rich fonts](#rich-fonts-optional)) |

```java
MarkdownComposer.create(GitHubTheme.dark()).render(md).writePdf(path);
```

## Syntax-highlight colors

`SyntaxColors` is a token group with `defaultLight()` and `defaultDark()` palettes.
Dark themes use the dark palette; everything else defaults to light. Override per
theme:

```java
MarkdownTokens t = base.tokens().withSyntax(SyntaxColors.defaultDark());
```

The token kind → color mapping is exposed via `MarkdownStyles.syntaxColor(type)`. To
change *which* spans get colored (the tokenizer), swap the highlighter — see
[custom-renderers.md](custom-renderers.md#syntax-highlighting).

## Rich fonts (optional)

The default themes use the PDF base-14 fonts (Helvetica, Times, Courier), so the core
needs no font artifact. Those fonts have no Cyrillic, Greek or symbols such as
`≤ ≥ ≠ → ←`: the PDF draws them as `?`, and `Rendered.diagnostics()` reports each as a
`MissingGlyph` (a DOCX keeps them as text). For those, add
`io.github.demchaav:graph-compose-fonts` (declared `optional`) and name a bundled family:

| `FontFamily` | Font | Draws |
|---|---|---|
| `FIRA_SANS` | Fira Sans | Latin, Cyrillic, Greek and symbols such as `₴ ≤ ≥ ≠ → ←` |
| `LATO` | Lato | Latin, Cyrillic, Greek and symbols such as `₴ ≤ ≥ ≠ → ←` |
| `MONO_JETBRAINS` | JetBrains Mono | Latin, Cyrillic for Russian, Ukrainian and Belarusian (U+0400–U+045F except `Ѐ Ѝ ѐ ѝ`, plus `Ґ ґ`; 30 of the 160 code points U+0460–U+04FF), modern Greek and symbols such as `₴ ≤ ≥ ≠ → ←`; for code |

Each family has its regular, bold, italic and bold-italic faces; the engine picks the face
from the text's decoration, and registers the bundled families in every document itself,
so a theme only names the family. Three ways to use them:

```java
// a ready theme: Fira Sans for text and headings, JetBrains Mono for code
MarkdownTheme embedded = EmbeddedFontsTheme.light();        // or .dark()

// only the code font of any theme
MarkdownTheme monoCode = BundledFonts.jetBrainsMonoCode(GitHubTheme.light());

// your own tokens
MarkdownTokens t = base.tokens();
MarkdownTheme lato = MarkdownTheme.builder(base)
        .tokens(t.withTypography(t.typography()
                .withBodyFamily(FontFamily.LATO)
                .withHeadingFamily(FontFamily.LATO)))
        .build();
```

`EmbeddedFontsTheme` keeps the default theme's colours, sizes and spacing. A PDF embeds the
faces it draws, and a DOCX embeds the faces it uses. The cost: these fonts
have a taller line than Helvetica and Courier, a body line about a fifth taller and a code
line about three fifths, so a document takes more pages; a DOCX grows by about 1.1 MB, and
its line heights are written as "at least" instead of exact. Arabic is drawn in Amiri, from
the same artifact, through GraphCompose's font fallback chain (a DOCX that uses it grows by
about 0.2 MB more). Only `EmbeddedFontsTheme`, and a theme built on it that keeps its font
families, draws Arabic: the default themes, `BundledFonts.jetBrainsMonoCode` and tokens that
name a bundled family still draw it as `?` and report it. No bundled font
draws Japanese: to draw it, add your own font as
[font-research.md](font-research.md#adding-your-own-font-for-japanese) shows. A character no
font draws is still drawn as `?` and reported.

Without the artifact on the runtime classpath, `TypographyTokens` that name `FIRA_SANS`,
`LATO` or `MONO_JETBRAINS` (as body, heading or code family) refuse to build: they throw an
`IllegalStateException` that names `io.github.demchaav:graph-compose-fonts`, and so do
`EmbeddedFontsTheme.light()` / `.dark()` and `BundledFonts.jetBrainsMonoCode`. The error comes
when the theme is built, not halfway through a render.

## Images

`MarkdownTheme.builder().imageResolver(...)` sets the `ImageResolver` SPI used to load
`![alt](src)` sources (the composer uses the theme's resolver). The default resolves
local and classpath paths; network fetching is opt-in (implement your own resolver).

`render(...)` resolves every image once, through the theme's resolver. A block image is
drawn at its own size, one pixel to one point, and only made smaller, with one scale for
both sides, to fit the width it stands in (a list or a quote narrows it) and the page's
text area; an inline image keeps to the line height and is never enlarged. An image the
resolver gives no bytes for (a missing file, a path outside a sandboxed folder, a remote
address the default resolver does not fetch), or whose bytes are not a JPEG, PNG, GIF, BMP
or TIFF the outputs can read (SVG, WebP, a damaged file), is shown as its alt text, or its
source when the alt text is empty, and reported by `Rendered.diagnostics()` as an
`UnavailableImage`; strict mode refuses the document.

`MarkdownTheme.builder().emojiResolver(...)` sets the `EmojiResolver` that gives PNG bytes
for `:shortcode:` emoji. `render(...)` asks it once per shortcode. An emoji it gives nothing
for is shown as the `graph-compose-emoji` glyph when that artifact is on the classpath and
holds it, else as the `:shortcode:` text, and is not reported. An emoji whose bytes are empty
or not a picture the outputs can draw is shown the same way, reported as an
`UnavailableImage`, and refused in strict mode.

See also: [architecture.md](architecture.md) · [custom-renderers.md](custom-renderers.md)

## Page chrome: the running footer

`FooterTokens` is the token group for an optional page footer. It is **disabled by
default**; enable the ready-made "Page N of M" preset, or build a custom one
(`left`/`center`/`right` templates with `{page}`, `{pages}`, `{date}` placeholders,
font size, colour, `showOnFirstPage`):

```java
MarkdownTheme t = DefaultMarkdownTheme.light();
MarkdownTheme numbered = MarkdownTheme.builder(t)
        .tokens(t.tokens().withFooter(FooterTokens.pageNumbers()))
        .build();
```
