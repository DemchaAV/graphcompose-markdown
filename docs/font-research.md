# Font research: covering the rendering benchmark

> **Note, 2026-12.** Part of this study has since shipped, so its opening paragraph below
> ("Nothing here is decided", "no code change") is out of date. The library adds
> `FontFamily.FIRA_SANS` and `FontFamily.LATO` next to `MONO_JETBRAINS`, and ships
> `EmbeddedFontsTheme.light()` and `.dark()`: the default theme in Fira Sans and JetBrains Mono.
> The fonts still come from the optional `graph-compose-fonts` 1.1.0, with no font file or
> dependency added. A theme that names a bundled family fails when it is built, with an
> `IllegalStateException` that names `io.github.demchaav:graph-compose-fonts`, if that artifact
> is not on the runtime classpath. The CLI still pins 1.0.0 and does not offer
> `EmbeddedFontsTheme`. The research below is kept as it was written; for the current use, see
> [theming.md](theming.md#rich-fonts-optional).
>
> **Arabic, 2026-12.** GraphCompose 2.6 added a font fallback chain on the family:
> `FontFamilyDefinition.withFallbacks(List<FontName>)` and `fallbacks()`, both marked `@Beta` in
> the engine (see [Font fallback](#font-fallback)). `EmbeddedFontsTheme` registers Fira Sans and
> JetBrains Mono again with `withFallbacks(List.of(FontName.AMIRI))`, so it draws Arabic in Amiri
> (option E below), in the same face as the text around it. The engine joins the letters, runs
> the words of a line right to left and keeps the PDF's text in logical order, except in inline
> code that mixes Latin and Arabic, which reads back reversed (an engine limit). Body
> paragraphs (in quotes, alerts and after a list item's first paragraph too), headings and table
> cells take the engine's automatic direction (`TextDirection.AUTO`, read off the first strong
> letter): one that opens with Arabic runs right to left, sits at the right edge (a table column
> with an explicit alignment keeps it) and ends with its full stop on the left, and its DOCX
> paragraph is marked `w:bidi`. A line that opens with Latin, such as "Arabic: …", stays left to
> right, and a document with no paragraph that opens right to left is drawn byte for byte as
> before (dates and PDF /ID aside). Limits: a list item's first paragraph stays left to right,
> marker on the left, because the engine's list has no direction, while a later paragraph of the
> same item follows its own first letter; a table keeps its column order, the first column at
> the left; and the first paragraph of a footnote, a table-of-contents entry and the
> front-matter title lines stay left to right. Lines that hold Arabic are 23.7 pt apart
> instead of 17.6 pt at 11 pt, and a table row one of whose cells holds it grows by about 6 pt.
> On the benchmark, the PDF grows by 3.7 KB (102,638 → 106,333 bytes, 11 pages either way) and
> the DOCX by 0.2 MB, for the one Amiri face it uses; a document that draws nothing in Amiri is
> unchanged, PDF and DOCX. The missing-character diagnostic follows the chain: a character Amiri
> draws is not reported, one no font of the chain draws still is. The default themes' fonts
> fall back to Amiri as well when the artifact is present (see the 2027-01 note below).
>
> **Built-in fonts, 2027-01.** With `graph-compose-fonts` on the classpath, the themes on the
> standard-14 fonts draw what those fonts lack in PDF: Helvetica falls back to Fira Sans, Times
> to Tinos, Courier to Cousine, and each then to Amiri, through the same fallback chain, in the
> same face. A bundled family joins a chain only when all four of its faces open, so with the
> CLI's 1.0.0 there is no Amiri and Arabic stays `?`. On the rendering benchmark in the default
> theme, the distinct characters drawn as `?` drop from 61 to 16, all Japanese and all still
> reported; the PDF keeps its 9 pages and grows from 36,967 to 47,418 bytes. A document the
> standard-14 fonts draw in full (WinAnsi) is written byte for byte as before, and a line with
> Cyrillic is about 3 pt taller, one with Arabic about 9 pt.
> Footer text and the DOCX get no chain; the DOCX is unchanged. Without the artifact nothing
> changes.
>
> **Japanese, 2026-12.** No bundled font has it, and the library ships none. A user adds their
> own font with the same fallback chain; see
> [Adding your own font for Japanese](#adding-your-own-font-for-japanese).

This page compares fonts for the characters the default themes cannot draw today, measured
against GraphCompose 2.5.3 as released on Maven Central. It recommends options and prices
each one. **Nothing here is decided, and nothing was added to the project**: no font file, no
dependency and no code change. Choosing a font, adding one, changing the version of the
`graph-compose-fonts` artifact or giving the CLI its own font set are separate decisions.

## The problem

The default themes map every text family to a PDF standard-14 font (Helvetica, Times,
Courier). Those fonts carry WinAnsi only. Everything else in
`src/test/resources/markdown/benchmark/rendering-benchmark.md` is drawn as `?` in the PDF
(since 2027-01, only without the `graph-compose-fonts` artifact: see the note above),
and a text extractor still returns the correct characters, because the engine keeps the source
text for extraction. Extracted text therefore proves nothing about what is drawn; this study
checks drawn glyph ids and page images instead.

The benchmark's non-ASCII code points, read from the unchanged file
(SHA-256 `f5440607cee15639d509e4a32d80b4fbd46cb30a576c02df7e5c877a49947cd3`):

| Group | Code points | Examples |
|---|---|---|
| Cyrillic | 25 | Russian and Ukrainian letters, including `і` `ї` |
| Symbols | 18 | `£ © ® ± × ß ä ö ÷ — € ₴ ™ ← → ≠ ≤ ≥` |
| Japanese | 16 | 8 kana, `。` and 7 ideographs (`日本語 … 編集`) |
| Arabic | 14 | letters of `إنشاء المستندات وتنسيق النصوص` |
| Emoji | 5 | `🚀 ✅ ⚠ 📄 💻` (plus the variation selector U+FE0F, which selects a presentation and is left out of the `cmap` counts) |

Base-14 Helvetica can draw 12 of the 18 symbols (all but `₴ ← → ≠ ≤ ≥`, which are outside
WinAnsi) and nothing in the other groups.

## How it was measured

A throw-away prototype outside the repository, repeatable from its own commands:

1. **Sources.** Every font file was downloaded from its project's own GitHub releases, from
   the Google Fonts repository, or (the bundled set) from the `graph-compose-fonts` JARs on
   Maven Central. URL, version, licence, SHA-256 and size are listed in
   [Sources and licences](#sources-and-licences).
2. **Coverage from `cmap`.** fontTools reads each face's best `cmap` and counts the benchmark's
   code points per group, every face separately. The check was first run on one code point known
   to be present (`A`, `ж` in Noto Sans Regular) and one known to be missing (`あ`); with the
   expected answers flipped it fails, as it must. For Arabic it also counts the 125 Arabic
   Presentation Forms-B letters (U+FE80–U+FEFC): the PDF backend joins Arabic letters by mapping
   them to those code points, because PDFBox does not execute OpenType `GSUB`. A font without
   them draws every letter isolated.
3. **Rendering through GraphCompose 2.5.3.** A probe document with the benchmark's own lines in
   all four faces (regular, bold, italic, bold italic), plus a right-to-left Arabic paragraph, a
   long Japanese paragraph and a wrapping Latin paragraph, was rendered to PDF and DOCX for every
   candidate, through the public API only (`FontFamilyDefinition.files(...)`, or a bundled
   `FontName` for the `graph-compose-fonts` families).
4. **What the PDF draws.** PyMuPDF lists the embedded font programs and every drawn glyph id. A
   character counts as drawn only if its glyph is neither `.notdef` nor the font's `?` glyph.
   This check also passes its own known-good and known-bad cases (Cyrillic in Noto Sans; Japanese
   and Arabic in Helvetica) and fails with them flipped. Arabic and Japanese were also checked on
   page images.
5. **What the DOCX holds.** The OOXML parts were read directly: run fonts, `word/fontTable.xml`
   and `word/fonts/*`. Microsoft Word and LibreOffice were not started for this study.
6. **Line height.** Taken from `DocumentSession.layoutSnapshot(...)` typography lines at 11 pt,
   with no extra line spacing. The library adds its own spacing on top of this value.

The PDF probe's symbol line holds 17 of the 18 symbols (it has no `ä`), and its emoji line counts
U+FE0F as a character, so the drawn counts below are out of 17 × 4 = 68 symbols and 6 × 4 = 24
emoji characters.

## Coverage

### Candidates outside the bundled set

Counts are code points covered, per face. A face the project does not publish is marked "—".

| Family | Faces published | Cyrillic /25 | Symbols /18 | Japanese /16 | Arabic /14 (forms /125) | Emoji /5 |
|---|---|---|---|---|---|---|
| Noto Sans 2.015 | R B I BI | 25 | 13 (no `← → ≠ ≤ ≥`) | 0 | 0 | 0 |
| Noto Sans Mono 2.014 | R B; I, BI — | 25 | 18 | 0 | 0 | 0 |
| Noto Naskh Arabic 2.021 | R B; I, BI — | 0 | 11 | 0 | 14 (125) | 0 |
| Noto Sans Arabic 2.013 | R B; I, BI — | 0 | 11 | 0 | 14 (125) | 0 |
| Noto Sans CJK JP 2.004 (static, CFF) | R B | 23 (no `і ї`) | 17 (no `₴`) | 16 | 0 | 1 (`⚠`) |
| Noto Sans JP 2.004 (variable) | one file, `wght` 100–900 | 23 | 17 | 16 | 0 | 1 |
| Noto Sans Symbols 2 2.008 | R | 0 | 11 | 0 | 0 | 2 (`⚠ 💻`) |
| Noto Emoji 3.002 (monochrome, variable) | one file | 0 | 3 | 0 | 0 | 5 |
| Noto Color Emoji 2.051 (CBDT bitmaps) | one file | 0 | 3 | 0 | 0 | 5 |
| DejaVu Sans 2.37 | R B I BI | 25 | 18 | 0 | R, B: 14 (125); I, BI: 0 | 1 (`⚠`) |
| IBM Plex Sans 3.006 | R B I BI | 25 | 18 | 0 | 0 | 0 |
| IBM Plex Sans Arabic 1.101 | R B; I, BI — | 0 | 18 | 0 | 14 (125) | 0 |
| IBM Plex Sans JP 1.001 | R B; I, BI — | 23 (no `і ї`) | 15 (no `₴ ≤ ≥`) | 16 | 0 | 0 |
| BIZ UDPGothic 1.05 | R B; I, BI — | 25 | 17 (no `₴`) | 16 | 0 | 0 |
| Vazirmatn 33.003 | R B; I, BI — | 0 | 15 | 0 | 14 (125) | 0 |
| Amiri 1.003 | R B I BI | 0 | 11 | 0 | 14 (125) | 0 |

No single family covers all five groups. The best single families reach three: DejaVu Sans
(Cyrillic, symbols, Arabic in regular and bold only) and BIZ UDPGothic (Cyrillic, 17 of 18
symbols, Japanese).

### The bundled set (`graph-compose-fonts`)

Measured on the faces inside the JARs from Maven Central. Every family below publishes all four
faces unless noted.

| Bundled family | Cyrillic /25 | Symbols /18 | Japanese /16 | Arabic /14 (forms) | In 1.0.0 |
|---|---|---|---|---|---|
| Lato, Fira Sans, Fira Sans Condensed, Carlito, Alegreya Sans, Andika (sans) | 25 | 18 | 0 | 0 | yes |
| Tinos, Gentium Plus, IBM Plex Serif, Spectral (serif) | 25 | 18 | 0 | 0 | yes |
| Cousine, IBM Plex Mono, JetBrains Mono (mono) | 25 | 18 | 0 | 0 | yes |
| Arsenal | 25 | 15 | 0 | 0 | yes |
| PT Sans, PT Serif, Ubuntu | 25 | 16 | 0 | 0 | yes |
| Gothic A1 (R B only) | 25 | 18 | 9 (8 kana and `。`) | 0 | **no** |
| Amiri | 0 | 11 | 0 | 14 (125) | **no** |
| The other 16 families (David Libre: R B; Noto Sans Armenian and Georgian: R only) | 0 | 11–18 | 0 | 0 | 13 of 16 |

JetBrains Mono also carries `⚠`. No bundled family carries Japanese ideographs or any of the
other four emoji.

## What the PDF and the DOCX get

### Drawn glyphs (PDF)

Measured on the rendered probe documents; "drawn" counts characters whose glyph is neither
`.notdef` nor `?`, over all four faces.

| Candidate | Cyrillic | Symbols | Japanese | Arabic (LTR line + RTL paragraph) | Emoji |
|---|---|---|---|---|---|
| Helvetica (today's default) | 0 % | 44 of 68 | 0 % | 0 % | 0 % |
| Lato, Fira Sans, Carlito, Tinos (bundled) | 100 % | 100 % | 0 % | 0 % | 0 % |
| JetBrains Mono (bundled) | 100 % | 100 % | 0 % | 0 % | `⚠` only |
| Noto Sans | 100 % | 48 of 68 | 0 % | 0 % | 0 % |
| IBM Plex Sans | 100 % | 100 % | 0 % | 0 % | 0 % |
| DejaVu Sans | 100 % | 100 % | 0 % | regular, bold: 100 %; italic faces: 0 % | `⚠` and U+FE0F only |
| Amiri (bundled 1.1.0), Noto Naskh Arabic, Noto Sans Arabic, IBM Plex Sans Arabic, Vazirmatn | 0 % | IBM Plex Sans Arabic 100 %, others partial | 0 % | 100 % | 0 % |
| IBM Plex Sans JP, BIZ UDPGothic, Noto Sans JP (variable) | 344–356 of 356 | partial | 100 % | 0 % | `⚠` only in Noto Sans JP |
| Gothic A1 (bundled 1.1.0) | 100 % | 100 % | 126 of 217 (kana) | 0 % | 0 % |

On the page images, Arabic is joined and in right-to-left order in every Arabic-capable family,
including the run inside a left-to-right line. Japanese is drawn in all three Japanese families;
in IBM Plex Sans JP and BIZ UDPGothic the Cyrillic letters come out full-width (widely spaced).

Faces a family does not publish are not invented: a registered family without an italic draws
its italic text in the upright face, and DejaVu Sans italic, which has no Arabic, drew Arabic
as `?`.

### Fonts that GraphCompose 2.5.3 cannot load or draw as is

| Font | What happened |
|---|---|
| Noto Sans CJK JP (static OTF) | The render fails: `True Type fonts using CFF outlines are not supported`. The static Noto CJK faces measured here (JP Regular and Bold) use CFF outlines. |
| Noto Sans JP (variable TTF) | Renders, but the PDF embeds `NotoSansJP-Thin`: the backend draws the default instance of a variable font, and this one defaults to weight 100. |
| Noto Color Emoji (CBDT) | The render fails: `'loca' table is mandatory`. Colour bitmap fonts have no outlines to embed. |
| Noto Emoji (monochrome) | The render fails: `could not find the glyphId for the character: ?`. The font has no `?`, and the engine replaces every character a font lacks with `?`, so a font without `?` cannot be used for text that contains anything it lacks. A run holding only emoji (with their spaces and U+FE0F, which the font has), set next to a Noto Sans run, rendered all five benchmark emoji, monochrome. |

### Font programs and file sizes

The probe document is one A4 page holding the same text in four faces.

| Candidate | PDF bytes | PDF font programs | DOCX bytes | DOCX embedded font parts |
|---|---|---|---|---|
| Helvetica | 1,852 | none (standard-14, named only) | 3,648 | none (named only) |
| Lato (bundled) | 59,439 | 4 subsets, 20–22 KB each | 1,400,971 | 4 faces, 2,734,376 bytes |
| Noto Sans | 51,943 | 4 subsets, 16–18 KB | 1,626,129 | 4 faces, 3,362,356 bytes |
| IBM Plex Sans | 46,313 | 4 subsets, 16–18 KB | 380,545 | 4 faces, 846,492 bytes |
| DejaVu Sans | 61,516 | 4 subsets, 17–20 KB | 1,390,909 | 4 faces, 2,741,468 bytes |
| Amiri (bundled 1.1.0) | 43,371 | 4 subsets, 13–16 KB | 828,452 | 4 faces, 1,682,820 bytes |
| Vazirmatn | 33,914 | subsets, 8–9 KB | 278,180 | 491,576 bytes |
| IBM Plex Sans JP | 44,577 | subsets, 13–14 KB | 6,127,358 | 9,575,720 bytes |
| BIZ UDPGothic | 60,054 | subsets, 19–20 KB | 12,130,630 | 18,620,560 bytes |
| Noto Sans JP (variable) | 40,054 | subsets of the Thin instance | 23,458,845 | 38,359,600 bytes |

- **PDF:** every registered or bundled family is embedded as a subset (Type 0, TrueType
  outlines). In these one-page probes a face cost 5–26 KB, whatever the size of the font file; a subset
  grows with the number of glyphs a document uses.
- **DOCX:** the font is named in the default style (`styles.xml`) and the font table, and the whole font file of
  every face slot is embedded (`word/fonts/*.odttf`, `embedTrueTypeFonts` on). There is no
  subsetting. A family that publishes only regular and bold fills the italic slots with those
  files again, so BIZ UDPGothic's two 4.6–4.7 MB files are embedded twice. A document therefore
  works on a machine without the font, at the cost of the full files. A standard-14 font is
  only named, and the reader's own substitute is used. All the probe text, including the
  Japanese, Arabic and emoji, is kept as text in `word/document.xml`. How Word draws characters
  missing from the embedded font was not checked, because Word was not started.

### Line height

The font's own line height at 11 pt, as `layoutSnapshot` reports it: ascender + descender from
`hhea`. GraphCompose 2.5.3 does not add the font's line gap (Tinos and Gothic A1, the two faces in this table
with a non-zero gap, measure without it). It changes
every text block, table row and list item that uses the font, so a new default font moves the
spacing of cells, code and lists.

| Font | Line at 11 pt | Change |
|---|---|---|
| Helvetica / Times / Courier (today) | 10.18 / 9.90 / 8.65 pt | — |
| Lato, Fira Sans | 13.20 pt | +30 % against Helvetica |
| Carlito | 13.43 pt | +32 % |
| DejaVu Sans | 12.81 pt | +26 % |
| IBM Plex Sans | 14.30 pt | +40 % |
| Noto Sans | 14.98 pt | +47 % |
| Tinos | 12.18 pt | +23 % against Times |
| Cousine | 12.46 pt | +44 % against Courier |
| IBM Plex Mono | 14.30 pt | +65 % |
| JetBrains Mono | 14.52 pt | +68 % |
| Noto Sans Mono | 14.98 pt | +73 % |
| BIZ UDPGothic / Gothic A1 | 11.00 pt | +8 % |
| Noto Sans JP | 15.93 pt | +56 % |
| IBM Plex Sans JP, IBM Plex Sans Arabic | 16.50 pt | +62 % |
| Vazirmatn | 17.19 pt | +69 % |
| Noto Naskh Arabic | 18.73 pt | +84 % |
| Amiri | 19.34 pt | +90 % |
| Noto Sans Arabic | 23.23 pt | +128 % |

## Font fallback

GraphCompose 2.5.3 has **no font fallback**. Neither the generated API reference (authoring,
backends, extension SPI) nor a probe shows one: with Noto Sans, IBM Plex Sans JP and Noto Naskh
Arabic all registered in one session, a paragraph set in Noto Sans still drew its Japanese and
Arabic as `?` (0 of 16 and 0 of 26 drawn). The engine's own tests say the same ("the engine has
no fallback chain anywhere").

What works without fallback, through the public API, is naming the family per run: the same
line built from inline runs, each in the family that carries it, drew 16 of 16 Japanese and 26 of
26 Arabic characters. So mixed-script text needs one of:

- **A fallback chain in the engine.** A change in GraphCompose itself, which needs its own
  approval. It would also serve every other user of the engine.
- **Per-run family selection in this library.** The inline renderer would split text by script
  and name a family per run. This repeats work the engine would be the right owner of. It also
  needs a public way to say which family covers which script, because a theme's text families
  are today a closed `FontFamily` enum (`SANS`, `SERIF`, `MONO`, `MONO_JETBRAINS`).

**Since GraphCompose 2.6** the engine has the first of these: a family names its fallbacks
(`FontFamilyDefinition.withFallbacks(...)`, `FontFamilyDefinition.Builder.fallback(...)`,
`FontLibrary.registerFallbacks(...)`, all `@Beta`), and a character the family cannot draw is drawn
in the first family of the chain that can, in the same face. The chain is per family, is not
followed transitively, and a later registration of a family replaces its chain. The PDF and DOCX
backends follow it. `EmbeddedFontsTheme` uses it for Arabic, and the built-in-font themes, in
PDF only, for what their fonts lack (see the notes at the top).

`LayoutTypographySnapshot.fontSubstituted()` is not a glyph check: it describes face
substitution and stayed `false` in every probe, including those where glyphs were replaced by
`?`. The engine reports replaced glyphs only in its log (`glyph.missing`).

### Adding your own font for Japanese

No bundled font draws Japanese in full (Gothic A1 in `graph-compose-fonts` has kana but no
kanji), and the library ships no Japanese font. A user who has a font for it adds it to the
embedded-fonts theme with public API alone, with `graph-compose-fonts` 1.1.0 or later (the first
with Amiri): register the font as a family, then register Fira Sans and JetBrains Mono again
with a fallback chain that ends in it. Text and headings then
draw a character Fira Sans lacks in Amiri when Amiri has it, otherwise in your font; code does
the same after JetBrains Mono. The same steps serve any other script your font covers.

```java
static MarkdownTheme withUserFont(MarkdownTheme base, String family, Path regular, Path bold) {
    FontName userFont = FontName.of(family);
    List<FontName> chain = List.of(FontName.AMIRI, userFont); // restate Amiri: the chain is replaced
    MarkdownTheme.Builder theme = MarkdownTheme.builder(base)
            .fontFamily(FontFamilyDefinition.files(userFont, regular).boldPath(bold).build());
    for (FontFamilyDefinition bundled : DefaultFonts.googleFamilies()) {
        if (bundled.name().equals(FontName.FIRA_SANS) || bundled.name().equals(FontName.JETBRAINS_MONO)) {
            theme.fontFamily(bundled.withFallbacks(chain));
        }
    }
    return theme.build();
}
```

```java
MarkdownTheme theme = withUserFont(EmbeddedFontsTheme.light(), "Your Font",
        Path.of("fonts/YourFont-Regular.ttf"), Path.of("fonts/YourFont-Bold.ttf"));
MarkdownComposer.create(theme).render(markdown).writePdf(Path.of("out.pdf"));
```

`FontFamilyDefinition`, `FontName` and `DefaultFonts` are GraphCompose's
(`com.demcha.compose.font`); `withFallbacks` is marked `@Beta` in the engine, so its contract may
still change. `JapaneseUserFontTest` runs the method above, and fails if this copy of it and the one the
test runs differ. Limits:

- **Restate `FontName.AMIRI`.** A later registration of a family replaces its chain, so a chain
  without Amiri turns the theme's Arabic back into `?`.
- **One face per file: TTF or OTF, not a `.ttc` collection.** The engine refuses a collection
  when it draws (`'head' table is mandatory`); extract the face you want into a file of its own.
- **Give the bold file.** Without it, bold text is drawn in the regular face. The DOCX embeds the
  whole file once for each face the document uses, also when faces share one file: with a
  regular and a bold file, italic text embeds the regular file a second time. A CJK font of
  several megabytes per file shows this in the DOCX size; the PDF embeds only the glyphs used.
- **Line breaks.** The engine breaks a line at spaces only. A run of Japanese with no space is
  broken between its letters only when it is wider than a line, so a phrase that follows other
  text on a line moves whole to the next line and leaves the line before it short. Line-start
  and line-end rules for Japanese punctuation are not applied.
- **What your font lacks is still reported.** A character none of Fira Sans (or JetBrains Mono),
  Amiri and your font draws is drawn as `?` and reported as a missing glyph, and strict mode
  refuses it. Footer text is drawn without the chain.

The test uses no Japanese font: it registers Gothic A1 from `graph-compose-fonts` (OFL), which is
not a Japanese font but draws every hiragana and katakana letter and no kanji, as the user's
font from files. Kana are then drawn in it and wrap, and a kanji is still reported. A document
without Japanese gives the same PDF text and pages as the embedded-fonts theme alone, and the
same DOCX but for the font itself: a bulleted or task list may make the DOCX embed your font
whole for the list markers `◦ ▪ ☐ ☑`, which Fira Sans lacks (about 2.3 MB for Gothic A1), and
then its font table also lists your font. No text or list level names it.

### Using a font for body text without an API change

A theme can register extra families (`MarkdownTheme.Builder.fontFamily(...)`), but body, heading
and code text can only name a `FontFamily` constant. One route needs no API change: registering
a family under the standard-14 name `Helvetica`. In a probe through the library's public theme
API, body text, bold, italic, headings and a table cell were all drawn in Noto Sans (72 of 72
Cyrillic characters). This is undocumented engine behaviour rather than a contract, and the DOCX
then embeds Noto Sans under the name "Helvetica", which can clash with a real Helvetica on the
reader's machine. It is a workaround, not a recommendation.

## `graph-compose-fonts` 1.0.0 and 1.1.0

The library declares `graph-compose-fonts` 1.1.0 (optional); the CLI pins 1.0.0.

- The 120 font files of 1.0.0 are byte-identical in 1.1.0, and the JARs on Maven Central match
  the engine tags `fonts-v1.0.0` and `fonts-v1.1.0` file for file.
- 1.1.0 adds ten files: Amiri (four faces), David Libre (two), Gothic A1 (two), Noto Sans
  Armenian and Noto Sans Georgian (regular only), plus a `graph-compose-fonts.properties` that
  states the artifact's version. The JAR grows from 17,414,530 to 20,057,252 bytes
  (+2,642,722).
- With 1.0.0 on the classpath, `FontName.AMIRI`, `GOTHIC_A1`, `NOTO_SANS_GEORGIAN` and
  `NOTO_SANS_ARMENIAN` fail with `Bundled font resource not found … predates 1.1.0`. That is why
  these families cannot be loaded with the CLI's set. The files of the families in 1.0.0 are
  byte-identical in both; the five rendered with both versions (Lato, Fira Sans, Carlito, Tinos,
  JetBrains Mono) gave PDF and DOCX files of identical size.

## Emoji

The library already draws emoji through its own route: a `:shortcode:` resolves to a
theme-supplied image or to a vector glyph from the optional `graph-compose-emoji` artifact, and
otherwise stays readable text. Unicode emoji typed into the text (as in the benchmark) do not
take that route; they go to the text font and become `?`. On 2.5.3 the colour font cannot be
loaded. The monochrome Noto Emoji draws the five emoji only in a run of its own: any character
the font lacks breaks the render (see above), so it needs the same per-run selection as
Japanese or Arabic, and it draws black outlines, not colour. Mapping Unicode emoji onto the
existing vector route needs no font at all and keeps colour.

## Options and their cost

All prices are measured above. "Dependency" means what a user of the library must have on the
classpath.

| Option | Covers | Dependency and size | Licence | Layout change | Also needed |
|---|---|---|---|---|---|
| **A. Keep base-14, diagnose** | Latin-1 only | none | — | none | A diagnostic for every replaced character. The engine already logs `glyph.missing … replaced='?'`, but only once per font and code point in a JVM and only through the log, not the API. Content in other scripts stays lost. |
| **B. A bundled 1.1.0 family for text and code** (for example Lato or Fira Sans, with JetBrains Mono, IBM Plex Mono or Cousine for code) | Cyrillic, all symbols, four faces | `graph-compose-fonts` 1.1.0, already an optional dependency (20.1 MB JAR). PDF +15–25 KB per face used; DOCX file +0.25–1.4 MB per family (embedded parts 0.56–2.7 MB) | OFL 1.1 (Lato, Fira, Plex, JetBrains); Apache 2.0 (Cousine, Tinos) | Body line +30 % (Lato), code line +44–68 % | A public way for a theme to name a bundled family for body text and headings, or the undocumented override above. Code can already use JetBrains Mono through `FontFamily.MONO_JETBRAINS` (`BundledFonts.jetBrainsMonoCode`); in the engine probe the bundled JetBrains Mono family drew separate bold and italic faces. Either making the artifact non-optional or documenting that users must add it. |
| **C. Noto Sans (+ Noto Sans Mono)** | Cyrillic; 13 of 18 symbols | New resource, not on Maven Central: 3.4 MB (four faces) + 1.2 MB mono | OFL 1.1 | Body +47 %, code +73 % | A second family for `← → ≠ ≤ ≥`, so per-run selection or engine fallback |
| **D. DejaVu Sans** | Cyrillic, symbols, Arabic (upright faces only), `⚠` | New resource: 2.7 MB | Bitstream Vera licence (permissive, not OFL) | Body +26 % | No Japanese; italic Arabic still lost |
| **E. Arabic: Amiri** | Arabic, joined and right to left, four real faces | Already in `graph-compose-fonts` 1.1.0. DOCX file +0.8 MB when used | OFL 1.1 | Arabic lines +90 % | Fallback or per-run selection (Amiri has no Cyrillic). The CLI on 1.0.0 cannot load it. |
| **E′. Arabic alternatives** | as E, regular and bold only | New resource: Vazirmatn 0.25 MB, IBM Plex Sans Arabic 0.48 MB, Noto Naskh Arabic 0.62 MB, Noto Sans Arabic 0.57 MB | OFL 1.1 | +62 % to +128 % | as E |
| **F. Japanese: IBM Plex Sans JP** | Japanese; regular and bold | New resource, not on Maven Central: 4.8 MB (two faces). DOCX file +6.1 MB per document | OFL 1.1 | +62 % | Fallback or per-run selection (no `і ї ₴ ≤ ≥`). Cyrillic drawn full-width. |
| **F′. Japanese: BIZ UDPGothic** | Japanese, Cyrillic, 17 of 18 symbols; regular and bold | New resource: 9.3 MB. DOCX file +12.1 MB per document | OFL 1.1 | +8 % | as F (no `₴`) |
| **G. Noto CJK** | — | not usable with GraphCompose 2.5.3 (CFF outlines; the variable font draws Thin) | OFL 1.1 | — | An engine change |
| **H. Emoji font** | monochrome Noto Emoji: the five emoji, black outlines | New resource: 2.0 MB. Colour (CBDT) font: not loadable with GraphCompose 2.5.3 | OFL 1.1 | not measured | Per-run selection: the font breaks the render on any character it lacks. The library's own vector route needs no font and keeps colour. |

## Recommendation

For the decision on fonts, in order of cost:

1. **Cyrillic and symbols: option B.** A family from `graph-compose-fonts` 1.1.0 covers both
   groups in all four faces with no new artifact, keeps PDFs small and has the clearest licences.
   Noto Sans (C) is the weaker choice here: it lacks five of the benchmark's symbols and would
   need a second family from the first day. The cost to accept: about 30 % taller body lines and
   up to 68 % taller code lines, so cell, code and list spacing must be checked again with the
   chosen font, and a public way to name the family for body text and headings (code can already
   use `MONO_JETBRAINS`).
2. **Arabic: option E (Amiri).** It is already published in the artifact the library uses,
   joins correctly in all four faces, and adds nothing to download. It needs fallback or
   per-run selection, and the CLI needs `graph-compose-fonts` 1.1.0 to load it.
3. **Japanese: option F (IBM Plex Sans JP), if Japanese is to be supported by default.** It is
   the smallest usable TrueType family, but it is not on Maven Central, and its full embedding
   adds about 6 MB to every DOCX that uses it. The alternative is to ship no Japanese font and
   document how a user registers their own.
4. **Mixed scripts: fallback belongs in the engine.** Every option except A needs a way to give
   each run a family that carries its characters. An engine fallback chain serves PDF and DOCX
   alike and avoids a script splitter in this library; per-run selection here works with the
   2.5.3 API but repeats engine work and needs a public API.
5. **Emoji: no font.** Route Unicode emoji to the existing vector route, which already draws
   them in colour; the monochrome font (H) would need per-run selection and draws no colour.

Engine limits found on the way, reported here and not worked around: no font fallback; static
CFF (OTF) fonts cannot be loaded; variable fonts are drawn at their default instance; colour
emoji fonts cannot be loaded; a font without `?` breaks the render instead of substituting;
and DOCX embeds whole font files without subsetting. Also unchecked: a long Japanese paragraph
was moved as a whole to a new line before it was broken inside, which suggests no line-break
opportunities between ideographs.

## Sources and licences

Licence texts are linked, not copied.

| Font | Source (as downloaded) | SHA-256 of the download | Bytes | Licence |
|---|---|---|---|---|
| Noto Sans 2.015 | [NotoSans-v2.015.zip](https://github.com/notofonts/latin-greek-cyrillic/releases/download/NotoSans-v2.015/NotoSans-v2.015.zip) | `0c34df072a3fa7efbb7cbf34950e1f971a4447cffe365d3a359e2d4089b958f5` | 117,491,253 | [OFL 1.1](https://github.com/notofonts/latin-greek-cyrillic/blob/main/OFL.txt) |
| Noto Sans Mono 2.014 | [NotoSansMono-v2.014.zip](https://github.com/notofonts/latin-greek-cyrillic/releases/download/NotoSansMono-v2.014/NotoSansMono-v2.014.zip) | `090cf6c5e03f337a755630ca888b1fef463e64ae7b33ee134e9309c05f978732` | 31,592,998 | [OFL 1.1](https://github.com/notofonts/latin-greek-cyrillic/blob/main/OFL.txt) |
| Noto Naskh Arabic 2.021 | [NotoNaskhArabic-v2.021.zip](https://github.com/notofonts/arabic/releases/download/NotoNaskhArabic-v2.021/NotoNaskhArabic-v2.021.zip) | `6c050ab9bd087d69b733c505a7576e60c528c2f33cd7b91005a5bd7da4514032` | 2,922,060 | [OFL 1.1](https://github.com/notofonts/arabic/blob/main/OFL.txt) |
| Noto Sans Arabic 2.013 | [NotoSansArabic-v2.013.zip](https://github.com/notofonts/arabic/releases/download/NotoSansArabic-v2.013/NotoSansArabic-v2.013.zip) | `1301aceaea84c501cf2e6dcfb3182e2328c8eae5725817fcb239672bda7154f1` | 18,777,381 | [OFL 1.1](https://github.com/notofonts/arabic/blob/main/OFL.txt) |
| Noto Sans Symbols 2 2.008 | [NotoSansSymbols2-v2.008.zip](https://github.com/notofonts/symbols/releases/download/NotoSansSymbols2-v2.008/NotoSansSymbols2-v2.008.zip) | `346c930bbe8eb946701a05c54e9c11a2094dee1d93c387bf1771c0a3e335688f` | 2,331,441 | [OFL 1.1](https://github.com/notofonts/symbols/blob/main/OFL.txt) |
| Noto Sans CJK JP 2.004 | [06_NotoSansCJKjp.zip](https://github.com/notofonts/noto-cjk/releases/download/Sans2.004/06_NotoSansCJKjp.zip) | `bf5b26feb83ee02533d4eb4a127bd90ed9d42bdd7ca7cb6e4030b2f21ef55cc5` | 94,832,242 | [OFL 1.1](https://github.com/notofonts/noto-cjk/blob/main/Sans/LICENSE) |
| Noto Sans JP 2.004 (variable) | [Google Fonts: NotoSansJP[wght].ttf](https://github.com/google/fonts/tree/main/ofl/notosansjp) | `c2f3b4d463500a2ddcd3849cded1fceeb9fd6d1c32e6cbecd568453ba50fc68f` | 9,589,900 | [OFL 1.1](https://github.com/google/fonts/blob/main/ofl/notosansjp/OFL.txt) |
| Noto Color Emoji 2.051 | [NotoColorEmoji.ttf at v2.051](https://github.com/googlefonts/noto-emoji/tree/v2.051/fonts) | `72a635cb3d2f3524c51620cdde406b217204e8a6a06c6a096ff8ed4b5fd6e27b` | 10,673,480 | [OFL 1.1](https://github.com/googlefonts/noto-emoji/blob/v2.051/fonts/LICENSE) |
| Noto Emoji 3.002 | [Google Fonts: NotoEmoji[wght].ttf](https://github.com/google/fonts/tree/main/ofl/notoemoji) | `de6c18832938afc99caf132b39d6a30a19bac7f2e812e28db2535b4608d27551` | 1,982,596 | [OFL 1.1](https://github.com/google/fonts/blob/main/ofl/notoemoji/OFL.txt) |
| DejaVu Sans 2.37 | [dejavu-fonts-ttf-2.37.zip](https://github.com/dejavu-fonts/dejavu-fonts/releases/download/version_2_37/dejavu-fonts-ttf-2.37.zip) | `7576310b219e04159d35ff61dd4a4ec4cdba4f35c00e002a136f00e96a908b0a` | 5,522,795 | [Bitstream Vera / DejaVu licence](https://github.com/dejavu-fonts/dejavu-fonts/blob/master/LICENSE) |
| Amiri 1.003 | [Amiri-1.003.zip](https://github.com/aliftype/amiri/releases/download/1.003/Amiri-1.003.zip) | `81af0aff7d2086d8af24cea7202f7546130997982534691373485cd96744d05e` | 1,033,533 | [OFL 1.1](https://github.com/aliftype/amiri/blob/main/OFL.txt) |
| IBM Plex Sans 3.006 | [ibm-plex-sans.zip (@ibm/plex-sans@1.3.6)](https://github.com/IBM/plex/releases/download/%40ibm%2Fplex-sans%401.3.6/ibm-plex-sans.zip) | `a52bd405930040a6bfdb5c8aff67f1b7205538999986e2186d8f8895ca6a5de1` | 10,159,915 | [OFL 1.1](https://github.com/IBM/plex/blob/master/LICENSE.txt) |
| IBM Plex Sans Arabic 1.101 | [Google Fonts: ibmplexsansarabic](https://github.com/google/fonts/tree/main/ofl/ibmplexsansarabic) (Regular, Bold) | R `6f611412270a132bbac838da9259d4c68569b4175f3b3b8fa3fa36a30b56dab9`, B `691e0c891a38637ae6bbdb69700f8042cb0724a137bee615068ffdb92244f61f` | 235,924 + 246,992 | [OFL 1.1](https://github.com/google/fonts/blob/main/ofl/ibmplexsansarabic/OFL.txt) |
| IBM Plex Sans JP 1.001 | [Google Fonts: ibmplexsansjp](https://github.com/google/fonts/tree/main/ofl/ibmplexsansjp) (Regular, Bold) | R `372f8bba95f386856ae435dc0e69f08db1cac29bed513d99171a0ae2d307ba2a`, B `bd8a98b9b55c9ea3f0fa1ed094c15981788cc9a41b0357f4453014fd1d44da19` | 2,396,484 + 2,391,376 | [OFL 1.1](https://github.com/google/fonts/blob/main/ofl/ibmplexsansjp/OFL.txt) |
| BIZ UDPGothic 1.05 | [release v1.05](https://github.com/googlefonts/morisawa-biz-ud-gothic/releases/tag/v1.05) (Regular, Bold) | R `a8e73ddd5a208b2bef62c2846a87c173cd7aae101725044d9e723d361093d7db`, B `91e6e67841a04533e893885de3643333a803e35242d8b60e343107f506ac5bfa` | 4,669,688 + 4,640,592 | [OFL 1.1](https://github.com/googlefonts/morisawa-biz-ud-gothic/blob/main/OFL.txt) |
| Vazirmatn 33.003 | [vazirmatn-v33.003.zip](https://github.com/rastikerdar/vazirmatn/releases/download/v33.003/vazirmatn-v33.003.zip) | `0a9afd41967e6f57096a56a181a23f81a2b999b62f1f2a4e4b26736580854fdb` | 13,047,191 | [OFL 1.1](https://github.com/rastikerdar/vazirmatn/blob/master/OFL.txt) |
| `graph-compose-fonts` 1.0.0 | Maven Central, `io.github.demchaav:graph-compose-fonts:1.0.0` (SHA-1 matches Central's) | `70fbc23f89394768f008da7044723cf9e8d95cf918b7bc80b1b4904c5d7e42a5` | 17,414,530 | per family, inside the JAR (OFL 1.1; Apache 2.0 for Cousine and Tinos) |
| `graph-compose-fonts` 1.1.0 | Maven Central, `io.github.demchaav:graph-compose-fonts:1.1.0` (SHA-1 matches Central's) | `4de30ffdaed6daf6e69ba40973c5d868ddf118dcb2c2fbcef626366b6806fc37` | 20,057,252 | as above |

Size of the faces used from each download (regular, bold, italic, bold italic where published):

| Family | Bytes per face |
|---|---|
| Noto Sans | 825,628 · 838,072 · 845,312 · 853,344 |
| Noto Sans Mono | 596,428 · 610,908 |
| Noto Naskh Arabic | 291,980 · 325,232 |
| Noto Sans Arabic | 271,652 · 298,372 |
| Noto Sans CJK JP (OTF) | 16,467,736 · 17,032,620 |
| DejaVu Sans | 757,076 · 705,684 · 635,416 · 643,292 |
| IBM Plex Sans | 207,768 · 207,396 · 215,392 · 215,936 |
| Amiri 1.003 (upstream) | 437,780 · 414,560 · 437,128 · 410,776 |
| Amiri 1.002 (bundled in 1.1.0) | 1,682,820 for the four faces |
| Vazirmatn | 122,752 · 123,036 |
| Lato / Fira Sans / JetBrains Mono / IBM Plex Mono / Cousine (bundled) | 2,734,376 / 1,925,976 / 1,108,400 / 561,796 / 1,147,524 for the four faces |

The files were downloaded on 2026-12-01; the Google Fonts files came from the `main` branch at
that date.
