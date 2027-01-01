---
title: GraphCompose Markdown
subtitle: User Manual — written in Markdown, rendered by the library itself
author: Artem Demchyshyn
date: 2026-11-30
---

# Contents

[TOC]

# What is this?

**graphcompose-markdown** turns Markdown into themed, paginated PDF (and editable Word DOCX,
beta). It parses with
[Flexmark](https://github.com/vsch/flexmark-java), maps the parse tree onto an independent
semantic model, and renders that model through the
[GraphCompose](https://github.com/DemchaAV/GraphCompose) engine, which owns measurement,
layout, pagination and output.

Three concerns stay separate, and that separation is the whole point:

- **Content** --- your Markdown text.
- **Appearance** --- a theme: colors, fonts, spacing, per-element styles, renderers.
- **Layout** --- the engine: measurement, pagination, PDF and DOCX.

The same Markdown can be reskinned into a completely different document without touching
its text. The document you are reading right now is the proof: it is a plain `.md` file
rendered by the library, using the book-style table of contents above (with live page
numbers), the "Page N of M" footer below, vector emoji, and smart punctuation --- every
dash, ellipsis and curly quote in this manual was typed as `--`, `...` and straight quotes.

> [!NOTE]
> Everything shown in this manual is produced by the code paths it documents. If a feature
> renders here, it works.

# Installation

The library is a single Maven dependency; the GraphCompose engine comes in transitively:

```xml
<dependency>
    <groupId>io.github.demchaav</groupId>
    <artifactId>graph-compose-markdown</artifactId>
    <version>0.5.0</version>
</dependency>
```

Three **optional** companion artifacts unlock extras; add them only if you want them:

| Artifact | What it adds |
|---|---|
| `graph-compose-render-docx` | Editable Word (DOCX) export (beta) |
| `graph-compose-fonts` | Cyrillic, Greek, Arabic and symbols in the PDF of every built-in-font theme; `EmbeddedFontsTheme`, `BundledFonts` |
| `graph-compose-emoji` | Noto vector emoji: `:rocket:` just works :rocket: |

**Cyrillic, Greek, Arabic and symbols in the PDF:** add `io.github.demchaav:graph-compose-fonts`
--- nothing else. The default theme, and every theme on the built-in fonts, then draws them
(`₴ ≤ ≥ ≠ → ←` too) in bundled fonts. It stays optional: English text needs no font artifact,
and a DOCX does not need it (Word chooses the font). The same artifact brings
`EmbeddedFontsTheme`, for one font family across the whole text and fonts embedded in the DOCX
(see [Embedded fonts](#embedded-fonts)).

```xml
<dependency>
    <groupId>io.github.demchaav</groupId>
    <artifactId>graph-compose-fonts</artifactId>
    <version>1.1.0</version>
</dependency>
```

Requires Java 17+.

# Quick start

```java
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import java.nio.file.Path;

MarkdownComposer composer = MarkdownComposer.create(DefaultMarkdownTheme.light());

composer.render("# Hello\n\nWorld").writePdf(Path.of("hello.pdf"));
composer.renderFile(Path.of("doc.md")).writePdf(Path.of("doc.pdf"));
```

A composer is immutable and thread-safe --- build it once, reuse it everywhere.

## Ways in, ways out

| Take this in | Call |
|:---|:---|
| A Markdown string | `render(String)` |
| A Markdown file (UTF-8, relative images resolve next to it) | `renderFile(Path)` |
| A file with your own image resolver | `renderFile(Path, ImageResolver)` |
| A parsed Flexmark `Document` | `render(Document)` |
| A hand-built semantic model | `render(MarkdownDocument)` |

| Get this out | Call |
|:---|:---|
| A PDF file | `writePdf(Path)` |
| A PDF stream | `writePdf(OutputStream)` |
| PDF bytes | `toPdfBytes()` |
| A Word DOCX file / stream / bytes (beta) | `writeDocx(Path)` / `writeDocx(OutputStream)` / `toDocxBytes()` |
| Page images (thumbnails, previews) | `toImages(dpi)` / `toImage(pageIndex, dpi)` |

> **Known limits of the DOCX in Word.** The PDF has none of these:
> - underscores in code lines are not drawn, though the characters are in the file;
> - the lines of a quote, and of some list items that run onto the next page (one that cites a footnote, for example), stand closer together than in the PDF;
> - a long table inside a quote can leave an empty page where it is split.

# What renders

Everything in this section is live --- the source of this manual uses each feature.

## Inline formatting

Paragraphs carry **bold**, *italic*, ~~strikethrough~~ and `inline code` on its rounded
chip. Links come in three kinds: [external](https://github.com/DemchaAV/graphcompose-markdown),
bare autolinks like https://github.com or www.github.com, and internal jumps --- [back to the contents](#contents)
is a native PDF go-to action, not decoration. Footnotes are clickable in both
directions.[^bidir]

[^bidir]: Click the marker above to land here; click the `[1]` at the start of this note
    to jump back to the top of the paragraph that cites it.

## Smart punctuation

This manual is rendered with `smartPunctuation(true)`: dashes -- and --- em-dashes,
ellipses... and "curly quotes" are typed as plain ASCII in the source. It is off by
default (GitHub does not smart-quote); code always stays verbatim: `a --flag "x"`.

## Lists and tasks

1. Ordered lists keep their numbering
2. and nest:
   - unordered bullets cycle shape by depth
   - task lists render real checkboxes:
     - [x] parse Markdown
     - [x] map to the semantic model
     - [ ] profit

In a DOCX these are real Word lists, with text bullets in place of the drawn ones; task boxes
stay drawn.

## Tables

| Feature | Alignment | Status |
|:--------|:---------:|-------:|
| GFM tables | center | :white_check_mark: |
| Per-column alignment | center | :white_check_mark: |
| Inline formatting in cells | **works** | `yes` |

## Code with syntax highlighting

```java
// The built-in RegexSyntaxHighlighter covers ~15 languages, no extra dependency.
public static void main(String[] args) {
    var composer = MarkdownComposer.create(GitHubTheme.dark());
    byte[] pdf = composer.render("# Reskinned").toPdfBytes(); // 42 ways to say hello
}
```

## Quotes, alerts and callouts

> A blockquote is a left-accented aside. Design tokens drive its cosmetics.

> [!TIP]
> The five GitHub alerts (`NOTE`, `TIP`, `IMPORTANT`, `WARNING`, `CAUTION`) render as
> color-coded panels with vector icons.

> [!WARNING]
> Their accent colors are theme tokens (`AlertColors`) --- a dark theme can retune them.

:::callout success
`:::` custom blocks are an extension seam: register your own renderer per block type,
or let unbound types fall back to this callout style.
:::

## Emoji

With `graph-compose-emoji` on the classpath, shortcodes render as crisp vector glyphs at
any size: :rocket: :white_check_mark: :heart: :star: :fire: --- no image files to supply.
Geometric emoji typed literally render as native vector shapes even without it:
status 🔴 blocker, 🟡 important, 🟢 nice to have --- and inside code too:

```
Priority: 🔴 blocker  🟡 important  🟢 nice to have
```

An unknown shortcode stays readable text: :definitelynotanemoji:.

# Theming

A theme has three layers; override exactly as much as you need:

1. **Design tokens** (`MarkdownTokens`) --- colors, fonts, sizes, spacing, page geometry.
2. **Component styles** (`MarkdownStyles`) --- per-element styles derived from tokens.
3. **Node renderers** (`NodeRenderer`) --- the behaviour turning each node into engine calls.

```java
MarkdownTheme base = DefaultMarkdownTheme.light();

MarkdownTheme custom = MarkdownTheme.builder(base)
        .tokens(base.tokens().withColors(
                base.tokens().colors().withCodeBackground(DocumentColor.rgb(246, 248, 250))))
        .renderer(CodeBlockNode.class, new MyLabeledCodeBlockRenderer())
        .build();
```

Ready-made packs ship in `io.github.demchaav.markdown.theme.packs`: `GitHubTheme`
(light/dark), `AcademicTheme`, `MinimalTheme`, `BusinessReportTheme`, `EmbeddedFontsTheme`
(light/dark) --- plus `DefaultMarkdownTheme.light()` / `.dark()`.

## Embedded fonts

The default themes draw in the PDF's built-in fonts (Helvetica, Times, Courier). They need
no font artifact. Those fonts have no Cyrillic, no Greek and no symbols such as arrows,
comparison signs or the hryvnia sign. With the optional `graph-compose-fonts` artifact on the
classpath the PDF draws those in bundled fonts --- Fira Sans behind Helvetica, Tinos behind
Times, Cousine behind Courier and Amiri for Arabic, in the same bold or italic face --- while
a document the built-in fonts draw in full stays as it was. Without the artifact the PDF draws each of
those characters as `?` and the library reports it (see
[Diagnostics and strict mode](#diagnostics-and-strict-mode)).

Limits, with the artifact:

- no bundled font draws Japanese: it is still drawn as `?` and reported;
- the repeating footer gets no fallback, so a character its font lacks is `?` there too;
- a line that holds a bundled font is slightly taller (about 3 pt with Cyrillic in the
  default theme, about 9 pt with Arabic), so a page can break earlier;
- `gcmd` ships the artifact's version 1.0.0, which has no Amiri: it draws Cyrillic and
  symbols, but not Arabic;
- the fallback does not reach a DOCX: Word chooses the font for those characters.

`EmbeddedFontsTheme` is the choice for one font family across the whole text, and for fonts
inside the DOCX, so it looks the same without Word choosing a font:

```java
MarkdownTheme theme = EmbeddedFontsTheme.light();   // or .dark()
```

It is the default theme in Fira Sans for text and headings and JetBrains Mono for code,
with the same colours, sizes and spacing; a DOCX embeds the faces it uses. Any theme can name
the bundled families itself, `FontFamily.FIRA_SANS`, `LATO` or `MONO_JETBRAINS`, through its
typography tokens, or keep its text font and take only JetBrains Mono for code with
`BundledFonts.jetBrainsMonoCode(theme)`.

The cost: these fonts have a taller line, so a document takes more pages, and a DOCX grows
by about 1.1 MB. Arabic is drawn in Amiri, from the same artifact, through the engine's font
fallback chain, and a paragraph, heading or table cell that opens with it runs right to left.
Code set in JetBrains Mono by `BundledFonts.jetBrainsMonoCode`, and text in a bundled family
that tokens name, have no fallback (unless the theme registers one, as this theme does) and still
draw Arabic as `?`. To draw Japanese, add a font
of your own as `docs/font-research.md` shows. Without the artifact, the theme
and any tokens that name a bundled family throw an `IllegalStateException` naming
`io.github.demchaav:graph-compose-fonts` --- at once, not halfway through a render.

# Navigation and page chrome

Long documents stay navigable; this manual demonstrates all of it:

- **PDF outline** --- every heading becomes a bookmark; the panel opens automatically
  (opt out: `builder().openOutline(false)`).
- **Anchors** --- every heading gets a GitHub-style slug, so `[text](#what-renders)`
  jumps [there](#what-renders).
- **`[TOC]`** --- the marker at the top of this manual expands into the contents. Two forms:
  the default clickable link list, and the book form used here --- dot leaders and live page
  numbers, resolved by the engine after layout:

```java
MarkdownTheme book = MarkdownTheme.builder(base)
        .renderer(TocNode.class, new BookTocRenderer("Contents"))
        .tokens(base.tokens().withFooter(FooterTokens.pageNumbers()))
        .build();
```

- **Footer** --- the "Page N of M" at the bottom of every page here is `FooterTokens`:
  `left`/`center`/`right` templates with `{page}`, `{pages}` and `{date}` placeholders,
  disabled by default.

# Extending

- **Custom `:::` blocks** --- `builder().customBlock("chart", new ChartRenderer())` routes
  every `:::chart` block to your renderer.
- **Swap any renderer** --- `builder().renderer(TableNode.class, myTableRenderer)` replaces
  one node type and reuses everything else (that is exactly how the book TOC works).
- **Emoji override** --- an `EmojiResolver` supplying PNG bytes wins over the vector set.
  Bytes that are empty or not a picture are shown as if the resolver lacked that emoji,
  reported as an `UnavailableImage`, and refused in strict mode.
- **Syntax highlighting** --- plug a grammar-based `SyntaxHighlighter` via
  `builder().highlighter(...)`; colors stay theme tokens.
- **Strict mode** --- `builder().strictMode(true)` refuses what the document cannot keep as
  written; see the next section.

# Diagnostics and strict mode

Nothing is lost silently. Raw HTML, formulas and Mermaid diagrams are shown as their
source; an image no output can show (a missing file, a remote address the default resolver
does not fetch, an SVG) is replaced by its alt text. A footnote definition nothing cites, or
a later definition of a label already defined, is left out, as on GitHub. `diagnostics()` lists every such place,
every character an output would lose, and the content a PDF page would cut off:

```java
MarkdownComposer.Rendered rendered = composer.render(markdown);
for (MarkdownDiagnostic problem : rendered.diagnostics()) {
    System.err.println(problem.message());
}
rendered.writePdf(Path.of("doc.pdf"));
```

There are six kinds, each with a `message()` and, when the source line is known, a
`line()`:

| Diagnostic | What it reports |
|:---|:---|
| `UnsupportedContent` | raw HTML, a formula or a Mermaid diagram shown as source, or a footnote definition no output shows (left out) |
| `UnavailableImage` | an image shown as its alt text, or an emoji whose image cannot be drawn |
| `MissingGlyph` | a character neither the PDF font nor a font it falls back to can draw (drawn as `?`) |
| `RemovedCharacter` | a private-use or control character every output drops |
| `ClippedContent` | content a PDF page cuts off at its bottom edge (a table body row taller than a page); the DOCX keeps it |
| `DocxLayoutSkipped` | a DOCX written without page layout, so Word breaks its pages alone and the page background is left out |

A message reads like `line 3: unsupported inline HTML kept as text: "<u>"`. With
`builder().strictMode(true)`, `render(...)` throws a `MarkdownDiagnosticsException` listing
every unsupported place and unavailable image at once, and each output refuses, before it
writes anything, the characters it would lose; PDF and page-image output also refuse content
a page would cut off.

`DocxLayoutSkipped` comes from DOCX output only: a document that cannot be laid out on pages
(a table header row taller than a page, which repeats on every page) makes the PDF fail, while the DOCX is written without page
layout, so a heading can end a page and a table row can split, and a dark theme's page colour
is lost. `diagnostics()` lists it once
that DOCX is written; strict mode refuses the DOCX instead.

This manual has none of them: it renders clean.

# Command line

The standalone `cli/` module wraps all of this for the shell:

```
gcmd README.md -t github-dark          # theme by name
gcmd docs/guide.md -o out/guide.pdf    # explicit output
gcmd docs/guide.md -o out/guide.docx   # Word DOCX (beta)
cat notes.md | gcmd - -o notes.pdf     # stdin
gcmd docs/guide.md --strict            # fail instead of writing a degraded file
```

After writing, `gcmd` prints each diagnostic as a `warning: ...` line on stderr and exits 0
(a DOCX gets no missing-glyph or cut-content warnings: it keeps those characters and the
whole of a tall table row).
With `--strict` it prints `error: strict mode: N problems` and the list, writes no file and
exits 1.

# Runnable examples

Each feature ships a runnable example under `examples/` --- see `examples/README.md`:
QuickStart, RenderMarkdownFile, ThemeGallery, CustomBlock, AlertsAndOutline,
InPdfNavigation, Toc, **BookToc**, Footer, PngExport, DocxExport, VectorEmoji, Emoji, FrontMatter.

# How this PDF was made

This manual is `assets/readme/manual.md`, rendered by `ManualTest` with exactly this
composer --- the self-referential proof that the pipeline works:

```java
MarkdownTheme base = DefaultMarkdownTheme.light();
MarkdownTheme manualTheme = MarkdownTheme.builder(base)
        .renderer(TocNode.class, new BookTocRenderer())           // page-numbered contents
        .tokens(base.tokens().withFooter(                          // muted ink, both themes
                FooterTokens.pageNumbers().withColor(base.tokens().colors().muted())))
        .imageResolver(new DefaultImageResolver(Path.of("assets", "readme")))
        .build();

MarkdownComposer.builder()
        .theme(manualTheme)
        .smartPunctuation(true)                                    // the dashes you saw
        .build()
        .renderFile(Path.of("assets", "readme", "manual.md"))
        .writePdf(Path.of("assets", "readme", "manual.pdf"));
```

A dark twin --- `manual-dark.pdf` --- is rendered from this **same source file** with
`DefaultMarkdownTheme.dark()`: swap one theme object, reskin the whole document. That is
the separation of content and appearance doing its job.

Both libraries are MIT-licensed. Happy composing. :tada:
