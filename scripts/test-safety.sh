#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 1 ]; then
  echo "Uso: test-safety.sh <ES_HOME>" >&2
  exit 1
fi

ES_HOME="$1"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN="$PROJECT_DIR/scripts/run.sh"
TMP_DIR="$(mktemp -d)"
REPO="$TMP_DIR/repository"
mkdir -p "$REPO"
trap 'rm -rf "$TMP_DIR"' EXIT

assert_config_error() {
  local name="$1"
  local expected="$2"
  shift 2
  local output
  local status

  set +e
  output="$(bash "$RUN" "$ES_HOME" -- scan --repo-path "$REPO" "$@" 2>&1)"
  status=$?
  set -e

  if [ "$status" -ne 1 ] || ! grep -Fq -- "$expected" <<<"$output"; then
    echo "FALHOU: $name (exit=$status)" >&2
    echo "$output" >&2
    exit 1
  fi
  echo "OK: $name"
}

assert_config_error "state dentro do repositório" "--state (" \
  --state "$REPO/cache.state"
assert_config_error "state dentro do repositório via .." "--state (" \
  --state "$REPO/../repository/cache.state"
assert_config_error "report dentro do repositório" "--report (" \
  --state "$TMP_DIR/cache.state" --report "$REPO/report.md"

ln -s "$REPO" "$TMP_DIR/repository-link"
assert_config_error "state via link simbólico" "link simb" \
  --state "$TMP_DIR/repository-link/cache.state"
assert_config_error "report via link simbólico" "link simb" \
  --state "$TMP_DIR/cache.state" --report "$TMP_DIR/repository-link/report.md"

assert_config_error "state e report no mesmo arquivo" "apontar para o mesmo arquivo" \
  --state "$TMP_DIR/output" --report "$TMP_DIR/output"

if [ -e "$REPO/cache.state" ] || [ -e "$REPO/report.md" ]; then
  echo "FALHOU: um teste deixou arquivo dentro do repositório" >&2
  exit 1
fi

echo "Todos os testes de proteção de escrita passaram."
