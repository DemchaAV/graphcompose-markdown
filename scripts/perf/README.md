# Performance scenario

Measures how fast the library renders the rendering benchmark to PDF and DOCX, how much memory it
takes and how large the outputs and jars are, for any commit. It is a separate run, not a unit test:
run it on a quiet machine (no other builds, IDE indexing or office applications), because every
number depends on what else the CPU is doing.

## Files

| File | What it does |
|---|---|
| `build.sh` | Exports one commit with `git archive` and packages the library and the CLI from it in one Maven reactor; nothing is installed. Writes the runtime classpath and the jar sizes. |
| `PerfHarness.java` | The measuring program. Uses only public library API that the 0.5.0 release already has, plus PDFBox to read the PDF back. |
| `perf.sh` | Compiles the harness against each build and runs every figure, then checks the output content. |
| `env.ps1` | Records the Windows machine (CPU, RAM, power plan) and the processes that would disturb a run. |

## Run

```bash
# MAVEN_ARGS may point Maven at a private repository, e.g. -Dmaven.repo.local=/path/to/m2
# (the Maven wrapper keeps its own Maven download under MAVEN_USER_HOME, ~/.m2 by default)
git fetch origin develop
scripts/perf/build.sh v0.5.0 /tmp/perf/builds/v0.5.0
scripts/perf/build.sh origin/develop /tmp/perf/builds/develop
scripts/perf/perf.sh /tmp/perf/results src/test/resources/markdown/benchmark \
    /tmp/perf/builds/v0.5.0 /tmp/perf/builds/develop
```

The scripts need bash 5 or later. `perf.sh` reads the clock through bash 5's `EPOCHREALTIME`;
`build.sh` uses nothing from bash 5 and asks for it only so that one bash runs both. `build.sh`
takes any commit `git rev-parse` resolves in the checkout: a plain `develop` is the local branch,
which may be behind the remote, so pass `origin/develop` after a fetch, or a commit SHA. The
results root must be outside the repository; `perf.sh` refuses one inside it, and one on a drive
that does not exist.

`build.sh` records in `build.properties` the engine version on the resolved classpath
(`engine.version`) and the one the pom names (`engine.pom.version`). They differ when MAVEN_ARGS
overrides it, e.g. `-Dgraphcompose.version=2.5.4`; the results are labelled with the first.

A dry run that only proves the pipeline works (its numbers are not measurements):

```bash
QUICK=1 WARMUP=3 RUNS=3 COLD_DISCARD=1 COLD_RUNS=3 COPIES="1 10" THREADS="2 4" PAR_RUNS=2 \
    LEAK_RENDERS=20 scripts/perf/perf.sh ...
```

The knobs and their full-run defaults are listed at the top of `perf.sh`. A full run refuses
fewer than 20 timed renders per figure and fewer than 100 renders in the leak series.

## What is measured

The corpus is the benchmark file, verified by its SHA-256, with its two images served from local
files. Release 0.5.0 cannot render one case of it to PDF (the table nested in a list item of
section 9 is wider than the space left for it), so every timing uses the **comparable corpus**:
the benchmark without that table, the same bytes for every commit. Each commit still renders the
whole benchmark once, and the result (OK or the error) is recorded.

Per commit, theme, format (PDF, DOCX) and size (the comparable corpus repeated 1, 10 and 100 times
in one document):

- **cold**: a fresh JVM per render; the time from JVM start to the written file, and the whole
  process wall time;
- **warm**: renders in one JVM after warm-up renders; median, p95, min, max and spread;
- **memory**: bytes allocated per render (median, HotSpot's thread allocation counter), the heap
  still live after a full GC at the end, the heap peak during the timed renders (the sum of each
  heap pool's peak: an upper bound that also reflects how G1 sized its regions), and the
  process's peak resident set over its whole life, warm-up included (`PeakWorkingSet64` on
  Windows, `VmHWM` on Linux);
- **sizes**: the PDF and the DOCX of every size; and the library jar and the shaded CLI jar;

and for one copy:

- **parallel**: N threads rendering independently; throughput, errors, and each thread's last
  output read back against a single-thread render (an error or a difference fails the run);
- **leak series**: heap after a full GC every 10 renders over 100 renders, and the fitted slope in
  bytes per render. It is recorded, not judged.

`COLD_COPIES` and `LARGE_WARMUP` shorten a run where a 100-copy render takes many seconds.

After measuring, the last warm render of each size is read back: the PDF text (PDFBox) and the
DOCX text (`word/document.xml`) must contain each marker string exactly once per copy (each is
once in the corpus, so a lost copy and a duplicated one both fail). The PDF page count is
recorded; for the DOCX only the count it declares, if any. A failed check, a missing sample or a
wrong render count fails the run.

## Output

`<results-root>/<run-id>/`: `env.txt` (machine, JDK, JVM flags, what else was running),
`summary.tsv` (one row per figure), and per commit `results.txt`, `sizes.txt`, raw samples,
the rendered files and a process snapshot before and after.
