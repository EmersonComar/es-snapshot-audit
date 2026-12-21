#!/usr/bin/env bash
# Run the compiled es-snapshot-audit application.
# ES_HOME is used only to locate Elasticsearch and Lucene libraries. The application
# does not need a running cluster and never calls the Elasticsearch REST API.
# Usage: run.sh [ES_HOME] -- <command> [arguments...]
#   run.sh -- scan --repo-path /var/lib/elasticsearch_backup --state /var/lib/audit.state
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT_DIR="${ESAUDIT_BUILD_DIR:-$PROJECT_DIR/out}"

ES_HOME="/usr/share/elasticsearch"
if [ "${1:-}" = "--" ]; then
  shift
elif [ "$#" -ge 2 ] && [ "$2" = "--" ]; then
  ES_HOME="$1"
  shift 2
else
  echo "Usage: run.sh [ES_HOME] -- <command> [arguments...]" >&2
  exit 1
fi

if [ ! -d "$OUT_DIR" ]; then
  echo "ERROR: the project has not been built. Run scripts/build.sh first." >&2
  exit 1
fi

if [ "$#" -eq 0 ]; then
  echo "ERROR: no command was provided." >&2
  exit 1
fi

JAVA_BIN="java"
if [ -x "$ES_HOME/jdk/bin/java" ]; then
  JAVA_BIN="$ES_HOME/jdk/bin/java"
fi

exec "$JAVA_BIN" -cp "$OUT_DIR:$ES_HOME/lib/*" com.esaudit.Main "$@"
