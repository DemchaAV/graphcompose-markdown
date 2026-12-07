#!/usr/bin/env bash
#
# Measures render speed, memory and output size of one or more builds made by build.sh.
#
#   scripts/perf/perf.sh <results-root> <corpus-dir> <build-dir>...
#
# <corpus-dir> holds rendering-benchmark.md and images/ (the repository's
# src/test/resources/markdown/benchmark); the harness refuses any other benchmark bytes.
# Every run writes <results-root>/<run-id>/: env.txt, one folder per build, summary.tsv.
# Nothing is written into the repository.
#
# Knobs (environment), full-run defaults first:
#   WARMUP=10        renders before the timed warm renders, in the same JVM
#   RUNS=20          timed warm renders per figure (a full run refuses fewer than 20)
#   COLD_DISCARD=2   fresh JVMs started and thrown away before the timed cold starts
#   COLD_RUNS=20     timed fresh-JVM renders per figure (a full run refuses fewer than 20)
#   COPIES="1 10 100"  the benchmark repeated this many times in one document
#   COLD_COPIES="$COPIES"  the sizes that also get the cold figure (all of them by default)
#   LARGE_WARMUP=$WARMUP   warm-up renders for 100 copies and more
#   THREADS="2 4"    parallel renders: N threads, each rendering on its own
#   PAR_RUNS=10      renders per thread in the parallel figure
#   LEAK_RENDERS=100 renders in the leak series (heap after GC every 10)
#   THEMES=light     light, dark or "light dark"
#   HEAP=2g          -Xmx of every measuring JVM
#   QUICK=1          a dry run: allows fewer runs, and marks every result as not a measurement
case "${BASH_VERSION:-}" in
    ''|[0-4].*) echo "$0 needs bash 5 or later" >&2; exit 2 ;;
esac
set -euo pipefail

if [ $# -lt 3 ]; then
    echo "usage: $0 <results-root> <corpus-dir> <build-dir>..." >&2
    exit 2
fi
root="$1"; corpus="$2"; shift 2

WARMUP="${WARMUP:-10}"
RUNS="${RUNS:-20}"
COLD_DISCARD="${COLD_DISCARD:-2}"
COLD_RUNS="${COLD_RUNS:-20}"
COPIES="${COPIES:-1 10 100}"
COLD_COPIES="${COLD_COPIES:-$COPIES}"
LARGE_WARMUP="${LARGE_WARMUP:-$WARMUP}"
THREADS="${THREADS:-2 4}"
PAR_RUNS="${PAR_RUNS:-10}"
LEAK_RENDERS="${LEAK_RENDERS:-100}"
THEMES="${THEMES:-light}"
HEAP="${HEAP:-2g}"
QUICK="${QUICK:-0}"
LEAK_EVERY=10
CORPUS_SHA=f5440607cee15639d509e4a32d80b4fbd46cb30a576c02df7e5c877a49947cd3
JVM_FLAGS="-Xmx${HEAP} -XX:+UseG1GC -Dfile.encoding=UTF-8 -Djava.awt.headless=true"

for knob in WARMUP RUNS COLD_DISCARD COLD_RUNS PAR_RUNS LEAK_RENDERS LARGE_WARMUP; do
    if ! [[ ${!knob} =~ ^[0-9]+$ ]]; then
        echo "$knob must be a whole number, not '${!knob}'" >&2
        exit 2
    fi
done
if [ "$WARMUP" -lt 1 ]; then
    echo "WARMUP must be at least 1: the parallel figure compares threads with a warm-up render" >&2
    exit 2
fi
for knob in PAR_RUNS LARGE_WARMUP; do
    if [ "${!knob}" -lt 1 ]; then
        echo "$knob must be at least 1, not '${!knob}'" >&2
        exit 2
    fi
done
if [ "$QUICK" != 1 ]; then
    if [ "$RUNS" -lt 20 ] || [ "$COLD_RUNS" -lt 20 ] || [ "$LEAK_RENDERS" -lt 100 ]; then
        echo "a full run needs RUNS>=20, COLD_RUNS>=20 and LEAK_RENDERS>=100 (QUICK=1 for a dry run)" >&2
        exit 2
    fi
fi

here="$(cd "$(dirname "$0")" && pwd)"
sep=':'
windows=0
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) sep=';'; windows=1 ;; esac

physical() {   # physical <path>: its absolute path with links resolved; the path need not exist yet
    local p="$1" rest="" base part parts up
    while [ ! -d "$p" ]; do
        up="$(dirname "$p")"
        # dirname stops changing at a drive: "C:" tests as no folder while "C:/" does, and
        # a drive that does not exist (Q:) would otherwise be walked up forever.
        if [ "$up" = "$p" ]; then
            if [ -d "$p/" ]; then p="$p/"; break; fi
            echo "no folder of $1 exists, not even $p; use a path on an existing drive" >&2
            exit 2
        fi
        rest="$(basename "$p")/$rest"
        p="$up"
    done
    # -P resolves "link/.." physically; an empty CDPATH keeps cd from searching elsewhere.
    base="$(CDPATH='' cd -P -- "$p" && pwd -P)"
    # The part that does not exist yet holds no links: fold its "." and ".." by name.
    IFS=/ read -ra parts <<< "$rest"
    for part in "${parts[@]}"; do
        case "$part" in
        ''|.) ;;
        ..) base="$(dirname "$base")" ;;
        *) base="${base%/}/$part" ;;
        esac
    done
    echo "$base"
}
# Nothing is written into the repository: a results root inside it is refused.
if top="$(git -C "$here" rev-parse --show-toplevel 2>/dev/null)"; then
    top="$(physical "$top")"
    under="$(physical "$root")/"
    if [ "$windows" = 1 ]; then top="${top,,}"; under="${under,,}"; fi
    case "$under" in
    "$top"/*)
        echo "the results root $root is inside the repository $top; use a folder outside it" >&2
        exit 2
        ;;
    esac
fi

check_corpus() {
    local actual
    # From stdin: given a path with a backslash, sha256sum escapes its output line with a leading "\".
    actual="$(sha256sum < "$corpus/rendering-benchmark.md" | cut -d' ' -f1)"
    if [ "$actual" != "$CORPUS_SHA" ]; then
        echo "the corpus is not the accepted benchmark (SHA-256 $actual)" >&2
        exit 1
    fi
}

snapshot() {   # what else is running
    if [ "$windows" = 1 ]; then
        powershell -NoProfile -ExecutionPolicy Bypass -File "$(cygpath -w "$here/env.ps1")" -ProcessesOnly
    else
        echo "loadavg=$(cat /proc/loadavg 2>/dev/null || uptime)"
        ps -eo pid,pcpu,comm,args | grep -Ei 'java|mvn|gradle|soffice' | grep -v grep || true
    fi
}

run_id="$(date -u +%Y%m%dT%H%M%SZ)"
out="$root/$run_id"
mkdir -p "$out"
check_corpus

{
    echo "run=$run_id"
    echo "mode=$([ "$QUICK" = 1 ] && echo 'DRY RUN, not a measurement' || echo full)"
    echo "started=$(date -u +%FT%TZ)"
    echo "corpus.sha256=$CORPUS_SHA"
    echo "corpus.measured=comparable: the benchmark without the table nested in item 2 of section 9 (PerfHarness.NESTED_TABLE)"
    echo "knobs=WARMUP=$WARMUP RUNS=$RUNS COLD_DISCARD=$COLD_DISCARD COLD_RUNS=$COLD_RUNS COPIES=[$COPIES] COLD_COPIES=[$COLD_COPIES] LARGE_WARMUP=$LARGE_WARMUP THREADS=[$THREADS] PAR_RUNS=$PAR_RUNS LEAK_RENDERS=$LEAK_RENDERS THEMES=[$THEMES]"
    echo "jvm.flags=$JVM_FLAGS"
    echo "java=$(java -version 2>&1 | tr '\n' ' ')"
    echo "javac=$(javac -version 2>&1)"
    if [ "$windows" = 1 ]; then
        powershell -NoProfile -ExecutionPolicy Bypass -File "$(cygpath -w "$here/env.ps1")"
    else
        echo "os=$(uname -srm)"
        echo "cpu=$(grep -m1 'model name' /proc/cpuinfo 2>/dev/null | cut -d: -f2-) logical=$(nproc)"
        echo "ram=$(grep MemTotal /proc/meminfo 2>/dev/null)"
        snapshot
    fi
} > "$out/env.txt"

if [ "$QUICK" = 1 ]; then echo "# DRY RUN: these numbers are not measurements" > "$out/summary.tsv"; fi
printf 'commit\tengine\ttheme\tfigure\tformat\tcopies\tn\tmedian_ms\tp95_ms\tmin_ms\tmax_ms\textra\n' >> "$out/summary.tsv"

# field <key> <line>: the value of key=value in a harness line.
field() { sed -n "s/.* $1=\([^ ]*\).*/\1/p" <<< " $2"; }
row() {   # row <commit> <engine> <theme> <figure> <format> <copies> <harness-line> <extra>
    printf '%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\t%s\n' "$1" "$2" "$3" "$4" "$5" "$6" \
        "$(field n "$7")" "$(field median "$7")" "$(field p95 "$7")" "$(field min "$7")" "$(field max "$7")" \
        "$8" >> "$out/summary.tsv"
}
expect() {   # expect <harness-line> <key> <value>
    local got
    got="$(field "$2" "$1")"
    if [ "$got" != "$3" ]; then
        echo "invalid result: $2=$got, expected $3 in: $1" >&2
        exit 1
    fi
}

for build in "$@"; do
    props="$build/build.properties"
    [ -f "$props" ] || { echo "no build.properties in $build (run build.sh first)" >&2; exit 2; }
    commit="$(sed -n 's/^commit=//p' "$props")"
    engine="$(sed -n 's/^engine.version=//p' "$props")"
    short="${commit:0:7}"
    dir="$out/$short"
    mkdir -p "$dir/classes" "$dir/files" "$dir/samples"
    cp "$props" "$dir/build.properties"
    # Git Bash does not convert a path list that holds a ';', so each entry is converted here.
    if [ "$windows" = 1 ]; then
        cp_list="$(while IFS= read -r entry; do cygpath -w "$entry"; done < "$build/classpath.txt" | paste -sd ';')"
    else
        cp_list="$(paste -sd ':' "$build/classpath.txt")"
    fi
    javac -nowarn --release 17 -cp "$cp_list" -d "$dir/classes" "$here/PerfHarness.java"
    cls="$dir/classes"
    if [ "$windows" = 1 ]; then cls="$(cygpath -w "$cls")"; fi
    cp_all="$cls$sep$cp_list"
    corpus_arg="$corpus"
    if [ "$windows" = 1 ]; then corpus_arg="$(cygpath -w "$corpus")"; fi
    # The libraries' own logging warnings go to a file; a failing step shows its tail.
    harness() {
        java $JVM_FLAGS -cp "$cp_all" PerfHarness "$@" 2>> "$dir/harness-stderr.log" || {
            echo "step failed: $1 (last lines of $dir/harness-stderr.log):" >&2
            grep -v 'SLF4J\|Log4j API' "$dir/harness-stderr.log" | tail -5 >&2
            return 1
        }
    }
    path_arg() { if [ "$windows" = 1 ]; then cygpath -w "$1"; else echo "$1"; fi; }

    log="$dir/results.txt"
    { echo "commit=$commit engine=$engine started=$(date -u +%FT%TZ)"; snapshot; } > "$dir/processes-before.txt"
    if [ "$QUICK" = 1 ]; then echo "# DRY RUN: these numbers are not measurements" >> "$log"; fi
    echo "# $short (engine $engine)" | tee -a "$log"

    for theme in $THEMES; do
        # The whole benchmark, once: a version that cannot render it is recorded, not measured.
        for format in pdf docx; do
            line="$(harness full corpus="$corpus_arg" theme="$theme" format="$format")"
            echo "$line" | tee -a "$log"
            printf '%s\t%s\t%s\tfull-benchmark\t%s\t1\t\t\t\t\t\t%s\n' "$short" "$engine" "$theme" "$format" \
                "${line#* result=}" >> "$out/summary.tsv"
        done

        for format in pdf docx; do
            for copies in $COPIES; do
                check_corpus
                common="corpus=$corpus_arg theme=$theme format=$format copies=$copies"
                tag="$theme-$format-x$copies"
                file="$dir/files/$tag.$format"
                warmup="$WARMUP"
                if [ "$copies" -ge 100 ]; then warmup="$LARGE_WARMUP"; fi
                case " $COLD_COPIES " in
                *" $copies "*)
                # Cold: a fresh JVM per render, the first file it writes.
                : > "$dir/samples/cold-wall-$tag.txt"
                : > "$dir/samples/cold-tofile-$tag.txt"
                for i in $(seq 1 $((COLD_DISCARD + COLD_RUNS))); do
                    # EPOCHREALTIME (bash 5) reads the clock without starting a process.
                    t0="$EPOCHREALTIME"
                    line="$(harness cold $common out="$(path_arg "$file")")"
                    t1="$EPOCHREALTIME"
                    if [ "$i" -gt "$COLD_DISCARD" ]; then
                        awk -v a="${t0/,/.}" -v b="${t1/,/.}" 'BEGIN { printf "%.3f\n", (b - a) * 1000 }' >> "$dir/samples/cold-wall-$tag.txt"
                        field jvmStartToFileMs "$line" >> "$dir/samples/cold-tofile-$tag.txt"
                    fi
                done
                echo "$line" >> "$log"
                s="$(harness stats samples="$(path_arg "$dir/samples/cold-tofile-$tag.txt")")"
                expect "$s" n "$COLD_RUNS"
                echo "cold-to-file $tag $s" | tee -a "$log"
                row "$short" "$engine" "$theme" cold-jvm-start-to-file "$format" "$copies" "$s" ""
                s="$(harness stats samples="$(path_arg "$dir/samples/cold-wall-$tag.txt")")"
                expect "$s" n "$COLD_RUNS"
                echo "cold-process $tag $s" | tee -a "$log"
                row "$short" "$engine" "$theme" cold-process-wall "$format" "$copies" "$s" ""
                ;;
                esac

                # Warm: one JVM, the warm-up renders, then RUNS timed renders; the last one is kept.
                line="$(harness warm $common warmup="$warmup" runs="$RUNS" \
                    samples="$(path_arg "$dir/samples/warm-$tag.txt")" out="$(path_arg "$file")")"
                expect "$line" warmupDone "$warmup"
                expect "$line" n "$RUNS"
                echo "$line" | tee -a "$log"
                row "$short" "$engine" "$theme" warm "$format" "$copies" "$line" \
                    "allocatedPerRenderMedianBytes=$(field allocatedPerRenderMedianBytes "$line") heapPeakBytes=$(field heapPeakBytes "$line") heapLiveAfterGcBytes=$(field heapLiveAfterGcBytes "$line") rssPeakLifetime=$(field rssPeakLifetime "$line")"
            done
        done

        for format in pdf docx; do
            common="corpus=$corpus_arg theme=$theme format=$format copies=1"
            for threads in $THREADS; do
                line="$(harness parallel $common threads="$threads" warmup="$WARMUP" runs="$PAR_RUNS")"
                expect "$line" errors 0
                expect "$line" differingOutputs 0
                expect "$line" renders "$((threads * PAR_RUNS))"
                echo "$line" | tee -a "$log"
                printf '%s\t%s\t%s\tparallel-%s-threads\t%s\t1\t%s\t\t\t\t\t%s\n' "$short" "$engine" "$theme" "$threads" "$format" \
                    "$(field renders "$line")" \
                    "rendersPerSecond=$(field rendersPerSecond "$line") wallMs=$(field wallMs "$line") heapPeakBytes=$(field heapPeakBytes "$line")" \
                    >> "$out/summary.tsv"
            done
            line="$(harness leak $common renders="$LEAK_RENDERS" every="$LEAK_EVERY")"
            expect "$line" renders "$LEAK_RENDERS"
            echo "$line" | tee -a "$log"
            printf '%s\t%s\t%s\tleak-series\t%s\t1\t%s\t\t\t\t\t%s\n' "$short" "$engine" "$theme" "$format" "$LEAK_RENDERS" \
                "heapAfterGcBytes=$(field heapAfterGcBytes "$line") slopeBytesPerRender=$(field slopeBytesPerRender "$line")" \
                >> "$out/summary.tsv"
        done

        # Content, after measuring: the last warm render of each size is read back.
        for format in pdf docx; do
            for copies in $COPIES; do
                tag="$theme-$format-x$copies"
                line="$(harness check corpus="$corpus_arg" format="$format" copies="$copies" file="$(path_arg "$dir/files/$tag.$format")")"
                expect "$line" result PASS
                echo "$line" | tee -a "$log"
                printf '%s\t%s\t%s\tcontent-check\t%s\t%s\t\t\t\t\t\t%s\n' "$short" "$engine" "$theme" "$format" "$copies" \
                    "pages=$(field pages "$line")$(field pagesDeclared "$line") bytes=$(field bytes "$line") result=PASS" >> "$out/summary.tsv"
            done
        done
    done

    {
        echo "library.jar.bytes=$(sed -n 's/^library.jar.bytes=//p' "$props")"
        echo "cli.jar.bytes=$(sed -n 's/^cli.jar.bytes=//p' "$props") ($(sed -n 's/^cli.jar.kind=//p' "$props"))"
        for theme in $THEMES; do
            for format in pdf docx; do
                for copies in $COPIES; do
                    f="$dir/files/$theme-$format-x$copies.$format"
                    echo "$(basename "$f").bytes=$(wc -c < "$f" | tr -d ' ')"
                done
            done
        done
    } | tee -a "$log" > "$dir/sizes.txt"
    { echo "finished=$(date -u +%FT%TZ)"; snapshot; } > "$dir/processes-after.txt"
done

echo "finished=$(date -u +%FT%TZ)" >> "$out/env.txt"
echo "RESULTS $out"
