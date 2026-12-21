#!/usr/bin/env bash
# Copia o código-fonte (não os binários) para um host de destino, onde build.sh/run.sh
# rodam contra os jars locais do Elasticsearch daquele host. Propositalmente não
# distribuímos .class nem jars — cada host compila contra a sua própria versão exata
# de Elasticsearch/Lucene, o que é o ponto central da abordagem.
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Uso: deploy.sh usuario@host [destino_remoto]" >&2
  exit 1
fi

TARGET="$1"
REMOTE_DIR="${2:-/opt/es-snapshot-audit}"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

ssh "$TARGET" "mkdir -p '$REMOTE_DIR'"
rsync -az --delete \
  --exclude out --exclude .dev-libs --exclude .git --exclude work \
  "$PROJECT_DIR"/src "$PROJECT_DIR"/scripts \
  "$TARGET:$REMOTE_DIR/"

echo "Enviado para $TARGET:$REMOTE_DIR"
echo "No host remoto: $REMOTE_DIR/scripts/build.sh && $REMOTE_DIR/scripts/run.sh -- scan --repo-path <path> --state <path>"
