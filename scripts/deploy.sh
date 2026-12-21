#!/usr/bin/env bash
# Copy the source tree (not binaries) to a target host, where build.sh and run.sh run against
# that host's own Elasticsearch jars. Compiled classes and jars are deliberately not distributed:
# each host compiles against its exact Elasticsearch and Lucene version, which is the core of the
# approach. The tests/ directory is included so tests/test-safety.sh can run on the target host.
set -euo pipefail

if [ $# -lt 1 ]; then
  echo "Usage: deploy.sh user@host [remote_directory]" >&2
  exit 1
fi

TARGET="$1"
REMOTE_DIR="${2:-/opt/es-snapshot-audit}"
PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

ssh "$TARGET" "mkdir -p '$REMOTE_DIR'"
rsync -az --delete \
  --exclude out --exclude .dev-libs --exclude .git --exclude work \
  "$PROJECT_DIR"/src "$PROJECT_DIR"/scripts "$PROJECT_DIR"/tests \
  "$TARGET:$REMOTE_DIR/"

echo "Deployed to $TARGET:$REMOTE_DIR"
echo "On the remote host: $REMOTE_DIR/scripts/build.sh && $REMOTE_DIR/scripts/run.sh -- scan --repo-path <path> --state <path>"
