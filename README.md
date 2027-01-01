# graphcompose-markdown

**Turn Markdown into beautifully themed PDFs (and Word DOCX, beta) — parsed with [Flexmark](https://github.com/vsch/flexmark-java), laid out by the [GraphCompose](https://github.com/DemchaAV/GraphCompose) engine.**

[![Java 17+](https://img.shields.io/badge/Java-17%2B-blue.svg)](https://adoptium.net/)
[![License: MIT](https://img.shields.io/badge/License-MIT-green.svg)](LICENSE)

graphcompose-markdown parses Markdown with **Flexmark**, maps the parse tree onto an
**independent semantic model**, and renders that model through a swappable **theme**
into the **GraphCompose** document engine — which owns measurement, layout,
pagination and PDF output.

<table>
<tr>
<td align="center"><img src="assets/readme/sample-light.png" width="380" alt="Light theme sample"><br><sub><b>DefaultMarkdownTheme.light()</b></sub></td>
<td align="center"><img src="assets/readme/sample-dark.png" width="380" alt="Dark theme sample"><br><sub><b>DefaultMarkdownTheme.dark()</b></sub></td>
</tr>
</table>

This is **not** a plain Markdown-to-PDF converter. Three concerns stay separate:

- **Content** — your Markdown text.
- **Appearance** — a theme (colors, fonts, spacing, per-element styles, renderers).
- **Layout** — GraphCompose owns measurement, pagination and output.

The same Markdown can be reskinned into completely different documents without
touching its text.

```text
Markdown ──Flexmark──▶ Flexmark AST ──mapper──▶ Semantic model ──theme + renderers──▶ GraphCompose model ──engine──▶ PDF / DOCX (beta)
                                       (no Flexmark           (MarkdownNode tree)                      (layout + pagination)
                                        types downstream)
```

> Status: `0.5.0` released. The API may still change before `1.0.0`.

## Showcase

One Markdown document that uses **every** feature — and describes the library while doing
it — rendered straight to PDF. Open the source and the result:
**[`showcase.md`](assets/readme/showcase.md)** → **[`showcase.pdf`](assets/readme/showcase.pdf)**.

<table>
<tr>
<td align="center"><img src="assets/readme/showcase-p1.png" width="250" alt="Showcase — title block, alert, inline emoji, lists"></td>
<td align="center"><img src="assets/readme/showcase-p2.png" width="250" alt="Showcase — highlighted code, aligned table, colour-coded alerts"></td>
<td align="center"><img src="assets/readme/showcase-p4.png" width="250" alt="Showcase — an embedded image, a page rendered with the GitHub dark theme"></td>
</tr>
</table>

Front-matter title block, headings → PDF outline, inline formatting, autolinks, emoji,
nested & task lists, syntax-highlighted code, GFM tables, all five GitHub alerts,
blockquotes, footnotes, `:::` custom blocks and an embedded image — all in that one document.

## Why this library

- **Separation of content, appearance and layout.** Reskin a document by swapping a
  theme; the Markdown never changes.
- **Parser-decoupled semantic model.** Renderers operate on a sealed `MarkdownNode`
  tree, never on Flexmark types — so the parser stays swappable and you can build or
  transform the model by hand.
- **Three-layer theming.** Design tokens → component styles → node renderers. Override
  exactly what you need with `MarkdownTheme.builder(base)` and reuse everything else.
- **Composable renderer packs.** Ship and combine sets of renderers, override a single
  node type, or register a renderer for your own `:::` block type.
- **Built-in syntax highlighting** via a pluggable `SyntaxHighlighter` SPI (no extra
  dependency for the default).
- **Real PDF layout** — pagination, keep-together panels, GFM tables, vector list
  markers and footnotes, all from the GraphCompose engine.
- **No mandatory font artifact.** The default themes use the PDF base-14 fonts, enough for
  English; add the optional `graph-compose-fonts` and their PDF also draws Cyrillic, Greek,
  Arabic and symbols. Embedded fonts (Fira Sans, Lato, JetBrains Mono) are opt-in.
- **Nothing lost silently.** `Rendered.diagnostics()` lists what a document cannot keep
  as written, including a table body row taller than a page whose end the PDF cuts off;
  strict mode refuses such a document instead.
- **Multiple entry points.** Render a Markdown string, a pre-parsed Flexmark
  `Document`, or a hand-built semantic model.

## Install

Available on **Maven Central**:

```xml
<dependency>
    <groupId>io.github.demchaav</groupId>
    <artifactId>graph-compose-markdown</artifactId>
    <version>0.5.0</version>
</dependency>
```

Requires **Java 17+**. The GraphCompose engine (`io.github.demchaav:graph-compose`)
comes in transitively. To enable **DOCX (beta)** export, also add the optional backend, in
the engine version this library release uses (2.5.3 for 0.5.0):

```xml
<dependency>
    <groupId>io.github.demchaav</groupId>
    <artifactId>graph-compose-render-docx</artifactId>
    <version>2.5.3</version>
</dependency>
```

**Cyrillic, Greek, Arabic and symbols in the PDF:** add `io.github.demchaav:graph-compose-fonts`
— nothing else. The default theme, and every theme on the built-in fonts, then draws them
(`₴ ≤ ≥ ≠ → ←` too) in bundled fonts. It stays optional: English text needs no font artifact,
and a DOCX does not need it (Word chooses the font). The same artifact brings
`EmbeddedFontsTheme`, for one font family across the whole text and fonts embedded in the DOCX
([Rich fonts](#rich-fonts-optional)).

```xml
<dependency>
    <groupId>io.github.demchaav</groupId>
    <artifactId>graph-compose-fonts</artifactId>
    <version>1.1.0</version>
</dependency>
```

## Quickstart

```java
import io.github.demchaav.markdown.composer.MarkdownComposer;
import io.github.demchaav.markdown.theme.DefaultMarkdownTheme;
import java.nio.file.Path;

String md = """
        # Release notes

        GraphCompose **2.0** ships *themeable* Markdown rendering.

        - Headings, lists and `inline code`
        - Syntax-highlighted code blocks
        - [Links](https://github.com/DemchaAV/GraphCompose)

        > Themes decide how all of this looks.
        """;

MarkdownComposer composer = MarkdownComposer.create(DefaultMarkdownTheme.light());

composer.render(md).writePdf(Path.of("release-notes.pdf"));
// or: byte[] pdf = composer.render(md).toPdfBytes();
//     composer.render(md).writePdf(outputStream);

// Render a Markdown *file* directly — reads UTF-8 and resolves relative images
// (e.g. ![](diagram.png)) against the file's own folder:
composer.renderFile(Path.of("docs/guide.md")).writePdf(Path.of("guide.pdf"));
```

## Usage at a glance

One composer, four ways in, three output formats (PDF, PNG page images, and DOCX beta).
A composer is immutable and thread-safe — build it once and reuse it.

| Take this in | Call | Notes |
|---|---|---|
| A Markdown **string** | `composer.render(String)` | `null` is treated as empty |
| A Markdown **file** | `composer.renderFile(Path)` | reads UTF-8; resolves relative images (`![](pic.png)`) against the file's own folder; throws `IOException` |
| A parsed Flexmark **`Document`** | `composer.render(Document)` | bring your own parser/extensions; `:::` blocks are *not* extracted on this path |
| A hand-built **`MarkdownDocument`** | `composer.render(MarkdownDocument)` | the stable semantic-model hand-off point |

Each returns a `Rendered`, with PDF, PNG, and **DOCX (beta)** outputs (all throw `DocumentRenderingException` on a render failure; in strict mode, also `MarkdownDiagnosticsException`):

| Get this out | Call | Notes |
|---|---|---|
| Write a **PDF file** | `rendered.writePdf(Path)` | |
| Stream a **PDF** to an `OutputStream` | `rendered.writePdf(OutputStream)` | |
| In-memory **PDF `byte[]`** | `rendered.toPdfBytes()` | |
| **PNG page images** (thumbnails, previews) | `rendered.toImages(dpi)` / `toImage(pageIndex, dpi)` | |
| **DOCX (Word) — Beta** | `rendered.writeDocx(Path)` / `writeDocx(OutputStream)` / `toDocxBytes()` | `@Beta`; requires optional `io.github.demchaav:graph-compose-render-docx` on the runtime classpath |

```java
MarkdownComposer composer = MarkdownComposer.create(GitHubTheme.dark());
composer.renderFile(Path.of("doc.md")).writePdf(Path.of("doc.pdf"));     // file → PDF
composer.renderFile(Path.of("doc.md")).writeDocx(Path.of("doc.docx"));   // file → DOCX (beta)
byte[] bytes = composer.render("# Hello").toPdfBytes();                   // string → bytes
```

> **DOCX output is in beta.** To keep PDF-only installs lean (no Apache POI), the DOCX backend is an optional dependency — add `io.github.demchaav:graph-compose-render-docx` (matching your GraphCompose engine version) when using `writeDocx` / `toDocxBytes`. The standalone CLI fat-jar bundles it out of the box.

> **Known limits of the DOCX in Word.** The PDF has none of these:
> - underscores in code lines are not drawn, though the characters are in the file;
> - the lines of a quote, and of some list items that run onto the next page (one that cites a footnote, for example), stand closer together than in the PDF;
> - a long table inside a quote can leave an empty page where it is split.

Pick the look by passing a theme to `create(...)`: `DefaultMarkdownTheme.light()` / `.dark()`,
or a ready-made pack from `io.github.demchaav.markdown.theme.packs` — `GitHubTheme`,
`AcademicTheme`, `MinimalTheme`, `BusinessReportTheme`, and `EmbeddedFontsTheme` for one
embedded font family across the whole text ([Rich fonts](#rich-fonts-optional)). No Java at all? The
[`gcmd` CLI](#command-line-cli) renders a file straight from the shell.

Want **page numbers**? Footers are off by default; derive a theme with `FooterTokens`:

```java
MarkdownTheme t = DefaultMarkdownTheme.light();
MarkdownTheme numbered = MarkdownTheme.builder(t)
        .tokens(t.tokens().withFooter(FooterTokens.pageNumbers())) // centred "Page N of M"
        .build();
```

Prefer typographic output? `MarkdownComposer.builder().smartPunctuation(true)` turns
`--` / `---` / `...` and straight quotes into – — … and “curly” quotes (code stays
verbatim; off by default, matching GitHub).

## Command-line (CLI)

A standalone `cli/` module renders Markdown to PDF or DOCX (beta) from the shell — no Java code
required. Build the executable fat-jar (it bundles every dependency):

```bash
./mvnw -q -ntp install -DskipTests        # install the library to ~/.m2
./mvnw -f cli/pom.xml -q -ntp package     # -> cli/target/graph-compose-markdown-cli.jar
```

Then render:

```bash
# basic: writes README.pdf next to the input
java -jar cli/target/graph-compose-markdown-cli.jar README.md

# pick a theme, an output path, an image base dir and an emoji dir
java -jar cli/target/graph-compose-markdown-cli.jar docs/guide.md \
    -o build/guide.pdf -t github-dark -i docs/assets -e docs/emoji

# export to Word DOCX (beta) — inferred from .docx extension, or pass -f docx
java -jar cli/target/graph-compose-markdown-cli.jar docs/guide.md -o build/guide.docx

# read from stdin
cat notes.md | java -jar cli/target/graph-compose-markdown-cli.jar - -o notes.pdf
```

After writing, the CLI prints each problem it finds (see
[Diagnostics and strict mode](#diagnostics-and-strict-mode)) as a `warning: …` line on
stderr, at most 20, and exits 0 (a DOCX gets no missing-glyph or cut-content warnings: it keeps
those characters and the whole of a tall table row); stdout carries only the document. With `--strict` it prints
`error: strict mode: N problems` and the list instead, writes no output file, and exits 1.
The CLI draws no Arabic in PDF: it ships `graph-compose-fonts` 1.0.0, which has no Amiri, so
Arabic is drawn as `?` and warned about (see [Rich fonts](#rich-fonts-optional)).

| Option | Meaning |
|---|---|
| `INPUT` | Markdown file, or `-` for stdin |
| `-o, --output FILE` | Output file path, or `-` to write to stdout (default: input name with `.pdf`/`.docx`, or `out.pdf`/`out.docx` for stdin) |
| `-f, --format FORMAT` | Output format: `pdf` (default) or `docx` (**beta**); if omitted, inferred from `.docx` output extension |
| `-t, --theme NAME` | `light` (default), `dark`, `github-light`, `github-dark`, `academic`, `minimal`, `business` |
| `-i, --images DIR` | Base dir for relative image paths (default: the input file's dir) |
| `-e, --emoji DIR` | Dir of `<shortcode>.png` files to render `:shortcode:` inline; a file that is empty or not a picture is shown as if missing, reported, and refused by `--strict` |
| `--mono-jetbrains` | Render code in bundled JetBrains Mono |
| `--strict` | Fail on unsupported Markdown, unavailable images, characters the output would lose, content a PDF page would cut off at its bottom edge, or a DOCX that would be written without page layout; no output is written |
| `-h, --help` / `-V, --version` | Usage / version |

### Shortcut: the `gcmd` wrapper

The module ships launcher scripts that find the jar next to themselves, so you can
drop the `java -jar …` boilerplate:

```bash
cli/gcmd README.md -t github-dark        # Git Bash / WSL / macOS / Linux
cli\gcmd.cmd README.md -t github-dark     # Windows (cmd / PowerShell)
```

Put the `cli/` folder on your `PATH` (or symlink/copy the matching `gcmd` script into
a directory already on it) to call `gcmd` from anywhere. The wrappers print a build
hint if the jar hasn't been built yet.

The CLI module is standalone (outside the main build), so it never affects the
published library artifact.

## What renders today

Headings (h1–h6), paragraphs with inline **bold** / *italic* / ~~strikethrough~~ /
`inline code` (rendered on a rounded GitHub-style chip) / links (plus **bare-URL and `www.`
autolinking** and clickable **`[text](#heading)` internal links**), ordered & unordered
(nested) lists, **task lists**,
**syntax-highlighted** fenced code blocks, blockquotes, horizontal rules, images,
**GFM tables** (with per-column alignment), **footnotes** (clickable & bidirectional),
**GitHub-style alerts**
(`> [!NOTE]` / `[!TIP]` / `[!IMPORTANT]` / `[!WARNING]` / `[!CAUTION]`), **emoji
shortcodes** (`:rocket:`), **YAML front matter** (a `---` … `---` title block), and
`:::` custom blocks (e.g. callouts).

A few rules worth knowing:

- **Front matter.** A YAML block at the very start of the file, between a `---` line and a
  closing `---` (or `...`) line, whose first line other than blank and `#` comment lines is a
  `key: value` line and whose later lines, unless indented with spaces, are blank, comments,
  `key: value` lines, `-` items under a `key:` with no value, or a closing `]` or `}`, is
  front matter: `title`, `subtitle`, `author` and `date` are shown as a title block, other keys
  are ignored. Any other text that starts with `---` (a line of prose between the two `---`
  lines, for example) is read as Markdown, and nothing in it is hidden. A block such as `---` /
  `Note: text` / `---` is valid
  YAML and stays front matter, as on GitHub, even after blank lines, and so do
  `#` lines between two `---` lines (YAML comments); write `***` instead of the first `---` to
  get a horizontal rule there.
- **Line breaks.** A plain line break in the source (a soft break) is a space in the style of
  the text around it. Two trailing spaces, a trailing backslash or `<br>` (a hard break)
  start a new line in PDF and DOCX, in paragraphs, list items, quotes, headings, footnotes
  and table cells.
- **Tables.** Columns share the width by their content: short columns stay narrow, long text
  gets the room. A table's header row repeats on every page the table continues on, in PDF
  and DOCX; in DOCX a Markdown table is a native Word table (a long table inside a quote is
  written as one table per page piece, each starting with the header row). A body row taller
  than a page gets a page of its own: the PDF and page images cut what runs past the page's
  bottom edge, which `diagnostics()` reports as `ClippedContent` and strict mode refuses,
  while the DOCX lets the row break across pages and keeps all of it. A header row taller
  than a page cannot be laid out (see `DocxLayoutSkipped` below).
- **Images.** A block image is drawn at its own size (one pixel to one point) and only made
  smaller, to fit the width it stands in and the page. An image no output can show (a
  missing file, a remote address the resolver does not fetch, SVG, WebP, a damaged file)
  shows its alt text, or its source when the alt text is empty, and is reported (see
  below). In DOCX the alt text is the picture's description.
- **Lists in DOCX.** A Markdown list is a Word list: numbered lists keep their start, bulleted
  items take the text bullets `•` `◦` `▪` by depth where the PDF draws its own shapes, and task
  items keep their drawn box. Three kinds of list stay paragraphs with typed markers: a bulleted
  list that mixes task and plain items, a numbered list with task items, and a list one of whose
  items opens with a paragraph that is the first to cite a footnote.

Emoji shortcodes resolve in priority order: an **inline image** from a configured
`EmojiResolver` (the override seam — e.g. `ClasspathEmojiResolver` over your own
`<shortcode>.png` files); else a **crisp colour vector glyph** when the optional
[`graph-compose-emoji`](https://central.sonatype.com/artifact/io.github.demchaav/graph-compose-emoji)
artifact is on the classpath (the bundled Noto Emoji SVG set — emoji "just work",
no images to supply); else readable `:shortcode:` text in the surrounding style,
since PDF fonts carry no emoji glyphs. A resolver image that is empty or not a picture the
outputs can draw is shown as if the resolver lacked it, reported as an `UnavailableImage`
(`line 3: emoji image not shown: rocket (shown as the emoji or as :rocket: text)`), and
refused in strict mode. Opting in to the vector set is one dependency:

```xml
<dependency>
    <groupId>io.github.demchaav</groupId>
    <artifactId>graph-compose-emoji</artifactId>
    <version>1.0.0</version>
</dependency>
```

With the same artifact, Unicode emoji typed in the text (`🚀 ✅ ⚠️`) are drawn as its vector
glyphs in PDF and page images; a DOCX keeps them as text, which Word draws in its own font.
An emoji the set does not hold (skin tones, keycaps, flags) stays text and is reported.

**Geometric emoji**
typed literally — coloured circles `🔴🟢🟡`, squares `🟥🟩`, `🔺`, diamonds `🔶🔷` and
stars `⭐` — render as **native vector shapes** in their own colour (no font, no image),
instead of a missing-glyph `?`.

Headings also become a **navigable PDF outline** — the viewer's bookmark/outline pane
mirrors the document's heading tree and **opens automatically** when the document has
headings (opt out via `MarkdownComposer.builder().openOutline(false)`) — and each
declares a **GitHub-style anchor** (GitHub's rule: `Install & Run` → `install--run`), so
`[text](#heading)` links jump straight to it as native PDF go-to actions (footnote markers
jump to their note, and each note jumps back to the top of the paragraph, heading, list item or
table cell that cites it). A standalone **`[TOC]`** (or `[[_TOC_]]`) line
expands into an **auto-generated, clickable table of contents** — one link per heading,
nested by level — that you can drop anywhere, including above the headings it lists. Prefer
a print-style contents page? Swap in the **book TOC** — dot leaders and **live page
numbers**, resolved from the laid-out document:

```java
MarkdownTheme book = MarkdownTheme.builder(DefaultMarkdownTheme.light())
        .renderer(TocNode.class, new BookTocRenderer("Contents"))
        .build();
```

## Diagnostics and strict mode

Content the library does not model (raw HTML, `$...$` formulas, Mermaid diagrams) is
**shown as its source rather than silently dropped**, and an image no output can show is
replaced by its alt text. A footnote definition nothing cites, or a later definition of a
label already defined, is left out, as on GitHub. `Rendered.diagnostics()` lists every such place, together with
the characters an output would lose (a character neither the PDF font nor a font it falls
back to has a glyph for, drawn as `?`; a private-use or control character, dropped):

```java
MarkdownComposer.Rendered rendered = composer.render(md);
for (MarkdownDiagnostic problem : rendered.diagnostics()) {
    System.err.println(problem.message());   // e.g. line 3: unsupported inline HTML kept as text: "<u>"
}
rendered.writePdf(Path.of("doc.pdf"));
```

The six kinds, in `io.github.demchaav.markdown.diagnostics`, are `UnsupportedContent`,
`UnavailableImage`, `MissingGlyph`, `RemovedCharacter`, `ClippedContent` and
`DocxLayoutSkipped`. The hierarchy is sealed but may grow, so keep a `default` branch in a
`switch` over it.

`ClippedContent` is content a PDF page cuts off at its bottom edge: a table body row taller
than a page gets a page of its own, and what does not fit there is not drawn, in the PDF and
the page images. It names the page, the row's source line where it is known, and the first
words of the text that is cut. The DOCX keeps the whole row, so, like `MissingGlyph`, it
concerns only the PDF and page images: `diagnostics()` lists it whatever you write, and DOCX
output is not refused for it. `diagnostics()` reads the page layout for it, so its first call
lays the document out once; a PDF written afterwards lays it out again for itself, once.

`DocxLayoutSkipped` comes from DOCX output alone. When a document cannot be laid out on
pages (say, a table header row taller than a page: the header repeats on every page the
table continues on), PDF output fails, but the DOCX is still
written, without page layout: Word then breaks the pages itself, so a heading can end a
page and a table row can split, and what only the layout carries is left out (the page
background, so a dark theme's light text stands on a white page, and the measured line
heights and column widths). `diagnostics()` lists it after that DOCX is written. Its
reason is GraphCompose's own text and may change between versions.

For pipelines that must fail loudly, `MarkdownComposer.builder().strictMode(true)` refuses
the document instead: `render(...)` throws `MarkdownDiagnosticsException` listing every
unsupported place and unavailable image, and each output refuses, before writing anything,
the characters it would lose; PDF and page-image output also refuse content a page would
cut off, and DOCX output a document it would write without page layout. The exception
extends `UnsupportedMarkdownException`, so existing `catch` blocks keep working. The default
`DefaultImageResolver` does not fetch remote addresses, so an `https://` image (a README
badge, say) is reported, and refused in strict mode, unless you plug in a resolver that
fetches it.

## Architecture

```text
MarkdownComposer.render(String)
   │  Flexmark parser (+ GFM tables, task lists, strikethrough, footnotes;
   │                    emoji, YAML front matter), then bare-address
   │                    autolinking (autolink-java)
   ▼
Flexmark AST
   │  FlexmarkAstMapper  — the boundary: nothing downstream imports Flexmark
   ▼
MarkdownDocument  (sealed MarkdownNode tree: HeadingNode, ParagraphNode, ListNode,
   │               CodeBlockNode, QuoteNode, TableNode, CustomBlockNode, …)
   │  RendererRegistry  — one NodeRenderer per node type, from the theme
   ▼
GraphCompose document model  (sections, paragraphs, RichText, tables, panels)
   │  GraphCompose engine
   ▼
Layout + pagination → PDF / DOCX (beta)
```

The semantic model is the stable hand-off point: the parser is swappable, renderers
never see Flexmark, and you can construct or transform the model directly. See
**[docs/architecture.md](docs/architecture.md)** for the full picture.

## Theming

A `MarkdownTheme` is built from three layers, so you change exactly as much as you
need and reuse everything else:

1. **Design tokens** (`MarkdownTokens`) — cosmetic values: colors, fonts, sizes,
   spacing, borders, corner radii, page geometry, syntax-highlight colors.
2. **Component styles** (`MarkdownStyles`) — per-element styles (`CodeBlockStyle`,
   `ListStyle`, `QuoteStyle`, `CalloutStyle`, …) derived from tokens; headings use an
   `InlineStyle` via `headingInline(level)`.
3. **Node renderers** (`NodeRenderer`) — the behaviour that turns each semantic node
   into GraphCompose builders, bound to node types in a `RendererRegistry`.

```java
MarkdownTheme base = DefaultMarkdownTheme.light();

MarkdownTheme custom = MarkdownTheme.builder(base)
        // layer 1 — reskin a cosmetic token
        .tokens(base.tokens().withColors(
                base.tokens().colors().withCodeBackground(DocumentColor.rgb(246, 248, 250))))
        // layer 3 — swap one renderer, reuse every other component
        .renderer(CodeBlockNode.class, new LabeledCodeBlockRenderer())
        .build();
```

### Ready-made theme packs

Beyond `DefaultMarkdownTheme.light()` / `.dark()`, the
`io.github.demchaav.markdown.theme.packs` package ships drop-in themes — the same
Markdown, reskinned:

<table>
<tr>
<td align="center"><img src="assets/readme/theme-github-light.png" width="200" alt="GitHub light"><br><sub><code>GitHubTheme.light()</code></sub></td>
<td align="center"><img src="assets/readme/theme-github-dark.png" width="200" alt="GitHub dark"><br><sub><code>GitHubTheme.dark()</code></sub></td>
<td align="center"><img src="assets/readme/theme-academic.png" width="200" alt="Academic"><br><sub><code>AcademicTheme.light()</code></sub></td>
</tr>
<tr>
<td align="center"><img src="assets/readme/theme-minimal.png" width="200" alt="Minimal"><br><sub><code>MinimalTheme.light()</code></sub></td>
<td align="center"><img src="assets/readme/theme-business-report.png" width="200" alt="Business report"><br><sub><code>BusinessReportTheme.light()</code></sub></td>
<td align="center"><img src="assets/readme/theme-default-light.png" width="200" alt="Default light"><br><sub><code>DefaultMarkdownTheme.light()</code></sub></td>
</tr>
</table>

```java
MarkdownComposer.create(GitHubTheme.dark()).render(md).writePdf(path);
```

The same package also has `EmbeddedFontsTheme.light()` / `.dark()`, the default theme in
embedded Fira Sans and JetBrains Mono across the whole text (needs `graph-compose-fonts`, see
[Rich fonts](#rich-fonts-optional)). With that artifact the themes above draw Cyrillic, Greek,
Arabic and symbols in PDF as well; without it they draw them as `?`.

Full theming guide: **[docs/theming.md](docs/theming.md)**.

## Custom renderers — change *how* Markdown renders

A `NodeRenderer` is a single method that turns one semantic node into GraphCompose
builders, reading all styling from the `RenderContext`:

```java
NodeRenderer<CodeBlockNode> labeled = (node, host, ctx) -> {
    // emit GraphCompose builders into `host`; read styling from `ctx`
    host.addParagraph(p -> p.text(node.language().toUpperCase()));
    // ...render the code body using ctx.styles(), ctx.highlighter(), …
};
```

Bundle renderers into a **pack**, override a single node type, or register a renderer
for your own `:::` block — reusing everything else:

```java
MarkdownTheme theme = MarkdownTheme.builder(DefaultMarkdownTheme.light())
        .pack(new MyAlertsPack())                   // bundle renderers from another source
        .renderer(CodeBlockNode.class, labeled)     // override one node renderer
        .customBlock("chart", new ChartRenderer())  // render your own ::: block type
        .build();
```

A `:::chart … :::` block routes to the renderer registered for `"chart"`; any
unrecognised `:::` type falls back to the callout style. Step-by-step guide (with a
full custom `RendererPack`): **[docs/custom-renderers.md](docs/custom-renderers.md)**.

### Syntax highlighting

Code highlighting uses a pluggable `SyntaxHighlighter` SPI. The built-in
`RegexSyntaxHighlighter` covers ~15 common languages with no extra dependency; plug a
grammar-based highlighter via `MarkdownTheme.builder().highlighter(...)`. Colors come
from the theme's `SyntaxColors` token group (light/dark palettes).

### Rich fonts (optional)

The default themes use the PDF **base-14** fonts (Helvetica / Times / Courier), which have
no Cyrillic, Greek or symbols such as `≤ ≥ ≠ → ←`. Without a font artifact the PDF draws those
as `?` and `diagnostics()` reports each as a `MissingGlyph`. Add the optional bundled-fonts
artifact and the same themes draw them in PDF: a character Helvetica lacks in Fira Sans, one
Times lacks in Tinos, one Courier lacks in Cousine, and Arabic in Amiri, in the same bold or
italic face. A document the base-14 fonts draw in full is written as before, and no bundled
font is embedded for it. The artifact also brings the embedded-font themes below:

```xml
<dependency>
    <groupId>io.github.demchaav</groupId>
    <artifactId>graph-compose-fonts</artifactId>
    <version>1.1.0</version>
</dependency>
```

With it on the classpath, pick one of:

```java
// the default theme in Fira Sans (text, headings) and JetBrains Mono (code)
MarkdownTheme embedded = EmbeddedFontsTheme.light();          // or .dark()

// any theme with only its code in JetBrains Mono
MarkdownTheme monoCode = BundledFonts.jetBrainsMonoCode(DefaultMarkdownTheme.light());

// or name a bundled family in your own tokens: FIRA_SANS, LATO, MONO_JETBRAINS
MarkdownTheme base = DefaultMarkdownTheme.light();
MarkdownTokens t = base.tokens();
MarkdownTheme lato = MarkdownTheme.builder(base)
        .tokens(t.withTypography(t.typography()
                .withBodyFamily(FontFamily.LATO)
                .withHeadingFamily(FontFamily.LATO)))
        .build();
```

<p align="center"><img src="assets/readme/sample-jetbrains.png" width="420" alt="Code rendered in JetBrains Mono"></p>

`EmbeddedFontsTheme` is the choice when the whole text should be in one font family, Fira
Sans with JetBrains Mono for code, rather than base-14 with bundled fonts behind it, and when
the DOCX should carry its fonts: it embeds the faces it uses, so it looks the same without Word
choosing a font. It has a cost: these fonts have a taller line than
Helvetica and Courier (a body line about a fifth taller, a code line about three fifths),
so a document takes more pages, and a DOCX grows by about 1.1 MB. Arabic is drawn in Amiri,
from the same artifact, through GraphCompose's font fallback chain (a DOCX that uses it grows by
about 0.2 MB more), and a paragraph, heading or table cell that opens with it runs right to
left. The base-14 themes draw Arabic in Amiri too, but code set in JetBrains Mono by
`BundledFonts.jetBrainsMonoCode`, and text in a bundled family that your tokens name, have no
fallback (unless the theme registers that family with one, as `EmbeddedFontsTheme` does) and
still draw it as `?` and report it.

Limits, with the artifact:
- no bundled font draws Japanese: it is still drawn as `?` and reported (to draw it, use
  `EmbeddedFontsTheme` with a font of your own, as
  [docs/font-research.md](docs/font-research.md#adding-your-own-font-for-japanese) shows); a character no font draws is drawn as `?` and reported;
- the repeating footer gets no fallback: a character its base-14 font lacks is `?` there, and
  reported;
- a line that holds a bundled font takes its line height (in the default theme a line with
  Cyrillic is about 3 pt taller, one with Arabic about 9 pt), so a page can break earlier;
- the [`gcmd` CLI](#command-line-cli) ships `graph-compose-fonts` 1.0.0, which has no Amiri: it
  draws Cyrillic and symbols but not Arabic, which it warns about;
- the fallback does not reach a DOCX: Word chooses the font for a character the theme's font
  lacks.

A theme that registers a family named Helvetica, Times-Roman or Courier itself keeps its own.

The dependency is declared `optional`, so it only ships if you ask for it. Without it,
`EmbeddedFontsTheme`, `BundledFonts.jetBrainsMonoCode` and any `TypographyTokens` that
name a bundled family throw an `IllegalStateException` naming
`io.github.demchaav:graph-compose-fonts`, before anything is rendered.

## Bring your own AST

Already have a Flexmark tree (parsed with your own parser and extensions), or build
the semantic model yourself? Render either directly — no string round-trip, no file:

```java
// a com.vladsch.flexmark.util.ast.Document you already parsed
composer.render(flexmarkDocument).toPdfBytes();

// or a hand-built / transformed MarkdownDocument semantic model
composer.render(markdownDocument).writePdf(out);
```

(The `:::` custom-block extraction is a text-level pre-pass, so it only runs for the
`render(String)` entry point.)

## Examples

Runnable examples live in [`examples/`](examples/) — render an inline string,
**read a Markdown file and write a PDF**, render the same content through every theme,
or wire a custom `:::` block renderer. Build the library once, then run one:

```bash
./mvnw -B -ntp -DskipTests install        # install the library into your local Maven repo
cd examples && ../mvnw exec:java \
  -Dexec.mainClass=io.github.demchaav.markdown.examples.RenderMarkdownFileExample \
  -Dexec.args="../README.md README.pdf"
```

See [examples/README.md](examples/README.md) for the full list.

## Documentation

- **[User manual](assets/readme/manual.md)** → **[manual.pdf](assets/readme/manual.pdf)**
  / **[manual-dark.pdf](assets/readme/manual-dark.pdf)** (same source, dark theme) — the
  full guide, written in Markdown and rendered to PDF *by the library itself*: book-style
  contents with live page numbers, "Page N of M" footer, vector emoji, smart punctuation —
  every feature it documents is demonstrated on its own pages.
- **[Architecture](docs/architecture.md)** — the pipeline, the semantic model, and why
  the parser is decoupled.
- **[Theming](docs/theming.md)** — tokens, component styles, deriving themes, packs,
  syntax colors, rich fonts.
- **[Custom renderers](docs/custom-renderers.md)** — write a `NodeRenderer`, a
  `RendererPack`, and custom `:::` block types.
- **[Changelog](CHANGELOG.md)** — release notes.

## Building from source

```bash
./mvnw -B -ntp clean verify          # compile + run the full test suite
./mvnw -B -ntp clean verify javadoc:javadoc   # + Javadoc gate
```

See **[CONTRIBUTING.md](CONTRIBUTING.md)** for the branch workflow and commit style.

## License

[MIT](LICENSE) © Artem Demchyshyn
