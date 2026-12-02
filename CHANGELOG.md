# Changelog

All notable changes to **graph-compose-markdown** are documented here.
The format is loosely based on [Keep a Changelog](https://keepachangelog.com/),
and the project follows [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added
- **`Rendered.diagnostics()` reports what a document cannot keep as written.** A new package,
  `io.github.demchaav.markdown.diagnostics`, holds the sealed `MarkdownDiagnostic` (`message()`,
  `line()`) and its three records; the list gives the unsupported places first, in document order
  (footnotes last), then the lost characters:
  - `UnsupportedContent(kind, raw, line)` for every raw HTML block, inline HTML tag, formula
    (`$...$`, `$$...$$`) and Mermaid diagram the outputs show as source, with its source line
    (`render(MarkdownDocument)` gives no lines). `UnsupportedKind` is `HTML_BLOCK`, `HTML_INLINE`,
    `FORMULA` or `MERMAID`; other unmodelled syntax in a Flexmark tree passed to
    `render(Document)` with extra extensions is reported as one of the two HTML kinds. Formulas
    follow Pandoc's dollar-math rule, so `$250.00`, `$5 and $10`, an escaped `\$` and dollars in
    code are not formulas, while prose such as `$HOME/$USER` is (escape the dollar or put the text
    in code to keep it plain).
  - `MissingGlyph(codePoint, font, occurrences, excerpt)` for a character the PDF font has no
    glyph for, which PDF and page-image output draw as `?`. DOCX keeps these characters.
  - `RemovedCharacter(codePoint, occurrences, excerpt)` for a private-use, unassigned or
    lone-surrogate code point, or a control character other than a line break (a tab outside a
    code block, say), which PDF and DOCX both drop. Invisible format characters (soft hyphen,
    zero-width space, joiners, direction marks) are dropped too and not reported.

  The character check reads the built document, needs no layout and logs nothing, so it reports
  the same on every render in the same JVM whatever the SLF4J binding. It runs once (on the first
  `diagnostics()` call, the first PDF or page-image output, or in strict mode the first DOCX
  output) and is kept; PDF and page-image output now always run it. Not seen: text a custom
  renderer draws in a chart or barcode node, the markers of the engine's own list node (the
  library's lists are checked), row and column styles of a plain-text table cell (only a custom
  renderer makes one), and a paragraph's bullet prefix and a page reference's placeholder text
  (the library sets neither). Plain-text paragraphs (front matter,
  image alt text, raw source, book TOC entries) are checked in their own style, so a
  `MissingGlyph` there may name the regular face. `occurrences` counts the text before layout:
  footer text once, though every page repeats it, and an Arabic lam-alef pair, drawn as one `?`,
  as two. A font the check cannot open, or an unknown family, is skipped; PDF and page-image
  output then fail with the engine's own error. Raw HTML inside image alt text or an undefined
  `[...]` reference is shown as text but, as before, not reported. With `:::` blocks a formula
  next to a fence can be missed, or reported where none is shown.
- **`MarkdownDiagnosticsException`** (in the same package) extends `UnsupportedMarkdownException`,
  so existing `catch` blocks keep working, and adds `diagnostics()` with every problem found. Its
  message is `strict mode: N problems` (`1 problem` for one) followed by one line per problem
  (at most 20, then `… and K more`), for example
  `line 3: unsupported inline HTML kept as text: "<u>"`.
- **`RenderContext.availableWidth()` and `RenderContext.withAvailableWidth(double)`** carry the
  width left for the block being rendered, so a custom container renderer can pass its inner width
  to its children (see `docs/custom-renderers.md`). The width starts at the theme's content width,
  so top-level blocks and renderers written for 0.5.0 behave as before; `withTextColor` keeps the
  width, a negative width is kept as zero and a non-finite one is rejected.
- **CLI warnings.** After writing, `gcmd` prints each problem as a `warning: …` line on stderr
  (at most 20, then `… and K more`) and exits 0; unsupported places carry their line
  (`warning: line N: …`). A DOCX gets no missing-glyph warnings. stdout carries only the document.

### Changed
- **Strict mode lists every problem at once, and refuses more.** `render(...)` now throws
  `MarkdownDiagnosticsException` listing every raw HTML, formula and Mermaid place instead of
  stopping at the first raw HTML; formulas and Mermaid diagrams, which passed before, are refused
  too. Characters an output would lose are refused by that output, before its first byte is
  written (no file is created): `toPdfBytes`, both `writePdf`, `toImages` and `toImage` for
  missing glyphs and removed characters, `toDocxBytes` and both `writeDocx` for removed characters
  only. Because `render` refuses first, a document with both problems reports only its
  unsupported places; the outputs refuse the lost characters once those places are fixed.
- **CLI `--strict`** prints `error: strict mode: N problems` and the list on stderr (at most 20,
  then `… and K more`), writes no output file and nothing to stdout, and exits 1. Unsupported
  Markdown used to be reported as `error: failed to render: strict mode: …` with the first place
  only.
- **Bulleted and task item text starts slightly further left (1.66 pt)**, because the gap after
  the bullet or checkbox is now the same as after a number (see Fixed). Numbered items do not move.

### Fixed
- **Tables and thematic breaks inside list items, blockquotes, GitHub alerts and `:::` blocks fit
  their container.** They were sized to the page's content width: the PDF render failed, and in
  DOCX the table ran past the right margin and the document was written without layout, so
  headings lost `keepNext` and table rows `cantSplit`. Now each container hands its children the
  width left inside it; top-level tables keep exactly their width. Images already fitted and are
  unchanged.
- **Tables with columns narrower than the cell padding render.** A table whose columns are
  narrower than the cell's left and right padding (in a deeply nested container, or with very many
  columns at the top level) failed; now only then does the side padding narrow, down to zero, and
  every cell is kept. Tables whose columns hold the padding are unchanged. A container that leaves
  no more than 2 pt fails with `No room for a table of N columns: the container leaves X pt`.
- **Bulleted, numbered and task lists share their item spacing.** The gap after a bullet or a
  checkbox took the engine's larger default font, so those items stood further apart than numbered
  ones, tight and loose alike, in PDF and DOCX. Still open: in DOCX a task list inside a blockquote
  is about 1 pt taller per item than a numbered one (equal in PDF); and list text alignment — a
  following paragraph, code block, quote or table in a list item still starts under the marker,
  not under the item text, which needs a rendering-engine change.

## v0.5.0 — 2026-11-30

Minor release: migrates the underlying layout engine to **GraphCompose `2.5.3`**, adds **beta
Word (DOCX) export** across the library, CLI, and examples, and brings GraphCompose 2.4's
copyable vector emoji (`/ActualText` in PDF, `descr` alt text in DOCX).

### Added
- **Beta DOCX output — `Rendered.toDocxBytes()`, `writeDocx(Path)`, `writeDocx(OutputStream)`.**
  Annotated with GraphCompose's `@Beta` (`com.demcha.compose.document.api.Beta`) and backed by
  the GraphCompose 2.5.3 semantic DOCX backend (`io.github.demchaav:graph-compose-render-docx`).
  Declared `<optional>true</optional>` in the library POM (mirroring `graph-compose-fonts` and
  `graph-compose-emoji`) so PDF-only consumers never pull Apache POI; consumers wanting DOCX add
  `graph-compose-render-docx` to their runtime classpath.
- **CLI DOCX support (`-f, --format docx` / `.docx` output auto-detection).** The standalone
  `cli/` fat-jar bundles `graph-compose-render-docx` (plus `log4j-to-slf4j` to keep stderr clean)
  so `gcmd doc.md -o doc.docx` and `gcmd doc.md -f docx` work out of the box (marked beta in
  help text and status output). Added `DocxExportExample` in `examples/`.

### Fixed
- **Bold and italic styles now use the base font family + `DocumentTextDecoration` across all
  renderers.** GraphCompose 2.5+ normalises base-14 face aliases (`HELVETICA_BOLD`,
  `HELVETICA_OBLIQUE`, …) to the base family (logging a `WARN`) and selects bold/italic faces
  from `DocumentTextDecoration` in both PDF and semantic backends (DOCX). Updated
  `InlineRenderer`, `FrontMatterRenderer`, `AlertRenderer`, `ImageRenderer`, `BookTocRenderer`,
  and `FootnotesRenderer` to pass the base family font with `DocumentTextDecoration.BOLD` /
  `ITALIC` / `BOLD_ITALIC`, and preserved bold/italic/strikethrough on non-underlined links
  (`ShapeTokens.underlineLinks = false`).
- **PDF-only viewer preferences are no longer applied to DOCX exports.** `Rendered` now only
  sets `DocumentViewerPreferences.openOutline()` on PDF/image sessions, avoiding a `DROPPED`
  `"viewer preferences"` entry in `DocxExportReport`.
- **Missing DOCX backend wraps `MissingBackendException` in `DocumentRenderingException`.**
  `Rendered.toDocxBytes()`, `writeDocx(Path)`, and `writeDocx(OutputStream)` honour the
  single-exception contract of `Rendered` (keeping `MissingBackendException` as cause) and
  fail fast with `NullPointerException` on null paths/streams.

### Build
- **GraphCompose engine bumped 2.1.1 → 2.5.3.** Picks up the mature semantic DOCX backend and
  `@Beta` `DocumentSession.toDocxBytes()` / `writeDocx(OutputStream)` / `buildDocx(Path)` API,
  plus GraphCompose 2.4's copyable vector emoji (`EmojiLibrary` tags `SvgIcon.text()` with the
  Unicode emoji sequence so `:rocket:` copies as `🚀` via PDF `/ActualText` and carries `descr="🚀"`
  alt text in DOCX).
- **CI `version-lockstep` now guards `<graphcompose.version>`** across the root, `cli/`, and
  `examples/` POMs, and `cli/pom.xml` sets `Multi-Release: true`, strips `**/module-info.class`,
  and aligns `slf4j-nop` to `2.0.20`.

## v0.4.0 — 2026-08-05

Minor release: headings stop being stranded at the bottom of a page, and the PDF backend
finally draws the link underlines and strikethrough every theme was already asking for.
Both come from moving to the GraphCompose 2.x engine line (2.1.1). The only public-API
change is an added `PageTokens` component, which keeps a constructor overload, so existing
theme code compiles unchanged.

### Upgrading — expect your documents to repaginate

Both fixes are on by default, and the heading one moves content. Any document where a heading
sat at the bottom of a page now has that heading — and everything after it — one position
further down. This is not a rare shape: rendering this repository's own six-page manual, two
headings were stranded (`Ways in, ways out` and `Tables`), and fixing them redrew four of the
six pages by 22–39 % of their pixels. The page *count* did not change there, but it can.

If you compare rendered PDFs against committed baselines, regenerate them with this release.
To keep the old flow, build `PageTokens` with the fourth argument `false`; to keep links
un-underlined, set `ShapeTokens.underlineLinks` to `false`.

### Public API
- **A heading is no longer stranded at the bottom of a page, apart from the content it
  introduces.** `HeadingRenderer` now wraps its paragraph in a one-child section marked
  `SectionBuilder.keepWithNext()` (the engine's opt-in orphan rule, new in GraphCompose
  2.1.0), so a heading that fits at a page bottom but whose body's first line does not
  moves down to join it. The flag has to sit on a section because it is a node-level
  pagination property and a paragraph cannot carry one; the bookmark and the anchor stay
  on the paragraph, so outline entries and `#slug` link destinations resolve to the
  heading's own position exactly as before. Documents with no orphan render unchanged.
- **`PageTokens` gains `keepHeadingWithNext`** (default `true`), so a theme can restore the
  plain flow. The previous three-argument constructor is kept as an overload that defaults
  the flag on, so existing theme code compiles and behaves identically apart from the fix.

  This covers every block kind, including the five this library marks `keepTogether()` — a
  code block, a blockquote, a GitHub alert, a custom callout and an unsupported-block panel.
  Those needed the engine fix that shipped in GraphCompose 2.1.1: on 2.1.0 the lookahead
  measured the first *line* of the following block, but a keep-together block has no line to
  break after — it relocates entire — so the heading was left behind. Rendering
  `samples/kitchen-sink.md` from the `gp-markdown-view` viewer, the one orphan across all its
  samples (`## Blockquote`) survives the wrapping alone and disappears on 2.1.1.

### Build
- **GraphCompose engine bumped 2.0.0 → 2.1.1.** Brings `SectionBuilder.keepWithNext()` (used
  above), the 2.1.1 fix that lets its lookahead see `keepTogether()` — without which the
  heading rule misses every panel-shaped block this library builds — and two rendering fixes
  this library benefits from with no source change: the PDF
  backend now actually draws `UNDERLINE` and `STRIKETHROUGH`, so the link underlines every theme
  already asks for through `ShapeTokens.underlineLinks` and `~~strikethrough~~` stop rendering as
  plain text, and `DocumentColor.rgba` alpha is honoured on text, lines, borders and table fills.
  Metrics are unchanged — the marks are painted at measured positions — so nothing reflows.
  PDFBox moves 3.0.7 → 3.0.8 transitively. 193 library tests pass on 2.1.1.
- **GraphCompose engine bumped 1.9.1 → 2.0.0.** The 2.0 release splits the monolithic engine
  into per-concern modules, but `io.github.demchaav:graph-compose` stays the drop-in default —
  it is now a thin aggregator over `graph-compose-core` + `graph-compose-render-pdf`, so this
  library keeps rendering PDF with **no dependency change and no change to `MarkdownComposer`
  or any public type**. The optional `graph-compose-fonts` / `graph-compose-emoji` add-ons keep
  their own version lines and are unchanged. The only source touched was a test: 2.0 removed the
  deprecated `linkOptions()` read-accessor on the engine's inline runs, so `InlineRendererTest`
  now reads the surrounding link through `linkTarget()` / `ExternalLinkTarget.options().uri()`
  (the value it asserts is unchanged). 188 library tests + the CLI suite pass on 2.0.0.
- **GraphCompose engine bumped 1.9.0 → 1.9.1.** Long inline-code tokens with no spaces
  (package coordinates, fully-qualified class names, URLs) now break *within* their table
  cell or paragraph — at `.` `:` `/` `-` seams, char-splitting only as a last resort — instead
  of overflowing the neighbouring column or the right page margin; `auto()` engine table
  columns also grow to fit composed cell content. No public API change. (Also shipped as the
  `0.3.1` patch on the 0.3.x line.)

## v0.3.1 — 2026-07-06

Patch release: picks up the GraphCompose 1.9.1 engine, which stops long inline-code from
overflowing its column.

### Fixed
- **Long inline-code no longer overflows its column.** A backtick span with no spaces — a
  package coordinate, fully-qualified class name or URL like
  `org.junit.jupiter:junit-jupiter:5.10.2` — used to draw straight past its table-cell or
  paragraph edge, over the neighbouring column (or off the right page margin). It now breaks
  *within* its column — at `.` `:` `/` `-` seams, char-splitting only when a segment is still
  too wide — while keeping the rounded code-chip fill on every wrapped fragment. Fixed in the
  GraphCompose engine (1.9.1) and picked up here; inline code that already fits is unchanged.

### Build
- **GraphCompose engine bumped 1.9.0 → 1.9.1.** Carries the inline-code column-containment
  fix above; `auto()` engine table columns also now grow to fit composed cell content instead
  of collapsing. No public API change in this library.

## v0.3.0 — 2026-07-04

### Build
- **CI guards the version lockstep of the detached modules.** A new fail-fast job asserts
  that `cli/pom.xml` and `examples/pom.xml` (`gcmd.version` and their own `<version>`) equal the
  root project version. At the v0.2.0 release these literals drifted and broke the tagged
  commit's detached-module build; a release-prep commit can no longer tag with the drift.

### Fixed
- **Tables are pinned to GitHub-Flavored-Markdown parity — no more silent content loss.** The
  Flexmark tables extension ran with its permissive defaults (column spans, multiple header rows,
  trailing `[caption]` lines), all of which the mapper dropped without a trace: a `[caption]` after
  a table vanished, and a header-less table mapped to nothing — its whole body disappeared, invisible
  even to strict mode. Tables now parse as GFM (`COLUMN_SPANS=false`, one header row,
  `WITH_CAPTION=false`, append/discard ragged columns), and a header-less table surfaces its source
  as unsupported content (rejected in strict mode, shown verbatim otherwise) rather than being swallowed.
- **List-item continuation blocks keep the item's indent.** A second paragraph, code block or quote
  inside a list item bypassed the marker paragraph's margin and rendered flush against the page margin
  — left of its own bullet. Continuation blocks now carry the item's left indent (nested lists, which
  compute their own indent, are unchanged).
- **Undefined footnote references render as their literal source.** A `[^label]` with no matching
  definition was still assigned a number, leaving a dangling superscript and a gap in the footnote run.
  It now renders as literal text (the CommonMark behaviour), mirroring how undefined link references are
  already handled; defined footnotes number and back-link exactly as before.
- **Heading anchors are always document-unique.** The GitHub-style de-duplicator could hand out the
  same `-N` slug twice when a later heading's own text slugified to an already-generated anchor (e.g.
  headings `Foo`, `Foo`, `Foo 1`); it now bumps past any taken slug so every heading keeps a unique
  anchor that `[TOC]` and `[text](#slug)` links resolve to.
- **Built-in dark themes ship a dark-tuned alert palette.** `DefaultMarkdownTheme.dark()` and
  `GitHubTheme.dark()` inherited the light amber/blue alert accents, which fell below a readable
  contrast on the near-black surface. A new `AlertColors.defaultDark()` (mirroring
  `SyntaxColors.defaultDark()`) gives GitHub-dark-mode accents; both dark themes now use it.
- **Locale-independent lowercasing.** Custom-block type dispatch, `:::` callout variants, image-URL
  scheme checks and inline-HTML detection used `String.toLowerCase()` without a locale, so under a
  Turkish locale `:::INFO` lowercased to `ınfo` and missed its handler. All now use `Locale.ROOT`.
- **CLI `--version` tracks the module version.** It hard-coded `0.2.0-SNAPSHOT` and had already drifted
  stale at the v0.2.0 tag; it now reads the Maven-filtered module version, so it can never diverge from
  the pom the version-lockstep guard already enforces.
- **Footnotes cited from table cells are bidirectional too.** Cell paragraphs bypass the
  paragraph renderer, so a footnote first cited inside a table cell had a forward link but a
  dead back-link; the `fnref-N` back-anchor is now placed on the citing cell as well (list items
  were covered in 0.2.0). A footnote cited only inside a *heading* still keeps just its forward
  link — a heading's single anchor slot already carries its navigation slug.

### Changed
- **The custom-renderer seam is now truly open for headings and the table of contents.** The docs
  advertise swapping the renderer for *any* node type, but a third-party `NodeRenderer<HeadingNode>`
  or `NodeRenderer<TocNode>` outside the render package had no way to reach the planned heading slugs:
  it was forced to call `RenderContext.headingAnchor(title)`, which allocates a *fresh* slug and
  silently desynced the anchor from what `[TOC]` and `[text](#slug)` link to. `RenderContext.headingSlug(HeadingNode)`
  and `RenderContext.tocEntries()` are now `public`, and `TocEntry` is a public record, so a custom
  heading/TOC renderer can declare the same anchors the built-ins do and stay navigable.
- **The HTML-entity decoder now handles curly-quote and guillemet entities (all modes).** A
  literal `&rsquo;` / `&ldquo;` / `&laquo;` … in the Markdown source now decodes to its character
  (`’` `“` `«`) instead of rendering as the raw entity text. This applies regardless of the
  `smartPunctuation` flag — it is the GitHub-parity behaviour for HTML entities — and is the one
  default-mode output change in this release's punctuation work.
- **Renderer classes reorganised (source-compatible for most users).** The four largest built-in
  renderers moved from nested classes to top-level classes in the same package:
  `BuiltinRenderers.ListRenderer` → `ListRenderer`, and likewise `TableRenderer`,
  `FootnotesRenderer`, `TocRenderer` (all still `io.github.demchaav.markdown.render`). Behaviour
  and registration are unchanged; only code that referenced those nested class names directly
  needs the import updated. `BuiltinRenderers` drops from ~750 to ~440 lines.

### Added
- **Self-rendered user manual, in light and dark.** `assets/readme/manual.md` is a complete
  guide — install, quick start, a live tour of every feature, theming, navigation/chrome,
  extension seams, CLI — rendered **by the library itself** to `manual.pdf` and, from the same
  source through `DefaultMarkdownTheme.dark()`, `manual-dark.pdf`: book-style contents with
  live page numbers, "Page N of M" footer, auto-opened outline, vector emoji, smart
  punctuation. `ManualTest` keeps the committed PDFs, the test composer and the manual's own
  "How this PDF was made" snippet in lockstep. The docs guides (`architecture`, `theming`,
  `custom-renderers`) now cross-link the manual and cover `FooterTokens` and the
  `BookTocRenderer` swap.
- **Opt-in smart punctuation — `MarkdownComposer.builder().smartPunctuation(true)`.** Typographic
  replacements at parse time: straight quotes become curly quotes (nested formatting inside the
  quotes survives), apostrophes curl (`don't` → `don’t`), `--` becomes an en-dash, `---` an
  em-dash, `...` (and spaced `. . .`) an ellipsis, and `<<text>>` becomes `«text»` guillemets.
  Off by default — GitHub does not smart-quote — and code spans / code blocks always stay
  verbatim. Backed by `flexmark-ext-typographic`.
- **Book-style page-numbered table of contents — `BookTocRenderer`.** An opt-in alternative to
  the default `[TOC]` link list: swap the `TocNode` renderer
  (`MarkdownTheme.builder(base).renderer(TocNode.class, new BookTocRenderer("Contents"))`) and
  the marker renders as dot-leader contents rows — "Introduction ….. 3" — with **page numbers
  resolved automatically from the laid-out document** (the engine's `addTableOfContents`; no
  manual two-pass) and every label a clickable jump. Heading nesting indents the label; an
  optional title row; empty-heading and no-heading documents degrade exactly like the default
  renderer. Runnable `BookTocExample` (paired with the page-number footer).
- **Vector colour emoji out of the box — optional `graph-compose-emoji` support.** With the
  companion artifact on the classpath (declared `optional`, mirroring `graph-compose-fonts`),
  `:shortcode:` emoji render as crisp Noto vector glyphs at any size — no user-supplied images.
  Resolution priority: a theme `EmojiResolver` image still wins (the override seam), then the
  vector set, then the readable `:shortcode:` text fallback **in the surrounding style** (the
  engine's own fallback would drop the theme styling, so the library resolves via `EmojiLibrary`
  itself and only emits a glyph when one exists). A vector emoji inside a link carries the link
  annotation. Runnable `VectorEmojiExample`.
- **PDFs open with the bookmark panel visible.** A rendered document that has at least one
  heading now writes the viewer preference `PageMode.USE_OUTLINES`, so PDF readers open the
  bookmark/outline sidebar and surface the heading tree the library already emits. Heading-less
  documents are untouched (no empty panel), and `MarkdownComposer.builder().openOutline(false)`
  turns the preference off. PDF-only; other backends ignore it.
- **Rasterize straight to images — `Rendered.toImages(dpi)` / `toImage(pageIndex, dpi)`.**
  Renders the document directly to one `BufferedImage` per page (or a single page) without the
  previous PDF-write → re-parse round-trip — for thumbnails, web preview cards, and CI visual
  snapshots. Thin wrappers over the engine's 1.9 `DocumentSession.toImages(...)`. Runnable
  `PngExportExample`.
- **Running footer with page numbers — `FooterTokens`.** A new token group adds an optional page
  footer whose `left`/`center`/`right` text may use the `{page}` / `{pages}` / `{date}` placeholders
  the PDF backend substitutes per page. It is **disabled by default** (single-page/screen output is
  unchanged); enable it with `tokens().withFooter(FooterTokens.pageNumbers())` for a centred
  "Page N of M", or build a custom `FooterTokens` (text, font size, colour, `showOnFirstPage`).
  Wired through the engine's `DocumentSession.footer(...)` / `DocumentPageNumbering`. Runnable
  `FooterExample`.

## v0.2.0 — 2026-07-01

### Added
- **Auto-generated clickable table of contents — a `[TOC]` marker.** A standalone `[TOC]`
  (or `[[_TOC_]]`, any case) line expands into a generated, clickable list of links to every
  heading, nested by heading level and indented accordingly. Each entry is a native in-document
  jump to the heading's anchor, so the TOC works from a PDF viewer. Heading slugs are planned up
  front, so a `[TOC]` placed *above* its headings still resolves (forward references), and
  duplicate-text headings get the same de-duplicated slugs (`-1`, `-2`) in both the TOC and the
  headings. New `TocNode` model type + `BuiltinRenderers.TocRenderer`; empty-text headings are
  skipped and a document with no headings renders nothing. Built entirely on the existing heading
  anchors + internal-link primitives.
- **`MarkdownComposer.renderFile(Path)` — a file-in entry point.** The library's `render(...)`
  methods take a Markdown *string* (or a parsed AST); reading the file was left to the caller.
  `renderFile(Path)` now reads a Markdown file (UTF-8) and renders it, **resolving relative image
  paths against the file's own directory** — so a standalone `doc.md` with `![](diagram.png)` next
  to it renders without wiring an `ImageResolver` by hand. It returns the usual `Rendered`
  (`writePdf` / `toPdfBytes`). The composer and its theme are unchanged (the directory is used as the
  image base for that one render). A `renderFile(Path, ImageResolver)` overload takes an explicit
  resolver (classpath, CDN, …) instead of the file's directory.
- **In-document navigation (clickable `[text](#heading)` links and footnotes).** Built on the
  GraphCompose 1.9 anchor/internal-link API. Every heading now declares a GitHub-style anchor
  slug (lower-cased, punctuation stripped, spaces hyphenated, with `-1`/`-2` suffixes for
  duplicate-text headings), so a `[jump](#my-heading)` link becomes a native PDF `GoTo` action
  instead of inert styled text — previously such relative/anchor hrefs could not be annotated and
  rendered as plain text. Footnotes are bidirectional: a `[N]` reference jumps to its note
  (`fn-N`), and the note's marker jumps back to the citation (`fnref-N`), the back-anchor placed
  on the first block that cites each footnote. Fragment matching slugifies the link target the
  same way headings do, so both `#My Heading` and `#my-heading` resolve. A `#fragment` always
  becomes an internal link; if no heading declares that anchor the engine renders it as plain text
  (its unknown-anchor fallback) rather than crashing. External `http(s)` links are unchanged.
- **Geometric emoji render as vector shapes.** Literal Unicode emoji that map cleanly to a
  shape — coloured circles (`🔴🟠🟡🟢🔵🟣🟤⚫⚪`), squares (`🟥🟧🟨🟩🟦🟪🟫⬛⬜`), `🔺`,
  diamonds (`🔶🔷🔸🔹`) and stars (`⭐🌟`) — now draw as native inline vector shapes in their
  conventional colour, instead of the missing-glyph `?` that PDF fonts produce (they have no
  colour-emoji glyphs). Uses the engine's inline-shape primitives, so it needs no font and no
  image. They render in flowing text, **inline code, and fenced code blocks** — in code a literal
  `🔴`/`🟡`/`🟢` (e.g. a colour-coded legend) would otherwise hit the PDF mono font, which has no
  emoji glyph, and come out as `?`; drawing the shape is strictly more faithful, and all other
  code text stays verbatim (an emoji-bearing inline-code span forgoes its chip, since the chip
  background can't host a shape). Other (non-geometric) emoji are unchanged (the `:shortcode:`
  image path still applies).
- **Command-line renderer.** A standalone `cli/` module (outside the main build, like
  `examples/`) builds an executable fat-jar that renders Markdown to PDF from the shell:
  `java -jar graph-compose-markdown-cli.jar INPUT.md [-o OUT.pdf] [-t THEME] [-i IMAGES]
  [-e EMOJI] [--mono-jetbrains] [--strict]`, reads stdin via `-`, and picks any built-in
  theme pack. It is a thin picocli wrapper over `MarkdownComposer`; being out of the
  reactor, it never affects the published library artifact. Ships `gcmd` / `gcmd.cmd`
  launcher wrappers that resolve the jar relative to themselves (drop the `java -jar …`
  boilerplate). See the README "Command-line" section.
- **Themeable alert / callout accents — the `AlertColors` token group.** The per-variant
  accent colours for GitHub-style alerts (NOTE / TIP / IMPORTANT / WARNING / CAUTION) and for
  `:::` callouts (info / warning / error / success) were hard-coded inside the renderers, so a
  theme could not retune them — a dark theme got the same mid-saturation light-mode accents. They
  are now a `MarkdownTokens.alertColors()` group (with a `withAlertColors(...)` copy method), and
  the alert / callout renderers read from it. The default palette is the previous colours
  verbatim, so existing themes render identically; a theme can now supply accents tuned for its
  own surface.
- **Per-token `withX` copy methods on the leaf token records.** `ColorTokens` and
  `TypographyTokens` previously exposed only `withCodeBackground`/`withAccent` and `withCodeFamily`,
  so overriding any other single token meant rebuilding the whole record by hand. Added the full
  set — every `ColorTokens` colour (`withText`, `withMuted`, `withHeading`, `withLink`, `withCode`,
  `withTableRowBackground`, `withQuoteBar`, `withQuoteText`, `withRule`, `withSurface` — the last
  accepts `null` for no page fill) and every `TypographyTokens` field — so the documented "override
  one token without copy-paste" workflow holds.
- **Link underlining is now a token — `ShapeTokens.underlineLinks` (default `true`).** It was
  hardcoded, so a theme could not choose coloured-but-not-underlined links without replacing the
  style layer (e.g. `MinimalTheme`, which colours links the same as body text, relied on the
  hardcoded underline). `MarkdownStyles` now reads it from the theme's `ShapeTokens`; the two-arg
  `ShapeTokens(cornerRadius, ruleThickness)` constructor still defaults it to `true`, so existing
  themes are unchanged.

### Changed
- **GraphCompose engine bumped 1.8.0 → 1.9.0.** Picks up the in-document navigation API
  (anchors, internal `linkTo`, the `linkTarget()` accessor) and inline highlight chips used by
  the features above. No source changes required of consumers; the new `linkTarget()` on inline
  runs supersedes the now-deprecated `linkOptions()` bridge, which still works for external links.
- **Inline `code` renders on a rounded chip.** Inline code spans now sit on a padded, rounded
  background (the GitHub inline-`code` look) via the engine's inline highlight-chip primitive,
  instead of bare monospace text. The chip fill is theme-aware — it reads the theme's
  `codeBackground` token, so dark themes get a dark chip — added as a new `InlineStyle.codeBackground`
  component. Code text stays verbatim; code inside a link keeps the link styling (no chip).
- **Alert icons.** GitHub-style alerts now render a vector icon next to the title, in the
  alert's accent colour — an info circle (Note), a lightbulb (Tip), a message bubble
  (Important), a warning triangle (Warning) and an octagon (Caution). The glyphs are drawn
  from small bundled SVGs (GitHub Octicons for Note / Important / Warning, MIT-licensed —
  see `render/icons/ATTRIBUTION.txt`) through the engine's inline-shape API (`RichText.shape`
  + `ShapeOutline.path`), filled so the `!` / `i` marks are crisp cut-outs at any size. They
  are true vector — no font glyph and no raster image — and
  are painted in the theme's accent, so they recolour automatically with the alert colours.
  If an icon resource is ever unavailable, the title still renders (just without a glyph).
- **The renderer dispatcher fails fast on an unregistered node type.** `RendererRegistry.render`
  previously skipped a node whose exact class had no registered renderer, silently dropping it; it
  now throws `IllegalStateException` naming the type. The built-in renderers cover every node type,
  so this only affects a deliberately partial theme — failing loudly upholds the no-silent-content-
  loss guarantee at the dispatch layer too.
- **Loose lists now render with wider spacing than tight lists.** CommonMark distinguishes a loose
  list (items separated by blank lines) from a tight one, but both used to render identically. The
  mapper now carries a `loose` flag on `ListNode` (read from Flexmark's `ListBlock.isLoose()`), and
  the list renderer spaces a loose list's items with the block (paragraph) spacing instead of the
  compact item spacing. `ListNode` keeps a three-arg constructor (tight) for source compatibility.

### Fixed
- **Body line spacing now honours the `lineSpacing` multiplier (text was cramped).** The
  renderers fed the typography `lineSpacing` token — documented as a multiplier (1.0 = single)
  — straight into the engine's `ParagraphBuilder.lineSpacing(...)`, which takes **points**. So
  a 1.4 "multiplier" added only ~1.4 pt of leading and wrapped lines in paragraphs, list items
  and footnotes read as dense. The value is now converted to extra leading in points
  (`(multiplier − 1) × fontSize`) via the new `MarkdownStyles.lineLeading(...)`, so at 11 pt body
  1.4 adds ~4.4 pt. Every theme's existing multiplier (1.35–1.5) now produces the airy spacing it
  implied; the default theme is nudged 1.35 → 1.4. Code blocks keep their tight leading.
- **`examples/` builds on a clean checkout again.** The detached `examples/` module still
  pinned `graph-compose-markdown:0.1.0-SNAPSHOT` after the `0.2.0` bump, so running an example
  on a fresh clone or CI runner failed with an unresolved-dependency error. Bumped it to
  `0.2.0-SNAPSHOT`, tracked through a single `gcmd.version` property (mirroring `cli/`) so the
  detached pom cannot drift behind the next snapshot.
- **Defined reference links and images now render as links/images.** A `[text][ref]` link or
  `![alt][ref]` image with a matching `[ref]: url` definition was emitted as literal bracketed
  text, and the `[ref]: url` definition line itself leaked into the PDF as muted monospace.
  Flexmark keeps both as `LinkRef`/`ImageRef` nodes (only *inline* links become `Link` nodes), so
  the mapper now resolves the definition to a real `LinkRun` / `ImageRun` — falling back to literal
  source only when the reference is genuinely undefined — and drops the definition line.
- **The CLI no longer dumps a stack trace on errors.** Failures outside the narrow render block —
  an unwritable output directory, a missing bundled font, or a non-UTF-8 input file — leaked a raw
  Java stack trace. The CLI now installs a picocli execution-exception handler that prints a clean
  `error: <message>` with a non-zero exit, and a non-UTF-8 input file (a Windows ANSI / UTF-16 /
  BOM file) is reported as `error: cannot read … as UTF-8` (exit 2) instead of a
  `MalformedInputException` trace.
- **CLI: `-o -` writes the PDF to stdout** (the status line stays on stderr), so the renderer can
  be piped — `cat notes.md | gcmd - -o - > notes.pdf`. Previously `-o -` created a file literally
  named `-`. Also corrected the `--mono-jetbrains` help text, which wrongly implied an extra
  dependency is needed (the font is bundled in the CLI fat-jar).
- **Inline images now render instead of showing only their alt text.** An image sitting amid other
  inline content (`![alt](src)` — a badge or logo in a sentence) was dropped to its alt text
  because the inline renderer never received the theme's `ImageResolver`. It now resolves the
  source and draws the image inline at line height with its aspect ratio preserved (and carries any
  surrounding link), falling back to alt text only when the source cannot be resolved.
- **Geometric emoji inside link text render as shapes again.** A literal geometric emoji typed
  inside a link (e.g. `[🔴 Critical](url)`) hit the inline renderer's link branch, which returned
  before the geometric-emoji shape mapping — so it came out as a missing glyph. The link branch now
  maps the emoji to its inline shape (with the surrounding words kept as a clickable link).

### Build
- **CI now builds the detached `cli/` and `examples/` modules.** They sit outside the reactor,
  so the library's `verify` never compiled them — an API change that broke the CLI fat-jar or
  an example could ship CI-green. CI now installs the library and runs `cli` `package` +
  `examples` `test-compile` on the baseline JDK.

### Security
- **Opt-in image-resolver sandbox.** `DefaultImageResolver` resolves a file source as-is by
  default, so for untrusted Markdown an absolute path (`![x](/etc/passwd)`) or a `../` escape could
  read an arbitrary local file into the PDF. New `DefaultImageResolver.sandboxed(baseDir)` (and a
  `new DefaultImageResolver(baseDir, true)` constructor) confine filesystem resolution to `baseDir`,
  rejecting absolute paths and `../` traversals; classpath resources are unaffected. The default
  behaviour is unchanged — sandboxing is the explicit choice for untrusted input.

### Documentation
- Regenerated the committed showcase render (`assets/readme/showcase.*`) so the alert
  callouts show their new icons.
- Corrected several doc-vs-code inaccuracies: the `architecture.md` `MarkdownNode` permits list
  and inline enumeration (added `AlertNode` / `FrontMatterNode` / `UnsupportedBlockNode` and the
  emoji / unsupported inline runs); the parser-extension lists in the README and `architecture.md`
  and the `FlexmarkMarkdownParser` Javadoc (which named only GFM strikethrough — they now list
  emoji, autolink and YAML front matter too); the phantom `MarkdownStyles.HeadingStyle` reference
  in three docs (headings use an `InlineStyle` via `headingInline(level)`); the page background's
  home in `theming.md` (`ColorTokens.surface`, not `PageTokens`); the "bundled Twemoji PNGs"
  wording (the PNGs are user-supplied — the library bundles none); and the README status line and
  install-snippet version (`0.2.0`).
- Corrected the `LineBreakRun` Javadoc (a hard break is two trailing spaces or `<br>` — a trailing
  backslash is not recognised by the parser and degrades to a soft break), and noted on `ImageNode`
  / `ImageRun` / `LinkRun` that the `title` is captured for programmatic use but not currently
  rendered. Added bug-report and feature-request issue templates under `.github/ISSUE_TEMPLATE/`.
- `MarkdownComposer.create` now documents its `@throws NullPointerException` for a null theme
  (matching the Builder), and `custom-renderers.md` states plainly that a `:::` block
  (`CustomBlockNode`) is the only seam for a third-party block type — the sealed model does not
  allow new `MarkdownNode` subtypes.

### Tests
- `AlertIconsTest` asserts every alert type ships a parseable vector icon (resource
  presence + parseability), so a missing or broken icon file fails the build.
- `EmojiShapesTest` asserts geometric emoji become inline shape runs (and plain text /
  non-geometric emoji are left untouched).
- Closed audit-flagged coverage gaps: `DefaultImageResolverTest` (null / blank input, the
  `http`/`https` no-fetch safety contract, and classpath + base-dir file resolution); nested
  strict-mode tests in `EngineRobustnessTest` proving the unsupported-content scan descends into
  list items, table cells, blockquotes and `:::` blocks (with a lenient-preservation mirror);
  `render((String) null)`, `customBlocks(false)` (`:::` stays literal text) and null-arg rejection
  for the Flexmark / semantic `render` overloads in `MarkdownComposerTest`; and
  `TableAlignmentRenderTest`, which reads PDF glyph positions to prove a right-aligned table cell
  renders further right than a left-aligned one.
- `MarkdownCliTest` drives the CLI in-process through its real wiring — the `0`/`2` exit-code
  contract (happy render, missing input, unknown theme, `--version`, `-o -` stdout) plus the
  non-UTF-8 and unwritable-output error paths, asserting each yields a clean `error:` message with
  no leaked stack frame. The `cli/` module had no tests before; it now pins its own JUnit / AssertJ
  / Surefire so `-f cli/pom.xml package` runs them.
- `TableAndListEdgeCasesTest` renders a ragged GFM table (a body row with fewer cells than the
  header), a table with empty cells, and a 3-level nested list, asserting each renders and keeps
  every cell / item's text (the fixture suite previously had only well-formed tables and 2-level
  lists).

## v0.1.0 — 2026-06-21

First public release — a themeable Markdown → GraphCompose document composer. Entries
are grouped by area.

### Public API — foundation
- `MarkdownComposer` — parse Markdown and render to PDF (`toPdfBytes()`,
  `writePdf(Path)`, `writePdf(OutputStream)`), plus overloads that accept an
  already-parsed Flexmark `Document` or a pre-built `MarkdownDocument` model.
- `MarkdownTheme` three-layer model — design tokens (`MarkdownTokens`), component
  styles (`MarkdownStyles`), and node renderers (`NodeRenderer`) bound in a
  `RendererRegistry`. `MarkdownTheme.builder(base)` derives a new theme by overriding
  tokens, styles, or individual renderers; a built theme is immutable.
- `DefaultMarkdownTheme` — light and dark variants on the PDF base-14 fonts (no font
  artifact required); `DefaultMarkdownTheme.of(MarkdownTokens)` assembles a theme from
  a token bundle with the standard renderers.
- Elements: headings (h1–h6), paragraphs with inline **bold** / *italic* /
  ~~strikethrough~~ / `inline code` / links, ordered & unordered (nested) lists,
  **task lists**, fenced code blocks, blockquotes, horizontal rules, images, **GFM
  tables** (per-column alignment), and **footnotes** (document-global numbering, a
  document-end "Notes" section).
- Extension seams: `:::` custom blocks (`CustomBlockNode` + a registered `NodeRenderer`,
  dispatched by `type`), `RendererPack` / `StandardPack`, `ImageResolver`, and a
  `SyntaxHighlighter` SPI.

### Public API — notable behaviour
- **YAML front matter.** A `---` … `---` metadata block at the top parses into a
  `FrontMatterNode` (accessible key → values) and renders a title block (`title` /
  `subtitle` / `author` / `date`) above a divider; other keys are kept for programmatic
  use. A `---` mid-document stays a thematic break.
- **Bare-URL autolinking.** Plain `https://…` URLs and email addresses in text become
  links (`flexmark-ext-autolink`). The mapper now also flattens Flexmark's `TextBase`
  wrapper node, so wrapped inline content is mapped rather than swallowed.
- **Links degrade instead of crashing.** A Markdown link with a relative / anchor /
  schemeless href (`[x](#section)`, `[doc](page.html)`, `[x](../up)`, `[x](/abs)`) now
  renders as link-styled text rather than aborting the whole render — the engine only
  annotates absolute-URI links, and a schemeless URI was throwing.
- **Emoji shortcodes.** `:rocket:` parses to an `EmojiRun`; a pluggable `EmojiResolver`
  (default: none) renders it as an **inline image** — e.g. `ClasspathEmojiResolver` pointed
  at `<shortcode>.png` files you supply on the classpath (such as Twemoji) — or it falls back
  to readable `:shortcode:` text. (PDF fonts have
  no emoji glyphs, so text is the honest default; the SPI lets an inline-SVG or font
  strategy drop in later without other changes.)
- **GitHub-style alerts.** A blockquote whose first line is `[!NOTE]` / `[!TIP]` /
  `[!IMPORTANT]` / `[!WARNING]` / `[!CAUTION]` renders as a titled, colour-coded callout
  (new `AlertNode` / `AlertType`); any other blockquote stays a plain quote. The marker
  must be alone on the first line (GitHub's rule).
- **PDF outline from headings.** Headings (h1–h6) become a nested PDF bookmark tree, so
  the viewer's outline/navigation pane mirrors the document structure (titles are the
  plain heading text; nesting follows heading level).
- **Composable renderer packs.** `.pack(...)` bundles renderers; `:::` blocks dispatch
  by `type` (`.customBlock("chart", renderer)`), with the callout style as the fallback.
  Renderers stay keyed on the semantic model (parser-decoupled), not Flexmark nodes.
- **Theme packs.** `GitHubTheme` (light/dark), `AcademicTheme`, `MinimalTheme`,
  `BusinessReportTheme` in `io.github.demchaav.markdown.theme.packs`.
- **Syntax highlighting.** A pluggable SPI; the built-in `RegexSyntaxHighlighter` covers
  ~15 languages with no extra dependency. Colours come from the `SyntaxColors` token
  group (light/dark); indentation is preserved; unknown/`text` languages stay plain.
- **Rich fonts (optional).** `BundledFonts.jetBrainsMonoCode(theme)` renders code in
  JetBrains Mono (`FontFamily.MONO_JETBRAINS` + `MarkdownTheme.builder().fontFamily(...)`);
  `graph-compose-fonts` is an **optional** dependency so the core stays base-14-only.
- **No silent content loss.** Unmodelled blocks (raw HTML, …) and inline HTML surface as
  their source via `UnsupportedBlockNode` / `UnsupportedInlineRun`;
  `MarkdownComposer.builder().strictMode(true)` instead throws `UnsupportedMarkdownException`.
- **Robust `:::` parsing.** The custom-block scanner respects ``` ``` ```/`~~~` code
  fences, so a `:::` line inside a code block stays code.
- **Rendering polish.** Vector list bullets that vary by nesting depth; real checkbox
  task items; code/quote/callout panels kept whole across page breaks
  (`SectionBuilder.keepTogether()`); filled table body rows (`ColorTokens.tableRowBackground`).

### Documentation
- Public-facing README (Flexmark → PDF framing, an advantages section, an architecture
  diagram, a theme-pack gallery and code samples with screenshots under
  `assets/readme/`); deep-dive guides `docs/architecture.md`, `docs/theming.md`,
  `docs/custom-renderers.md`; `CONTRIBUTING.md`; and runnable `examples/`.

### Tests
- Mapper unit tests (Flexmark AST → semantic tree); fixture-driven render tests over
  `src/test/resources/markdown/` that extract text with PDFBox `PDFTextStripper` and
  assert it survives; a master page rendered through every theme pack;
  theme-composition tests; and `EngineRobustnessTest` (code-fence `:::`,
  unsupported-content handling, strict mode, theme immutability).

[Unreleased]: https://github.com/DemchaAV/graphcompose-markdown/compare/v0.5.0...HEAD
[v0.5.0]: https://github.com/DemchaAV/graphcompose-markdown/releases/tag/v0.5.0
[v0.4.0]: https://github.com/DemchaAV/graphcompose-markdown/releases/tag/v0.4.0
[v0.3.1]: https://github.com/DemchaAV/graphcompose-markdown/releases/tag/v0.3.1
[v0.3.0]: https://github.com/DemchaAV/graphcompose-markdown/releases/tag/v0.3.0
[v0.2.0]: https://github.com/DemchaAV/graphcompose-markdown/releases/tag/v0.2.0
[v0.1.0]: https://github.com/DemchaAV/graphcompose-markdown/releases/tag/v0.1.0
