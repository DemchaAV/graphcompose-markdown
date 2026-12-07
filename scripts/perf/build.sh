#!/usr/bin/env bash
#
# Builds one commit of the library and of the CLI for the performance scenario.
#
#   scripts/perf/build.sh <commit> <out-dir>
#
# The commit is exported with `git archive` into <out-dir>/src (the current checkout is never
# switched), then the library and the detached `cli/` module are packaged together in one Maven
# reactor, so the CLI takes the library jar just built instead of one from a repository; nothing
# is installed. Tests are skipped: this is a build for measuring, not a verification.
#
# Maven runs with whatever MAVEN_ARGS the caller sets (for example a private
# -Dmaven.repo.local for the artifacts). The Maven wrapper itself still keeps its Maven
# distribution under MAVEN_USER_HOME (~/.m2 by default), and Maven reads ~/.m2/settings.xml
# if there is one. Output in <out-dir>:
#   src/                 the exported tree
#   build.log            the Maven output
#   classpath.txt        the library jar and its runtime dependencies, one path per line
#   build.properties     commit, engine version, library and CLI jar paths and sizes
#
# The engine version recorded is the one on the resolved classpath: the pom's, or the one
# MAVEN_ARGS overrides it with (-Dgraphcompose.version=...). The pom's is recorded beside it.
case "${BASH_VERSION:-}" in
    ''|[0-4].*) echo "$0 needs bash 5 or later" >&2; exit 2 ;;
esac
set -euo pipefail

if [ $# -ne 2 ]; then
    echo "usage: $0 <commit> <out-dir>" >&2
    exit 2
fi
commit="$1"
mkdir -p "$2"
out="$(cd "$2" && pwd)"
repo="$(git -C "$(dirname "$0")" rev-parse --show-toplevel)"
sha="$(git -C "$repo" rev-parse --verify "${commit}^{commit}")"

if [ -e "$out/src" ]; then
    echo "$out/src already exists; use a new out-dir" >&2
    exit 2
fi
mkdir -p "$out/src"
git -C "$repo" archive --format=tar "$sha" | tar -x -C "$out/src"

# A throw-away aggregator: the library and cli/ in one reactor. It lives under the exported
# tree so the Maven wrapper finds its .mvn directory.
lib_version="$(sed -n 's:^    <version>\(.*\)</version>:\1:p' "$out/src/pom.xml" | head -1)"
cli_needs="$(sed -n 's:.*<gcmd.version>\(.*\)</gcmd.version>.*:\1:p' "$out/src/cli/pom.xml" | head -1)"
if [ "$lib_version" != "$cli_needs" ]; then
    echo "cli/ asks for library $cli_needs but the tree builds $lib_version" >&2
    exit 1
fi
mkdir -p "$out/src/perf-reactor"
cat > "$out/src/perf-reactor/pom.xml" <<'POM'
<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0"
         xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
         xsi:schemaLocation="http://maven.apache.org/POM/4.0.0 https://maven.apache.org/xsd/maven-4.0.0.xsd">
    <modelVersion>4.0.0</modelVersion>
    <groupId>perf.local</groupId>
    <artifactId>perf-reactor</artifactId>
    <version>1</version>
    <packaging>pom</packaging>
    <modules>
        <module>..</module>
        <module>../cli</module>
    </modules>
</project>
POM

cd "$out/src"
{
    sh ./mvnw -B -ntp -f perf-reactor/pom.xml package -DskipTests &&
    sh ./mvnw -B -ntp org.apache.maven.plugins:maven-dependency-plugin:3.11.0:build-classpath \
        -Dmdep.includeScope=runtime \
        -Dmdep.outputFile=../classpath.raw
} > ../build.log 2>&1 || { echo "build failed, see $out/build.log" >&2; exit 1; }

lib_jar="$out/src/target/graph-compose-markdown-${lib_version}.jar"
cli_jar="$out/src/cli/target/graph-compose-markdown-cli.jar"
for f in "$lib_jar" "$cli_jar"; do
    [ -f "$f" ] || { echo "missing $f" >&2; exit 1; }
done
# The shade plugin keeps the unshaded jar beside the one it writes; without it the CLI jar
# at that path is the thin one and its size would mean nothing.
[ -f "$out/src/cli/target/original-graph-compose-markdown-cli.jar" ] ||
    { echo "the CLI jar was not shaded, see $out/build.log" >&2; exit 1; }

# One entry per line, the library jar first.
sep=':'
case "$(uname -s)" in MINGW*|MSYS*|CYGWIN*) sep=';'; lib_jar="$(cygpath -m "$lib_jar")"; cli_jar="$(cygpath -m "$cli_jar")" ;; esac
{
    echo "$lib_jar"
    tr "$sep" '\n' < ../classpath.raw | sed '/^$/d'
} > ../classpath.txt
rm ../classpath.raw

engine_pom="$(sed -n 's:.*<graphcompose.version>\(.*\)</graphcompose.version>.*:\1:p' pom.xml | head -1)"
# .../io/github/demchaav/graph-compose/<version>/graph-compose-<version>.jar, either separator.
engine="$(sed -n 's:.*[\\/]io[\\/]github[\\/]demchaav[\\/]graph-compose[\\/]\([^\\/]*\)[\\/]graph-compose-\1\.jar$:\1:p' \
    ../classpath.txt | sort -u)"
if [ -z "$engine" ] || [ "$(printf '%s\n' "$engine" | wc -l)" -ne 1 ]; then
    echo "expected one graph-compose version on the classpath, found: ${engine:-none} (see $out/classpath.txt)" >&2
    exit 1
fi
{
    echo "commit=$sha"
    echo "library.version=$lib_version"
    echo "engine.version=$engine"
    echo "engine.pom.version=$engine_pom"
    echo "library.jar=$lib_jar"
    echo "library.jar.bytes=$(wc -c < "$lib_jar" | tr -d ' ')"
    echo "cli.jar=$cli_jar"
    echo "cli.jar.kind=shaded (the file the CLI build produces and ships)"
    echo "cli.jar.bytes=$(wc -c < "$cli_jar" | tr -d ' ')"
} > ../build.properties
echo "BUILT $sha -> $out"
