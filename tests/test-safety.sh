#!/usr/bin/env bash
set -euo pipefail

if [ "$#" -ne 1 ]; then
  echo "Usage: test-safety.sh <ES_HOME>" >&2
  exit 1
fi

ES_HOME="$1"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
RUN="$PROJECT_DIR/scripts/run.sh"
CONTAINER_RUN="$PROJECT_DIR/scripts/run-container.sh"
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
    echo "FAILED: $name (exit=$status)" >&2
    echo "$output" >&2
    exit 1
  fi
  echo "OK: $name"
}

assert_config_error "state inside repository" "--state (" \
  --state "$REPO/cache.state"
assert_config_error "state inside repository via .." "--state (" \
  --state "$REPO/../repository/cache.state"
assert_config_error "output file inside repository" "--output-file (" \
  --state "$TMP_DIR/cache.state" --output-file "$REPO/output.txt"

ln -s "$REPO" "$TMP_DIR/repository-link"
assert_config_error "state through symbolic link" "symbolic link" \
  --state "$TMP_DIR/repository-link/cache.state"
assert_config_error "output file through symbolic link" "symbolic link" \
  --state "$TMP_DIR/cache.state" --output-file "$TMP_DIR/repository-link/output.txt"

assert_config_error "state and output file refer to the same file" "same file" \
  --state "$TMP_DIR/output" --output-file "$TMP_DIR/output"

assert_config_error "unknown option is rejected" "Unknown option: --ful" \
  --state "$TMP_DIR/cache.state" --ful
assert_config_error "value option without a value is rejected" "--output-file requires a value" \
  --state "$TMP_DIR/cache.state" --output-file --quiet
assert_config_error "flag given a value is rejected" "--full does not take a value" \
  --state "$TMP_DIR/cache.state" --full=yes
assert_config_error "repeated option is rejected" "--state was specified more than once" \
  --state "$TMP_DIR/cache.state" --state "$TMP_DIR/other.state"
assert_config_error "non-numeric --threads" "--threads must be an integer" \
  --state "$TMP_DIR/cache.state" --threads abc
assert_config_error "zero --threads" "--threads must be greater than or equal to 1" \
  --state "$TMP_DIR/cache.state" --threads 0
assert_config_error "empty --index entry" "without empty" \
  --state "$TMP_DIR/cache.state" --index "a,,b"
assert_config_error "directory without repository metadata" "does not contain an Elasticsearch snapshot repository" \
  --state "$TMP_DIR/cache.state"
if [ -e "$PWD/true" ] || [ -e "$TMP_DIR/true" ]; then
  echo "FAILED: an option without a value created a file named 'true'" >&2
  exit 1
fi

assert_container_path_error() {
  local name="$1"
  local output_dir="$2"
  local output
  local status

  set +e
  output="$(bash "$CONTAINER_RUN" 7.17.29 "$REPO" "$output_dir" 2>&1)"
  status=$?
  set -e

  if [ "$status" -ne 1 ] || ! grep -Fq "must be separate" <<<"$output"; then
    echo "FAILED: $name (exit=$status)" >&2
    echo "$output" >&2
    exit 1
  fi
  echo "OK: $name"
}

assert_container_path_error "container output directory inside repository" "$REPO/output"
assert_container_path_error "container output directory contains repository" "$TMP_DIR"
assert_container_path_error "container output directory overlaps project" "$PROJECT_DIR"

if [ -e "$REPO/cache.state" ] || [ -e "$REPO/output.txt" ]; then
  echo "FAILED: a test left a file inside the repository" >&2
  exit 1
fi
if [ -e "$REPO/output" ]; then
  echo "FAILED: path validation created a directory inside the repository" >&2
  exit 1
fi

echo "All write-safety tests passed."
