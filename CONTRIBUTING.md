# Contributing

Thanks for your interest in graphcompose-markdown! This document covers the build, the
branch workflow and the commit conventions.

## Prerequisites

- **JDK 17+** (the build enforces a Java 17 baseline).
- No global Maven needed — use the bundled wrapper (`./mvnw`, `mvnw.cmd` on Windows).

## Build & test

```bash
./mvnw -B -ntp clean verify                    # compile + run the full test suite
./mvnw -B -ntp clean verify javadoc:javadoc    # + the Javadoc gate (run before a PR)
./mvnw -B -ntp test -Dtest=YourTest            # a single test
```

The suite includes fixture-driven smoke tests over `src/test/resources/markdown/`
(each fixture must parse, render to a non-empty multi-page PDF, and carry its expected
text). `SamplePdfGenerationTest` and `ThemePacksTest` also write PDFs and PNGs into the
gitignored `preview/` directory, for eyeballing output locally.

### The README previews and the manual

The README's preview images under `assets/readme/` come from three opt-in tests that write
them in place. Run them in this order, because page 4 of the showcase embeds
`theme-github-dark.png`:

```bash
./mvnw test -Dtest=ThemePacksTest#regeneratesTheReadmeThemePreviews -Dgcmd.regenerateThemePreviews=true -pl .
./mvnw test -Dtest=SamplePdfGenerationTest#regeneratesTheReadmeSamplePreviews -Dgcmd.regenerateSamplePreviews=true -pl .
./mvnw test -Dtest=ShowcaseTest#regeneratesTheCommittedShowcase -Dgcmd.regenerateShowcase=true -pl .
```

A normal test run leaves the committed previews alone (`ShowcaseTest.everyPreviewGeneratorIsOptIn`
checks that each generator is opt-in), and the showcase must render with no diagnostics
(`ShowcaseTest.theShowcaseHasNoDiagnostics`). The user manual, `manual.pdf` and
`manual-dark.pdf`, is regenerated from `manual.md` the same way:

```bash
./mvnw test -Dtest=ManualTest#regeneratesTheCommittedManualPdfs -Dgcmd.regenerateManual=true -pl .
```

### The rendering benchmark and its known failures

`src/test/resources/markdown/benchmark/rendering-benchmark.md` is a fixed document that
exercises every hard case; it is never edited to make a run pass. `BenchmarkCorpusTest`
renders it to PDF and DOCX and accepts **exactly** the failures listed in
`src/test/resources/markdown/benchmark/known-failures/`. Each listing is one file, named
`<section>-<what>.txt` (for example `1.6-pdf-japanese-missing.txt`), with two lines:

```text
check: <the id of one check>
observed: <exactly what the check reports>
```

A new failure fails the test and must be fixed, not listed. When a change fixes a listed
failure, the test fails with `… is out of date: … no longer fails as listed`: delete that
file in the same pull request.

### Visual baselines

`BenchmarkVisualRegressionTest` compares every page of the benchmark, in the default light
and dark themes, with the PNG baselines in `src/test/resources/visual-baselines/`; a single
pixel that differs beyond a small per-channel tolerance fails the page, and the images to
review are written under `target/visual-diffs/`.
The baselines show today's output, known defects included, not a picture of correct output.

When a change moves pages on purpose, rewrite the baselines on your machine:

```bash
./mvnw -B -ntp test -Dtest=BenchmarkVisualRegressionTest -Dgraphcompose.visual.approve=true
```

Approving is refused in CI (when the `CI` environment variable is set). Commit the changed
PNG files with the change that moved them; reviewers check them in the pull request's diff,
like any other change.

## Branch workflow

```text
main      ← stable, release-tagged
  ▲
develop   ← integration branch (PRs land here)
  ▲
feature/* · fix/* · docs/* · ci/*   ← your work
```

1. Branch off `develop` (`feature/…`, `fix/…`, `docs/…`, `ci/…`).
2. Make the change; keep the build green (`./mvnw -B -ntp clean verify javadoc:javadoc`).
3. Open a PR against `develop`. CI runs the build/test matrix on JDK 17 / 21 / 25.
4. After review, the PR is squash-merged into `develop`.
5. Releases flow `develop → main` and are tagged `vX.Y.Z`.

## Commit & PR style

- **[Conventional Commits](https://www.conventionalcommits.org/)** for subjects:
  `feat(scope): …`, `fix(scope): …`, `docs: …`, `test: …`, `ci(scope): …`.
- A PR body explains **why**, then **what changed**, then **how it was verified**
  (the command you ran and the result).
- Add or update tests with behavioural changes; public API needs Javadoc.
- Note user-facing changes in [CHANGELOG.md](CHANGELOG.md) under the in-progress
  version.

## Project layout

```text
src/main/java/io/github/demchaav/markdown/
  parser/      Markdown text → Flexmark AST
  mapper/      Flexmark AST → semantic model (the decoupling boundary)
  model/       sealed MarkdownNode tree + inline nodes
  theme/       tokens, component styles, MarkdownTheme + RendererRegistry, packs
  render/      NodeRenderer SPI, RenderContext, built-in renderers
  extension/   SyntaxHighlighter SPI, ImageResolver, BundledFonts, custom-block parser
  composer/    MarkdownComposer — the public entry point
  diagnostics/ MarkdownDiagnostic and its kinds, MarkdownDiagnosticsException
```

See [docs/architecture.md](docs/architecture.md) for how these fit together.

## License

By contributing you agree that your contributions are licensed under the
[MIT License](LICENSE).
