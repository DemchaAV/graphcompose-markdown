# Changelog

All notable changes to **graph-compose-markdown** are documented here.
The format is loosely based on [Keep a Changelog](https://keepachangelog.com/),
and the project follows [Semantic Versioning](https://semver.org/).

## [Unreleased]

### Added
- **`Rendered.diagnostics()` reports what a document cannot keep as written.** A new package,
  `io.github.demchaav.markdown.diagnostics`, holds the sealed `MarkdownDiagnostic` (`message()`,
  `line()`) and its six records; the list gives the unsupported places first, in document order
  (places inside footnotes last, then the footnote definitions no output shows), then the images
  no output can show, then the lost characters, then the
  content a PDF page cuts off, then, once a DOCX output has been written without page layout,
  that DOCX. The hierarchy is sealed and may grow in a later release: keep a `default` branch in a
  `switch` over it, since an exhaustive `switch` without one stops compiling when a type is added.
  - `UnsupportedContent(kind, raw, line)` for every raw HTML block, inline HTML tag, formula
    (`$...$`, `$$...$$`) and Mermaid diagram the outputs show as source, and every footnote
    definition they leave out, with its source line (`render(MarkdownDocument)` gives no lines).
    `UnsupportedKind` is `HTML_BLOCK`, `HTML_INLINE`, `FORMULA`, `MERMAID` or `UNCITED_FOOTNOTE`;
    other unmodelled syntax in a Flexmark tree passed to `render(Document)` with extra extensions
    is reported as one of the two HTML kinds. Formulas follow Pandoc's dollar-math rule, so
    `$250.00`, `$5 and $10`, an escaped `\$` and dollars in code are not formulas, while prose
    such as `$HOME/$USER` is (escape the dollar or put the text in code to keep it plain).
    `UNCITED_FOOTNOTE` is a footnote definition no output shows, because nothing cites it or an
    earlier definition has the same label (see Changed). Every output leaves it out, as GitHub
    does (0.5.0 left out an uncited one too, without a word). It is reported with the definition
    as written and the line it starts on, after the other unsupported places, and its message
    reads `line 5: footnote definition not used, not shown: "[^old]: An earlier note."`. A model
    passed to `render(MarkdownDocument)` shows every definition it holds, so it never has this
    kind. `UnsupportedKind` may grow too: keep a `default` branch in a `switch` over it.
  - `MissingGlyph(codePoint, font, occurrences, excerpt)` for a character neither the PDF font
    nor a font it falls back to has a glyph for (with `graph-compose-fonts`, the built-in fonts
    fall back to bundled ones: see Changed), which PDF and page-image output draw as `?`. DOCX
    keeps these characters. A typed emoji the optional emoji set draws is not one; one it does
    not draw (an emoji the set lacks, a text-default character such as `⚠` without U+FE0F, or
    any typed emoji when the artifact is absent) still is when the PDF font lacks it (see Fixed).
  - `RemovedCharacter(codePoint, occurrences, excerpt)` for a private-use, unassigned or
    lone-surrogate code point, or a control character other than a line break (the control
    character ESC, U+001B, or a tab inside a raw HTML block, say), which PDF and DOCX both drop. A tab in
    Markdown text is read as a space and is not one (see Fixed). Invisible format characters
    (soft hyphen, zero-width space, joiners, direction marks) are dropped too and not reported.
  - `UnavailableImage(source, alt, line)` for an image no output can show: the theme's
    `ImageResolver` gives no bytes for it (a missing file, a path outside a sandboxed resolver's
    folder, a remote address the resolver does not fetch), or the bytes are not a picture the
    outputs can draw. Drawable is a JPEG, PNG, GIF, BMP or TIFF whose size an image reader reads
    and, for every format but JPEG, whose data it reads to the end; a damaged or cut-short PNG,
    GIF, BMP or TIFF, SVG, WebP and WBMP are not. Every output shows the alt text instead, or the
    source when the alt text is empty (an inline image used to show nothing then). The message
    reads `line 7: image not shown: diagram.png (alt text kept)`, or
    `(no alt text, the source is shown)`; `render(MarkdownDocument)` gives no lines. A
    `:shortcode:` emoji whose `EmojiResolver` bytes are empty or not drawable is one too, with the
    shortcode as `source` and `:shortcode:` as `alt` (see Fixed); its message reads
    `line 3: emoji image not shown: rocket (shown as the emoji or as :rocket: text)`. An image
    whose alt text is its source between colons (`![:rocket:](rocket)`) gets the emoji wording
    too; its document shows that alt text, which the message's text half names. The check judges
    by what the built-in renderers draw: an image only a custom `ImageNode` renderer can draw (an
    SVG, say) is drawn by it as before, but still reported, and strict mode refuses the document.
  - `ClippedContent(page, line, excerpt)` for content a PDF page cuts off at its bottom edge: a
    table body row taller than a page gets a page of its own, and what does not fit there is not
    drawn, in the PDF and the page images. One is reported per cut row, and one per page for any
    other element the layout places past the edge, with the page, the row's source line where it
    is known, and the first words of the paragraph the edge cuts. The message
    reads
    `line 12: content cut at the bottom edge of page 3 in the PDF and page images, from the paragraph starting "The first words"`.
    The DOCX keeps the whole row, so, like `MissingGlyph`, it concerns only the PDF and page
    images: DOCX output is not refused for it.
  - `DocxLayoutSkipped(reason)` for a DOCX written without page layout. When GraphCompose cannot
    lay a document out on pages (a table header row taller than a page, say, since the header
    repeats on every page the table continues on), DOCX output is still
    written, from the document's structure alone, so Word breaks the pages without the layout's
    hints, and what only the layout carries, such as the page background, is lost.
    `diagnostics()` lists it after such a DOCX output (`toDocxBytes` or either `writeDocx`); PDF
    and page-image output never report it. `reason` is GraphCompose's own wording, which may
    change with its version, and `line()` is always empty. The message reads
    `DOCX written without page layout: <reason>; Word breaks the pages itself, so a heading can end a page and a table row can split`,
    with the reason on one line and cut to 80 characters (ending in `...`), then any invisible
    character in it written as `<U+XXXX>`.

  The character check reads the built document and the cut-content check reads its page layout;
  neither reads a log, so they report the same on every render in the same JVM whatever the SLF4J
  binding. They run once, on the first `diagnostics()` call or the first PDF or page-image
  output, on the document as the PDF output builds it, and the result is kept; in strict mode a
  DOCX output written before then checks its own document for removed characters and keeps
  nothing. A first `diagnostics()` call lays the document out for the cut-content check, and a
  PDF written afterwards lays it out again for itself; when a PDF or page-image output comes
  first, the check reads that output's layout. PDF and page-image output now always run them.
  The character check reads each font's character map once per JVM, not on every render, and
  keeps the 32 most recently used font faces.
  Not seen: text a custom renderer draws in a chart or barcode node, the drawn bullets and
  checkboxes of a list (they have no characters; numbers, text bullets, the item text and the
  blocks inside an item are checked), row and column styles of a plain-text table cell (only a
  custom renderer makes one), and a paragraph's bullet prefix and a page reference's placeholder
  text (the library sets neither). Plain-text paragraphs (front matter,
  image alt text, raw source, book TOC entries) are checked in their own style, so a
  `MissingGlyph` there may name the regular face. `occurrences` counts the text before layout:
  footer text once, though every page repeats it, and an Arabic lam-alef pair, drawn as one `?`,
  as two. A font the check cannot open, or an unknown family, is skipped; PDF and page-image
  output then fail with the engine's own error (a bundled family without `graph-compose-fonts`
  is refused earlier, when the tokens are built: see Changed). Raw HTML inside image alt text or
  an undefined `[...]` reference is shown as text but, as before, not reported. With `:::` custom
  blocks on (the default), a place's line is the one it stands on in the source, whether it
  stands inside a block or after one, and a formula is reported only where the output shows it.
  On a `:::` opening line, anything after the type other than one plain-name word (the variant,
  which is neither shown nor reported) is shown as the block's first paragraph and reported on
  that line; when it does not read as one paragraph it is shown as written, as plain text, and a
  formula or image in it is not reported. A custom renderer that prints its block's variant
  shows text the diagnostics do not see.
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
- **`CustomBlockParser.parse(String, BiConsumer<Document, Integer>)`** parses exactly as
  `parse(String)` does and hands over each Flexmark tree (`com.vladsch.flexmark.util.ast.Document`)
  the document is mapped from, with the 1-based source line its text starts on, in the order the
  document renders them. The text outside a fence and each block's content are separate segments;
  the lines that open and close a block belong to none. A node's source line is then
  `firstLine + tree.getLineNumber(node.getStartOffset())`. Footnotes are numbered on one parse
  of the whole text, and each note is its label's first definition in the segments, at any
  depth, so a note inside a block ends where the block does; a label no segment defines takes its
  note from the whole text's parse. A text with no custom block is mapped from that parse alone,
  and it is the only tree handed over, with first line 1. Offsets are in the text with
  `\r\n` and a lone `\r` read as `\n`, and a segment of blank lines only is not handed over.
- **`InlineRenderer.withTypedEmojiDrawn(boolean)`** returns a renderer with the same resolvers
  that either draws the Unicode emoji typed in the text as the optional `graph-compose-emoji`
  set's glyphs (`true`, the default of every constructor, so existing callers and custom
  renderers keep the PDF behaviour) or keeps every typed emoji as text (`false`). The library's
  DOCX output uses it with drawing off (see Fixed). Geometric emoji shapes and `:shortcode:`
  emoji are unchanged either way.
- **CLI warnings.** After writing, `gcmd` prints each problem as a `warning: …` line on stderr
  (at most 20, then `… and K more`) and exits 0; unsupported places, unavailable images and cut
  content carry their line (`warning: line N: …`). A DOCX gets no missing-glyph or cut-content warnings, and
  one written without page layout gets a warning for it last. stdout carries only the document.
- **`EmbeddedFontsTheme.light()` and `.dark()` set the whole text in embedded fonts.** A ready
  theme in `io.github.demchaav.markdown.theme.packs`: the default theme with Fira Sans for text
  and headings and JetBrains Mono for code, and the default theme's colours, sizes and spacing.
  It draws Latin, Cyrillic, Greek and symbols such as `₴ ≤ ≥ ≠ → ←` in one font family (code
  draws JetBrains Mono's narrower set: see Documentation), and the DOCX embeds the faces it uses,
  so it looks the same without Word choosing a font for them. The default theme's PDF draws those
  characters too when the same artifact is present, each in a bundled font behind its built-in
  one, and as `?`, reported as `MissingGlyph`, without it (see Changed). The new
  `FontFamily.FIRA_SANS` and `FontFamily.LATO` let any `TypographyTokens` name
  these bundled families for body text and headings. The theme and these families, like
  `FontFamily.MONO_JETBRAINS`, need the optional `io.github.demchaav:graph-compose-fonts` artifact
  on the runtime classpath (see Changed for what happens without it). These fonts have a taller
  line than Helvetica and Courier: a body line is about a fifth taller, a code line about three
  fifths, a document takes more pages, a DOCX grows by about 1.1 MB for the embedded fonts, and
  its line heights are written as "at least" instead of exact. The default theme keeps its fonts.
  Arabic is drawn in Amiri, from the same artifact, through GraphCompose's font fallback chain:
  joined, right to left, in the face of the text around it. A line that holds Arabic is about a
  third taller, and a DOCX that uses Amiri grows by about 0.2 MB more. The missing-glyph check and
  strict mode follow the chain, so a character Amiri draws is not reported, while one no font of
  the chain draws still is. Footer text is drawn without the chain, so Arabic there is still `?`
  and reported. The built-in-font themes draw Arabic in Amiri too when the artifact is present
  (see Changed), but code set in JetBrains Mono by `BundledFonts.jetBrainsMonoCode`, and text in
  a bundled family that tokens name, have no chain (unless the theme registers that family with
  one, as this theme does) and still draw it as `?` and report it. No bundled font draws
  Japanese: it is still drawn as `?` and reported, unless you add your own font
  ([docs/font-research.md](docs/font-research.md#adding-your-own-font-for-japanese)).

### Changed
- **Hard line breaks start a new line in PDF too.** Two trailing spaces, a trailing backslash and
  `<br>` now break the line in PDF as they already did in DOCX: in paragraphs, list items, quotes,
  headings, footnotes and table cells. The PDF used to join the lines into one.
- **Strict mode lists every problem at once, and refuses more.** `render(...)` now throws
  `MarkdownDiagnosticsException` listing every raw HTML, formula and Mermaid place, and every
  footnote definition no output shows, instead of stopping at the first raw HTML; formulas,
  Mermaid diagrams and such footnote definitions, which passed before, are refused too, and so
  is every image no output can show (`UnavailableImage`, an emoji image included), which was
  accepted before.
  Characters an output would lose are refused by that output, before its first byte is
  written (no file is created): `toPdfBytes`, both `writePdf`, `toImages` and `toImage` for
  missing glyphs, removed characters and content a page cuts off (`ClippedContent`),
  `toDocxBytes` and both `writeDocx` for removed characters only. The DOCX outputs also refuse a
  document GraphCompose cannot lay out on pages (`DocxLayoutSkipped`), in the same exception
  after any removed characters. Because `render` refuses first, a document with both kinds of
  problem reports only its unsupported places and unavailable images; the outputs refuse the
  rest once those are fixed.
- **`render(...)` resolves every image once, and remote images are reported with the default
  resolver.** Every image, block and inline, is resolved through the theme's `ImageResolver` when
  the document is rendered, so an exception the resolver throws now comes from `render`. The
  `Rendered` keeps the bytes found drawable, and the built-in renderers draw exactly those in
  every output without resolving again; `RenderContext.images()` is still the theme's own
  resolver, so a custom `ImageNode` renderer still gets every source's bytes, an SVG's included.
  `DefaultImageResolver` does not fetch remote addresses, so every `http://` or `https://` image
  (a README badge, say) is now an `UnavailableImage`: `gcmd` warns about each, and strict mode
  (`--strict` too) refuses the document. The resolver itself, its sandbox included, is unchanged.
  The theme's `EmojiResolver` is asked the same way: once per `:shortcode:` of the document,
  during `render` instead of while each output is built, so an exception it throws now comes
  from `render` too.
- **Small images are no longer enlarged.** A block image is drawn at its own size, one pixel to
  one point, and only made smaller, with one scale for both sides, to fit the width it stands in
  (a list or a quote narrows it) and the height of the page's text area; there is no setting to
  enlarge it. An inline image keeps line height but is never drawn larger than its own size (an
  8 px icon stays 8 pt).
- **Heading anchors follow GitHub's rule.** After punctuation, symbols and emoji are dropped,
  each space (U+0020) becomes its own hyphen, where spaces used to merge into one:
  `Install & Run` → `install--run`, `🚀 Getting started` → `-getting-started`, `Done ✅` →
  `done-`. A tab, read as a space (see Fixed), becomes a hyphen too; other whitespace, such as a
  no-break space, is dropped. The anchor is what
  `RenderContext.headingSlug(HeadingNode)` returns and what `[TOC]`, the book TOC and
  `[text](#fragment)` links use. A hand-written link to the old form (`#install-run`,
  `#getting-started`) no longer reaches that heading, as on GitHub; headings with only letters,
  digits, `_`, `-` and single spaces between words keep their anchors. Letters outside the Basic
  Multilingual Plane, combining marks (Hindi or Thai vowel signs, say) and numbers other than
  decimal digits are now kept where they were dropped, and an emoji-only heading with a space
  (`🚀 🚀`) gets `-` instead of `section`. Still different from GitHub: a `:shortcode:` emoji in a
  heading is slugged from its shortcode text (`## :rocket: Launch` → `rocket-launch`, where
  GitHub gives `-launch`). A named HTML entity in a heading is decoded before the anchor is made
  (see Fixed), so `# Price &euro; &eacute;` is anchored `price--é`, where 0.5.0 gave
  `price-euro-eacute`.
- **A footnote label defined twice shows its first definition**, as on GitHub. A later definition
  of the label is left out, reported as `UNCITED_FOOTNOTE` and refused in strict mode; 0.5.0
  showed every top-level definition of the label, one after the other under the same number.
  `FlexmarkAstMapper.footnoteDefinitions` now finds definitions at any depth and keeps the first
  of each label.
- **Table columns share the width by their content.** Every column used to get the same width;
  now short columns such as IDs stay narrow and long text gets the room. While the table has room
  for every column's widest word, no column is narrower than that word; the table keeps its
  width, and a second render gets the same widths, as PDF and DOCX do unless a cell holds a
  character the PDF draws in a fallback font (see the built-in fonts' entry below). The cells are
  measured as the engine lays them out, in the theme's registered fonts, so inline code, links
  and emoji count at the size they are drawn. That measuring lays out once more, whenever the document is built (for
  `toPdfBytes()`, `toDocxBytes()` and `diagnostics()` alike), each cell not already measured in
  that build. A cell broken with `<br>`
  is measured by its widest line.
- **CLI `--strict`** prints `error: strict mode: N problems` and the list on stderr (at most 20,
  then `… and K more`), writes no output file and nothing to stdout, and exits 1. Unsupported
  Markdown used to be reported as `error: failed to render: strict mode: …` with the first place
  only.
- **Bulleted and task item text starts slightly further left (1.66 pt)**, because the gap after
  the bullet or checkbox is now the same as after a number (see Fixed). Numbered items keep their
  place, except that in a list whose numbers differ in width (9 and 10) the shorter numbers' text
  now starts at the widest number's text column (see Fixed).
- **A nested list's markers stand at its parent item's text column.** `MarkdownStyles.ListStyle`
  `indent` (`SpacingTokens.listIndent` in the tokens) now places only a top-level list's markers;
  it no longer adds a fixed step per nesting level. Each nested level steps in by its parent's
  marker and gap instead (about 9 pt for bullets, where it was 18), so nested lists sit further
  left. `[TOC]` still indents each level by it.
- **`TypographyTokens` that name a bundled font family refuse to build without
  `graph-compose-fonts`.** With `FontFamily.MONO_JETBRAINS`, `FIRA_SANS` or `LATO` as body,
  heading or code family and the artifact missing from the runtime classpath, the tokens throw
  `IllegalStateException` naming `io.github.demchaav:graph-compose-fonts`, and so do
  `EmbeddedFontsTheme.light()`, `.dark()` and `BundledFonts.jetBrainsMonoCode`. Before, the PDF
  failed later with the engine's error and the DOCX was written without a word, naming a font it
  could not embed. A theme that registers its own font under the JetBrains Mono name, without the
  artifact, now gets the exception too.
- **With `graph-compose-fonts` on the classpath, the built-in-font themes draw Cyrillic, Greek,
  Arabic and symbols in PDF.** The default, GitHub, Academic, Minimal and Business report themes
  set their text in the PDF's built-in fonts, which draw Western European (WinAnsi) text only. A
  character such a font lacks is now drawn in a bundled font, in the same bold or italic face:
  Helvetica falls back to Fira Sans, Times-Roman to Tinos, Courier to Cousine, and each of them
  then to Amiri, for Arabic. The PDF, the page images and the character check use these fallbacks,
  and table columns are measured in them. A document the built-in fonts draw in full is written
  byte for byte as before, and no bundled font is embedded for it. A line that holds a fallback
  font takes that font's line height (in the default theme about 3 pt more for a line with
  Cyrillic, about 9 pt for one with Arabic), so a page can break earlier and a document can take
  more pages. A bundled family is used only when all four of its faces open from the classpath:
  with `graph-compose-fonts` 1.0.0 (the CLI's) Arabic is still drawn as `?` and reported, and
  without the artifact output and diagnostics are as before. Japanese, which no bundled font has,
  and footer text are still drawn as `?` and reported. A DOCX is unchanged: Word chooses the font
  for a character the theme's font lacks, and its table columns are measured in the theme's own
  fonts, so a table with such characters can get other column widths in the PDF than in the DOCX.
  A theme that registers a family named Helvetica, Times-Roman or Courier itself keeps its own.
  `EmbeddedFontsTheme` is still the choice for one font family across the whole text and for fonts
  embedded in the DOCX. The missing-glyph check follows the fallbacks: with the artifact,
  `MissingGlyph` is reported, strict mode refuses and `gcmd` warns only for a character neither
  the built-in font nor a bundled font behind it draws, so Cyrillic, Greek, Arabic and `₴ ≤ ≥ ≠ →
  ←` pass (in `gcmd`, Arabic still warns, for its 1.0.0 fonts).
- **Lines without text of their own are sized by the block's font family.** An empty table cell, a
  GitHub alert's title line, an empty line between two hard breaks and a line holding only an
  inline image are sized by the block's own font family at 14 pt, where they were sized by
  Helvetica in every theme (see Fixed). So in a theme whose body or heading family is not
  `FontFamily.SANS` such lines can change height: `AcademicTheme` and `BusinessReportTheme`'s
  headings now size them in Times. The default theme's output is unchanged.
- **Underlines, strikethroughs and links over several words are drawn in one piece in PDF**, with
  GraphCompose 2.5.5 (see Build). An underline or strikethrough across words no longer shows a
  faint seam between them, and a link over several words is one link annotation per line instead
  of one per word, so PDFs with such text can be slightly smaller. DOCX output does not change.
- **A theme font family whose bold file is missing breaks only bold text**, with GraphCompose
  2.5.5 (headings, table header rows and alert titles are bold). Plain and italic text render to
  PDF and DOCX; with bold text the PDF fails, and the DOCX is written without page layout and
  reported as `DocxLayoutSkipped`.
- **A paragraph, heading or table cell that opens with a right-to-left letter runs right to
  left**, in PDF, page images and DOCX. The direction is read off the first letter (Arabic, say):
  such a block sits at the right edge, ends with its full stop on the left, and is marked right to
  left (`w:bidi`) in DOCX; a table column with no alignment of its own takes the cell's side. A
  line that opens with Latin stays left to right. A list item's first paragraph, a table's column
  order, the first paragraph of a footnote, table-of-contents entries and the front-matter title
  lines stay left to right. A document with no block that opens right to left is drawn as before.
- **DOCX: Markdown lists are Word lists.** Each list is written with Word's own list numbering (a
  numbering definition with its start and one level per nesting depth, up to nine levels), where
  every item used to be a paragraph with its marker typed in front. A numbered list keeps its
  start; a bulleted item's marker is a text bullet by depth (`•`, `◦`, `▪`, then again), where the
  PDF draws its own shapes; a task item keeps its drawn box; loose lists are included. Three kinds
  of list stay paragraphs with typed markers: a bulleted list that mixes task and plain items, a
  numbered list with task items, and a list one of whose items opens with a paragraph that is the
  first to cite a footnote (a nested list is judged on its own). The PDF
  and page images do not change. When the body font lacks `◦`, `▪`, `☐` or `☑` (Fira Sans in
  `EmbeddedFontsTheme` does) and the theme registers a fallback font of its own, the DOCX may
  embed that font whole for the list markers (about 2.3 MB for Gothic A1).
- **`ImageNode.alt` and `ImageRun.alt` hold plain text**, the alt text's Markdown formatting
  removed (`![a **b**](x)` gives `a b`). Custom renderers, the text an unavailable image shows,
  `UnavailableImage.alt` and the anchor of a heading that holds an image see that text; before,
  an unavailable inline image showed the markup (`a **b**`). An emoji shortcode in alt text stays
  `:shortcode:` text.

### Fixed
- **Text that 0.5.0 lost around `:::` blocks is shown, so strict mode may now refuse a file it
  accepted.** What is now shown is checked like the rest of the text: a formula, an image or raw
  HTML in it is reported, and strict mode and `gcmd --strict` refuse it.
  - A `:::` line indented four columns or more (a tab counts to the next multiple of four) no
    longer opens or closes a block, as a ```` ``` ```` fence would not: Markdown reads it, with
    its lines, as indented code, or as text of the paragraph or list item it continues. A block
    written in a list item with four spaces of indent, which 0.5.0 drew as a box, is now the
    item's text, so indent its `:::` lines by at most three spaces; a closing `:::` indented that
    far no longer closes its block.
  - On an opening line, anything after the type other than one plain-name word (letters, digits,
    `-` and `_`: the variant) is shown as the block's first paragraph and reported on that line:
    more words, one word of another shape (`*bar*`, `$x$`, an image), or text glued to the type
    (`:::note[Title]`). When it does not read as one paragraph (`- x`, `# x`, a code fence), it
    is shown as written, as plain text: a formula, an image or raw HTML in it is not read or
    reported (a character the font lacks still is). `variant()` is unchanged.
  - `---` after a `:::` block, at the start of a block's content or after a nested block is read
    as Markdown reads it there (a thematic break), no longer as front matter that hid the
    text up to the next `---` or `...` line, the next `:::` line, or the end of the document. A
    `---` line with words after it is shown as written, as plain text.
  - Where the library looks for `:::` lines, a closing code fence indented four or more columns,
    or with text after its run, no longer ends a fence opened at the margin, and a line of
    backticks with a backtick after them no longer opens one, so the lines after them are read
    as Markdown reads them.
  - A link reference definition (`[label]: url`) counts for the whole document, across `:::`
    fences both ways, and the first definition of a label wins, so such references are links and
    images, no longer their source text, and an image reference whose image cannot be shown is
    reported on its line. Still: a reference inside another link's brackets
    (`[![alt][img]](url)`) or under emphasis (`*[foo*]`) whose definition stands on the other
    side of a fence is read as if undefined.
- **Tables and thematic breaks inside list items, blockquotes, GitHub alerts and `:::` blocks fit
  their container.** They were sized to the page's content width: the PDF render failed, and in
  DOCX the table ran past the right margin and the document was written without layout, so
  headings lost `keepNext` and table rows `cantSplit`. Now each container hands its children the
  width left inside it; top-level tables keep exactly their width. Images already fitted their
  container.
- **Tables with columns narrower than the cell padding render.** A table whose columns are
  narrower than the cell's left and right padding (in a deeply nested container, or with very many
  columns at the top level) failed; now only then does the side padding narrow, down to zero, and
  every cell is kept. Tables whose columns hold the padding are unchanged. A container that leaves
  no more than 2 pt fails with `No room for a table of N columns: the container leaves X pt`.
- **Bulleted, numbered and task lists share their item spacing.** The gap after a bullet or a
  checkbox took the engine's larger default font, so those items stood further apart than numbered
  ones, tight and loose alike, in PDF and DOCX. In DOCX it also set the wrapped lines of a
  bulleted item about 17 pt apart, where a paragraph's are about 14.5.
- **List items hang their text.** Wrapped lines, lines continued on the next page, and the
  paragraphs, code blocks, quotes and tables after an item's first paragraph now start where the
  item's text starts, in PDF and DOCX; they used to start under the marker. Bullets, task boxes
  and numbers of different widths (9 and 10, 99 and 100) share one text column per list, at every
  nesting level, and the DOCX writes each item with a hanging indent and a tab to that column.
- **A table's header row repeats on every page the table continues on, in PDF and DOCX.** The PDF
  draws the header row again above the first row of each continuation page; in DOCX the header
  row, and only it, is marked to repeat (`w:tblHeader`). The header is now kept with the first
  data row. A long table in a quote, which DOCX writes as one table per piece where the PDF page
  breaks, now starts every piece with the header row. When the header row and the first data row
  together are taller than a page, the header row ends its page alone and the rows continue on
  the next page without a header copy above them, which would not fit. A body row taller than a
  page, which failed the PDF render, now gets a page of its own: the PDF and page images cut what
  runs past the page's bottom edge, reported as `ClippedContent` and refused in strict mode, and
  the DOCX lets the row break across pages and keeps all of it (see Build). Still: a header row
  taller than a page fails the PDF render with `AtomicNodeTooLargeException`, and the DOCX of
  such a document is written without layout, with no keep-with-next or keep-together anywhere in
  it, so in Word headings elsewhere in the document can end up alone at a page bottom and short
  rows, code blocks, quotes and alerts can split; that DOCX is now reported as
  `DocxLayoutSkipped` and refused in strict mode (see Added and Changed).
- **DOCX headings are Word's Heading 1–6 at their Markdown level.** Every heading was one level
  too deep (`#` became Heading 2, `######` Heading 7), so Word's Navigation Pane, outline view and
  table of contents nested the whole document one level down. The PDF outline is unchanged.
- **Links written for GitHub reach their heading.** A `[text](#fragment)` link to a heading with
  punctuation between words (`#install--run` for `## Install & Run`), or with a percent-encoded
  fragment as a browser copies it (`#%D0%BF%D1%80…`), found no heading: the PDF had no link and
  the DOCX linked to a bookmark that does not exist. Fragments are now percent-decoded as UTF-8
  (one whose escapes are not well-formed UTF-8 is kept as written), and anchors follow GitHub
  (see Changed).
- **Images no longer stand in a box as wide as the text.** Every block image was fitted into a
  square as wide as the text: a 32×32 logo was stretched to the full width, and a wide picture
  had empty space above and below it, in PDF and DOCX (see Changed for the new sizing). A damaged
  image, or one in a format the outputs cannot draw (SVG, WebP), no longer makes `toPdfBytes()`
  and `toDocxBytes()` throw: its alt text is shown and it is reported as an `UnavailableImage`.
  Still: a PDF image has no `/Alt`, because the PDF is untagged.
- **A `:shortcode:` emoji whose image cannot be drawn no longer stops the render, and is
  reported.** When the theme's `EmojiResolver` (the CLI's `-e DIR` included) returned bytes that
  are not a picture the outputs can draw (a damaged or cut-short PNG, say), `toPdfBytes()` and
  `toDocxBytes()` threw and `gcmd` wrote nothing; empty bytes fell back without a word. Both are
  now shown the way an emoji the resolver lacks is (the `graph-compose-emoji` glyph when that set
  holds it, otherwise the `:shortcode:` text) and reported as an `UnavailableImage` (see Added);
  the CLI's `-e` help says so. An emoji the resolver has no image for is still not reported, and
  a drawable emoji image is drawn as before.
- **Unicode emoji typed in the text are drawn in PDF and page images.** A typed emoji (`🚀 ✅ ⚠️`,
  a ZWJ sequence such as `👩‍💻`) came out of the PDF as `?`. With the optional
  `graph-compose-emoji` artifact it is now drawn as the set's vector colour glyph, in tables,
  links and code too, and copies from the PDF as the text written, U+FE0F included. DOCX keeps
  every typed emoji as text, which Word draws with its own font (see
  `InlineRenderer.withTypedEmojiDrawn(boolean)`). The rules follow Unicode's emoji specification
  (UTS #51): the longest sequence the set holds wins; a character whose default presentation is
  text (`™ ❤ ⚠`) is drawn only when U+FE0F follows it, and U+FE0E keeps any character text; a
  sequence the set does not hold as a whole stays text as a whole. The set has no skin tones,
  keycaps or country flags, so `👍🏽`, `1️⃣` and `🇺🇦`, like a bare `⚠`, stay text, are drawn as `?`
  in the PDF and are reported as `MissingGlyph`. An emoji newer than the running Java's Unicode
  data (on Java 17, Unicode 14 emoji such as `🫦`) stays text and is dropped by every output, as
  before, reported as `RemovedCharacter`. A typed emoji is drawn from the set only, never through
  the theme's `EmojiResolver`; without the artifact it stays text. Still: a U+FE0F after `⭐` is
  drawn as `?` (reported); an emoji in a heading reaches the PDF outline and the book table of
  contents as text; `:shortcode:` emoji still go through the engine's internal `EmojiLibrary`.
- **In-document links with emoji in their text keep their jump.** In `[🚀 top](#heading)` the
  words carry the jump (the glyph itself does not; in an absolute-URI link it carries the link);
  a link whose text holds a geometric emoji (`[🔴 x](#top)`), which used to lose its jump, keeps
  it; link text made of emoji alone (`[🚀](#top)`) stays text, so the link keeps its jump, and the
  `?` it draws in the PDF is reported.
- **Wrapped text in table cells has the theme's line spacing, like body text, in PDF and DOCX.**
  Cell lines were only the font's height apart, and a long inline-code identifier that wraps in a
  cell lost the bottom of each line, where its underscores are, under the next line's code
  background. Tables with wrapped cells are now taller. Still: a `TypographyTokens.lineSpacing`
  that leaves less leading than the code background's overhang (about 2 pt at the default sizes;
  1.0 or below leaves none) covers wrapped inline code in a cell again; the bundled themes are well
  above that.
- **A soft line break is a space in the surrounding text's style.** A soft break (a plain line
  break in the Markdown source) was written as a space in the engine's larger default size instead
  of the text's, so every paragraph wrapped in the source had looser line spacing than one wrapped
  by the page, in PDF and DOCX, and a soft break inside a link left a gap in its underline. It now
  takes the size, bold, italic, strikethrough and link of the text around it.
- **A hard line break takes the style of the text around it.** A hard line break (two trailing
  spaces, a trailing backslash or `<br>`) now takes the font, size and colour of its block (not
  the code font beside inline code, nor a link's colour), bold or italic as the text around it is,
  and never a link, strikethrough or code background. In DOCX the run holding the break was 14 pt
  in most blocks and, with `EmbeddedFontsTheme`, named Helvetica, which that theme does not embed.
  The PDF draws nothing for the break, so only the DOCX changes.
- **Themes that do not use Helvetica no longer name it where the library set no font.** Before,
  Helvetica was named, whatever the theme, by the DOCX paragraph mark of a paragraph, heading,
  quote, table cell or footnote that ends in inline code; by the space after a GitHub alert's icon,
  in PDF and DOCX; by a font resource in the PDF of every table; and by the single space an empty
  or blank document is written as, in DOCX. These places now use the block's font family (see
  Changed). With `EmbeddedFontsTheme`, the rendering benchmark's PDF and DOCX name only the fonts
  it embeds, Fira Sans and JetBrains Mono, so a reader no longer substitutes a font for Helvetica.
  The default theme's PDF and DOCX are unchanged.
- **An unclosed code fence at the end of a document without `:::` blocks no longer ends in an
  empty line.** With custom blocks on (the default), such a document ending in a line end was read
  with one more, blank, line at its end, which the open code block took in, so in PDF and DOCX its
  code ended in an empty line that `customBlocks(false)` did not show. Still: a document with `:::`
  blocks is read as before, so a code block left open inside or after its last `:::` block still
  ends in that empty line.
- **CLI: `--strict` and a failed render leave no new directory behind.** The output's missing
  directories were created before the document was rendered, so a strict-mode refusal or a
  failed render left them on disk. They are now created only after the document renders and
  removed again if the file is not written; a directory that existed before is never touched.
  The `--strict` help now names unavailable images, content a PDF page would cut off and a DOCX
  that would be written without page layout among the refusals.
- **Every footnote cited in a paragraph, heading, list item or table cell links back to it**, in
  PDF and DOCX, and the way back lands at the top of the block that cites it. Before, only the
  first footnote of a block had a way back: a later one, and every footnote cited in a heading,
  had no link back in the PDF and a link to a place that does not exist in the DOCX.
- **A footnote reference inside an image's alt text no longer shifts the footnote numbers**, and
  a note cited only there no longer links, in DOCX, to a place that does not exist: it keeps its
  number as plain text, after every note the text cites.
- **An image's alt text is Word's picture description**, for block, inline and linked images, in
  lists, tables, quotes, footnotes and headings too; an emoji picture is described by its emoji
  character, else its shortcode. The description was `image` for a block image and empty for an
  inline one, which an image without alt text still gets.
- **A bare `www.` address is a link**, to `http://` and the address as in GitHub's Markdown, in
  PDF and DOCX; its text is unchanged.
- **A tab between words reads as a space.** A tab in Markdown text (in a code span, a `&#9;` or
  the front matter too) joined the words around it in PDF and DOCX; it is now one space, and a
  heading's anchor turns it into a hyphen. Code blocks expand their tabs as before.
- **A cited footnote defined inside a quote, a list item or another footnote is shown in
  Notes**, and its number leads to it, in PDF and DOCX. Before, the number in the text pointed
  nowhere and no note was shown. A note defined inside a `:::` block no longer ends with the
  block's closing `:::`.
- **Every HTML5 named entity is decoded** (`&euro;`, `&eacute;`, `&frac12;` …), in text,
  headings, table cells, link text, footnotes and image alt text, as on GitHub. Before, only 18
  names were (`&amp;`, `&copy;`, `&mdash;` and the like); the others were shown as typed.
  `&Tab;` and `&NewLine;` read as a space. An undefined reference decodes the entities inside its
  brackets (`[&euro;]` shows `[€]`, `[^&euro;]` shows `[^€]`), where it was shown as typed.
  Code keeps entities as typed.
- **An HTML entity next to a bare address no longer loses the address.** In
  `https://example.com&amp; x` and `x https://example.com&#x26; y` the address and the entity
  were both dropped; now the address is a link and the `&` follows it. An entity inside an
  address (`?a=1&amp;b=2`) is decoded in its text and its link, where it was kept as typed. Bare
  addresses are now linked by the library's own step, still with autolink-java, in place of
  flexmark's autolink extension (see Build); a tree parsed with that extension and passed to
  `render(Document)` renders as before.
- **A document that starts with `---` and is not front matter is no longer rendered empty.**
  `---` with no closing line hid the whole document, and text between two `---` lines that is
  not YAML (`---\nmk\n\n---\nmk`) was hidden too, in PDF and DOCX, with no diagnostic and
  strict mode accepting it. Front matter is now only a YAML block at the start, closed by `---`
  or `...`, whose first line that is neither blank nor a comment is a YAML `key:` line (a key,
  a colon, then a space, a tab or the line's end) and whose later lines, unless indented with
  spaces, are blank, comments, `key:` lines, `-` items under a `key:` with no value, or a
  closing `]` or `}` (so "prose" in `---\nTODO: x\n\nprose\n\n---` is shown); any other text
  that starts with `---` is read as Markdown, as GitHub and CommonMark read it, so a `---` line
  alone is a thematic break and a closing `---` under a line makes it a heading. Front matter
  written that way reads as before. A first line such as `- item`, `{a: 1}`, `|` or
  `title:value` (no space after the colon), or a later line such as the unindented rest of a
  quoted value or of a `[` list, a `? key` or `&anchor` line, or a line that starts with a tab,
  is no longer hidden as front matter but shown as Markdown (indent the rest of a quoted value
  or of a `[` list with spaces to keep it in the front matter).

### Build
- **GraphCompose engine bumped 2.5.3 → 2.6.2.** A newline inside a rich-text run now breaks the
  line in PDF, which gives the hard line breaks under Changed, and a table with a repeated header
  whose header row and first data row cannot share a page is split between them (see the
  header-row bullet under Fixed); underlines, strikethroughs and links over several words are
  drawn in one piece, and a font family missing its bold file breaks only bold text (see
  Changed). A table body row taller than a page gets a page of its own instead of failing the
  PDF (see the header-row bullet under Fixed and `ClippedContent` under Added). The engine's
  font fallback chain draws Arabic in `EmbeddedFontsTheme`, and with `graph-compose-fonts` what
  the built-in fonts lack in the other themes (see Changed); its text direction gives the
  right-to-left blocks, its lists give the Word lists and its picture descriptions carry the alt
  text (see Added, Changed and Fixed). Every PDF now names its producer, `GraphCompose 2.6.2`, and
  table colours are written differently, so a PDF's bytes change with the engine version even
  where nothing on its pages does. The bump itself needs no public API change in this library.
- **Move `graph-compose-render-docx` to 2.6.2 together with this release.** Left at 2.5.3, as
  the 0.5.0 install instructions have it, Maven takes that version's engine (2.5.3, the nearer
  one) in place of 2.6.2, and building the first theme fails with
  `NoClassDefFoundError: com/demcha/compose/document/node/ListMarkerRole`, before any PDF or DOCX
  is written. Where a build takes the newest engine (as Gradle does by default), documents
  render, but the DOCX comes from the 2.5.3 backend: lists, for one, are not Word lists.
- **`org.nibor.autolink:autolink` 0.6.0 is declared directly**, since the library's own
  autolinking step calls it (see Fixed). It already came in through `flexmark-ext-autolink`,
  which stays declared, so the dependency tree holds the same jars.
- **CI checks that a release leaves no old version in the install instructions** (README,
  manual, examples).

### Documentation
- README, the theming, architecture and custom-renderer guides, CONTRIBUTING and the user manual
  (`manual.pdf`, `manual-dark.pdf`) describe this release: diagnostics and strict mode, the
  embedded-fonts theme, the new line-break, image, anchor, list-indent and table-header rules,
  what happens to an empty or damaged emoji image, content a page cuts off, a DOCX written
  without page layout, Arabic in the embedded-fonts theme, what the built-in-font themes draw
  with and without `graph-compose-fonts` (named next to the install snippet in the README and the
  manual), Word lists, alt text in DOCX, the way back from every footnote, the footnote
  definitions no output shows, bare-address autolinking, and three known limits of the DOCX in
  Word;
  CONTRIBUTING explains how the benchmark's known-failure listings work, how visual baselines
  are approved, and how the README preview images and the manual are regenerated.
- The README preview images are regenerated from the current renderer, by opt-in tests that
  write them in place; the showcase is kept free of diagnostics.
- `FontFamily.MONO_JETBRAINS` and the theming guide state what JetBrains Mono draws: the Cyrillic
  of Russian, Ukrainian and Belarusian (not `Ѐ Ѝ ѐ ѝ` or most other Cyrillic letters), modern
  Greek, and symbols such as `₴ ≤ ≥ ≠ → ←`. The font study, `docs/font-research.md`, now notes what
  has shipped since it was written.
- `docs/custom-renderers.md` says what a `:::` block's renderer gets from the opening line, and
  its container example compiles with GraphCompose 2.6.2. The README's CLI section says that
  `gcmd` draws no Arabic in PDF.
- `docs/font-research.md` shows how to draw Japanese with a font of your own in the
  embedded-fonts theme, through GraphCompose's font fallback chain, and lists the limits.

### Tests
- `HeadingKeepWithCodeDocxTest` and `TableRowPaginationDocxTest` pin where the DOCX marks blocks
  to stay together: a heading before a code block, quote, alert or table is marked to keep with it
  (`w:keepNext`) unless `PageTokens.keepHeadingWithNext` is off, and a body paragraph before a
  code block or a heading is not;
  every row of a table whose rows fit a page, and a short code block, quote or alert, is marked to
  stay on one page (`w:cantSplit`), while a code block or quote taller than a page is not marked,
  so Word may continue it on the next. A body row taller than a page is pinned there too: it gets
  a page of its own in the PDF and is not marked in the DOCX. `DocxLayoutSkippedTest` pins that a
  DOCX whose table header row is taller than a page has neither mark and is reported (see the
  header-row bullet under Fixed).
- `NativeDocxTableTest` pins each Markdown table as one native Word table: a row per Markdown row
  and a cell per column on a regular grid, only the header row marked to repeat, the column
  alignment, inline formatting, links and empty cells kept; a table in a quote fits inside the
  quote, and one in a list is indented and ends inside the page.
- `BenchmarkVisualRegressionTest` compares every page of the rendering benchmark, in the default
  light and dark themes, with a baseline image in `src/test/resources/visual-baselines`, through
  GraphCompose's `graph-compose-testing` (a new test-scope dependency; the library's runtime
  dependencies are unchanged). Baselines are rewritten on purpose with
  `-Dgraphcompose.visual.approve=true`, which is refused in CI, and reviewed in the pull request's
  diff. They show the benchmark's known defects as they render today.
- A second benchmark document, in `src/test/resources/markdown/features/`, covers what the first
  leaves out: `:::` blocks, `[TOC]`, emoji shortcodes, footnotes inside blocks, mixed scripts,
  unavailable images and a table row taller than a page. It is checked in PDF (default and
  embedded-fonts themes) and DOCX, with its diagnostics, strict mode and page baselines, and its
  known failures are listed as the first benchmark's are.
- `BuiltInFontFallbackTest` and `PdfFallbacksTest` pin the built-in fonts' PDF fallback: the face
  each character is drawn in (Fira Sans, Tinos, Cousine, Amiri) and that only Japanese is
  reported, a theme's own Helvetica family kept, footer text still `?` and reported, a table
  column wide enough for its widest Cyrillic word, a Latin-only PDF and every DOCX byte for byte
  as without the artifact, `EmbeddedFontsTheme` written as without the fallback, and a partial
  artifact keeping the families whose four faces open.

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
