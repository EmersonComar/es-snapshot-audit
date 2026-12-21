#!/usr/bin/env bash
# Local development convenience only (IDE autocomplete and compile checks): copies the
# Elasticsearch jars from a reference host into .dev-libs/ (git-ignored). The real build
# (build.sh) never uses this copy; it always points at the actual ES_HOME of the host where the
# tool will run, so the compiled classes cannot mismatch the libraries of the target host.
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: fetch-dev-libs.sh user@host [remote_es_home]" >&2
  exit 1
fi

SOURCE="$1"
REMOTE_ES_HOME="${2:-/usr/share/elasticsearch}"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$PROJECT_DIR/.dev-libs"

mkdir -p "$DEST"
rsync -az "$SOURCE:$REMOTE_ES_HOME/lib/" "$DEST/"

echo "Jars copied to $DEST (local use only, not versioned)"
