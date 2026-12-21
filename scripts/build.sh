#!/usr/bin/env bash
# Build es-snapshot-audit against the target Elasticsearch installation.
# All required dependencies (Lucene, Elasticsearch internals, and XContent) are
# available in $ES_HOME/lib. Using the target installation avoids version mismatches.
set -euo pipefail

ES_HOME="${1:-/usr/share/elasticsearch}"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
SRC_DIR="$PROJECT_DIR/src"
OUT_DIR="${ESAUDIT_BUILD_DIR:-$PROJECT_DIR/out}"

if [ ! -d "$ES_HOME/lib" ]; then
  echo "ERROR: $ES_HOME/lib was not found; pass the correct ES_HOME as the first argument." >&2
  exit 1
fi

# Prefer the JDK bundled with Elasticsearch to match the runtime class-file version.
JAVAC_BIN="javac"
if [ -x "$ES_HOME/jdk/bin/javac" ]; then
  JAVAC_BIN="$ES_HOME/jdk/bin/javac"
fi

echo "Compiling with $JAVAC_BIN using classpath: $ES_HOME/lib/*"
mkdir -p "$OUT_DIR"

find "$SRC_DIR" -name '*.java' > "$OUT_DIR/.sources.txt"

"$JAVAC_BIN" \
  -encoding UTF-8 \
  -proc:none \
  -cp "$ES_HOME/lib/*" \
  -d "$OUT_DIR" \
  @"$OUT_DIR/.sources.txt"

echo "Build complete: classes written to $OUT_DIR"
