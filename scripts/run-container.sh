#!/usr/bin/env bash
# Run an offline audit with the repository mounted read-only.
set -euo pipefail

usage() {
  echo "Usage: run-container.sh <ES_VERSION> <REPOSITORY_PATH> <OUTPUT_DIRECTORY> [scan options]" >&2
  echo "Example: run-container.sh 7.17.29 /srv/es-repo /var/lib/es-audit --full --output-file scan.txt" >&2
}

fail() {
  echo "ERROR: $*" >&2
  exit 1
}

if [ "$#" -lt 3 ]; then
  usage
  exit 1
fi

ES_VERSION="$1"
REPOSITORY_INPUT="$2"
OUTPUT_INPUT="$3"
shift 3

if [[ ! "$ES_VERSION" =~ ^7\.[0-9]+\.[0-9]+$ ]]; then
  fail "ES_VERSION must be a full Elasticsearch 7.x version, such as 7.17.29."
fi

if ! command -v realpath >/dev/null 2>&1; then
  fail "realpath is required."
fi

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd -P)"
if ! REPOSITORY_DIR="$(realpath -e -- "$REPOSITORY_INPUT")"; then
  fail "Repository path does not exist: $REPOSITORY_INPUT"
fi
if [ ! -d "$REPOSITORY_DIR" ]; then
  fail "Repository path is not a directory: $REPOSITORY_DIR"
fi
if ! OUTPUT_DIR="$(realpath -m -- "$OUTPUT_INPUT")"; then
  fail "Unable to resolve output directory: $OUTPUT_INPUT"
fi
if [ "$OUTPUT_DIR" = "/" ]; then
  fail "The output directory must not be the filesystem root."
fi

is_same_or_within() {
  local path="$1"
  local parent="$2"
  [[ "$path" == "$parent" || "$path" == "$parent/"* ]]
}

ensure_separate() {
  local first="$1"
  local second="$2"
  local description="$3"
  if is_same_or_within "$first" "$second" || is_same_or_within "$second" "$first"; then
    fail "$description must be separate from both the snapshot repository and project directory."
  fi
}

ensure_separate "$OUTPUT_DIR" "$REPOSITORY_DIR" "Output directory"
ensure_separate "$OUTPUT_DIR" "$PROJECT_DIR" "Output directory"

if [[ "$PROJECT_DIR$REPOSITORY_DIR$OUTPUT_DIR" == *,* ]]; then
  fail "Paths containing commas are not supported by Docker bind mounts."
fi

OUTPUT_FILE_NAME=""
SCAN_OPTIONS=()
while [ "$#" -gt 0 ]; do
  case "$1" in
    --repo-path|--state)
      fail "$1 is set by this wrapper and must not be provided."
      ;;
    --output-file)
      if [ "$#" -lt 2 ]; then
        fail "--output-file requires a file name."
      fi
      if [ -n "$OUTPUT_FILE_NAME" ]; then
        fail "--output-file may be specified only once."
      fi
      OUTPUT_FILE_NAME="$2"
      case "$OUTPUT_FILE_NAME" in
        ""|.|..|-*|*/*)
          fail "--output-file must be a file name within OUTPUT_DIRECTORY."
          ;;
      esac
      SCAN_OPTIONS+=(--output-file "/audit-output/$OUTPUT_FILE_NAME")
      shift 2
      ;;
    --)
      fail "Pass scan options directly; do not include the -- separator."
      ;;
    *)
      SCAN_OPTIONS+=("$1")
      shift
      ;;
  esac
done

if ! command -v docker >/dev/null 2>&1; then
  fail "Docker is required."
fi

mkdir -p -- "$OUTPUT_DIR"
OUTPUT_DIR="$(realpath -e -- "$OUTPUT_DIR")"
ensure_separate "$OUTPUT_DIR" "$REPOSITORY_DIR" "Output directory"
ensure_separate "$OUTPUT_DIR" "$PROJECT_DIR" "Output directory"
if [ ! -w "$OUTPUT_DIR" ]; then
  fail "Output directory is not writable: $OUTPUT_DIR"
fi

if ! docker info >/dev/null 2>&1; then
  fail "The Docker daemon is unavailable."
fi

IMAGE="docker.elastic.co/elasticsearch/elasticsearch:$ES_VERSION"
if ! OUTPUT_OWNER="$(docker run --rm \
    --network none \
    --read-only \
    --mount "type=bind,source=$OUTPUT_DIR,target=/audit-output" \
    --entrypoint /bin/bash \
    "$IMAGE" \
    -c 'stat -c "%u:%g" /audit-output')"; then
  fail "Unable to determine the output directory owner inside Docker."
fi
if [[ ! "$OUTPUT_OWNER" =~ ^[0-9]+:[0-9]+$ ]]; then
  fail "Docker returned an invalid output directory owner: $OUTPUT_OWNER"
fi

BUILD_DIR="/tmp/esaudit-build/out"
CONTAINER_COMMAND='
set -euo pipefail
bash /workspace/scripts/build.sh /usr/share/elasticsearch
exec bash /workspace/scripts/run.sh /usr/share/elasticsearch -- scan \
  --repo-path /snapshot \
  --state /audit-output/state.tsv \
  "$@"
'

echo "Running the offline auditor with Elasticsearch $ES_VERSION libraries."
echo "Snapshot repository is mounted read-only: $REPOSITORY_DIR"

docker run --rm \
  --network none \
  --read-only \
  --tmpfs /tmp:rw,nosuid,nodev,size=256m \
  --cap-drop ALL \
  --security-opt no-new-privileges \
  --user "$OUTPUT_OWNER" \
  --hostname esaudit \
  --add-host esaudit:127.0.0.1 \
  --mount "type=bind,source=$PROJECT_DIR,target=/workspace,readonly" \
  --mount "type=bind,source=$REPOSITORY_DIR,target=/snapshot,readonly" \
  --mount "type=bind,source=$OUTPUT_DIR,target=/audit-output" \
  --env "ESAUDIT_BUILD_DIR=$BUILD_DIR" \
  --workdir /workspace \
  --entrypoint /bin/bash \
  "$IMAGE" \
  -c "$CONTAINER_COMMAND" run-container "${SCAN_OPTIONS[@]}"
