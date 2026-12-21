#!/usr/bin/env bash
# Conveniência só para desenvolvimento local (autocomplete/compile-check na IDE):
# baixa uma cópia dos jars do ES de um host de referência para .dev-libs/ (git-ignored).
# O build "de verdade" (build.sh) nunca usa essa cópia — sempre aponta para o
# $ES_HOME real do host onde a ferramenta vai rodar, para não haver risco de
# mismatch de versão entre o que foi compilado e o que existe no host de destino.
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Uso: fetch-dev-libs.sh usuario@host [es_home_remoto]" >&2
  exit 1
fi

SOURCE="$1"
REMOTE_ES_HOME="${2:-/usr/share/elasticsearch}"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
DEST="$PROJECT_DIR/.dev-libs"

mkdir -p "$DEST"
rsync -az "$SOURCE:$REMOTE_ES_HOME/lib/" "$DEST/"

echo "Jars copiados para $DEST (uso local apenas, não versionado)"
