#!/usr/bin/env bash
set -euo pipefail

PROJECT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
PORT="${ES_TEST_PORT:-19200}"
RUNNING_CONTAINER=""
TEMP_DIR=""
VERSIONS=(
  7.0.1 7.1.1 7.2.1 7.3.2 7.4.2 7.5.2
  7.6.2 7.7.1 7.8.1 7.9.3 7.10.2 7.11.2
  7.12.1 7.13.4 7.14.2 7.15.2 7.16.3 7.17.29
)
# ES_TEST_VERSIONS="7.17.29 7.10.2" restricts the run to a space-separated subset.
if [ -n "${ES_TEST_VERSIONS:-}" ]; then
  read -r -a VERSIONS <<<"$ES_TEST_VERSIONS"
fi

cleanup() {
  if [ -n "$RUNNING_CONTAINER" ]; then
    docker rm -f "$RUNNING_CONTAINER" >/dev/null 2>&1 || true
  fi
  if [ -n "$TEMP_DIR" ]; then
    rm -rf "$TEMP_DIR"
  fi
}
trap cleanup EXIT

if ! command -v docker >/dev/null 2>&1 || ! command -v curl >/dev/null 2>&1 \
    || ! command -v python3 >/dev/null 2>&1 || ! command -v sha256sum >/dev/null 2>&1; then
  echo "ERROR: docker, curl, python3, and sha256sum are required." >&2
  exit 1
fi
if ! docker info >/dev/null 2>&1; then
  echo "ERROR: the Docker daemon is unavailable." >&2
  exit 1
fi
if curl -fsS --max-time 2 "http://127.0.0.1:$PORT/" >/dev/null 2>&1; then
  echo "ERROR: port $PORT is already in use; select another with ES_TEST_PORT." >&2
  exit 1
fi

audit_repo() {
  local image="$1"
  local repo="$2"
  local state="$3"
  shift 3
  docker run --rm \
    --workdir /workspace \
    -v "$PROJECT_DIR/out:/workspace/out:ro" \
    -v "$repo:/audit-repo:ro" \
    --entrypoint /usr/share/elasticsearch/jdk/bin/java \
    "$image" \
    -cp '/workspace/out:/usr/share/elasticsearch/lib/*' \
    com.esaudit.Main scan \
    --repo-path /audit-repo --state "$state" --full --quiet "$@"
}

for version in "${VERSIONS[@]}"; do
  image="docker.elastic.co/elasticsearch/elasticsearch:$version"
  container="esaudit-es-${version//./-}"
  TEMP_DIR="$(mktemp -d)"
  repo="$TEMP_DIR/repository"
  mkdir -p "$repo"
  chmod 777 "$repo"

  echo "=== Elasticsearch $version: build and safety tests ==="
  docker pull "$image"
  docker run --rm \
    --workdir /workspace \
    -v "$PROJECT_DIR:/workspace" \
    --entrypoint /bin/bash \
    "$image" \
    -lc 'bash scripts/build.sh /usr/share/elasticsearch && bash tests/test-safety.sh /usr/share/elasticsearch'

  echo "=== Elasticsearch $version: create snapshot ==="
  RUNNING_CONTAINER="$container"
  docker run -d --name "$container" \
    -p "127.0.0.1:$PORT:9200" \
    -e discovery.type=single-node \
    -e xpack.security.enabled=false \
    -e path.repo=/usr/share/elasticsearch/snapshots \
    -e ES_JAVA_OPTS='-Xms512m -Xmx512m' \
    -v "$repo:/usr/share/elasticsearch/snapshots" \
    "$image" >/dev/null

  ready=false
  for _ in $(seq 1 60); do
    if curl -fsS "http://127.0.0.1:$PORT/" >/dev/null 2>&1; then
      ready=true
      break
    fi
    sleep 2
  done
  if [ "$ready" != true ]; then
    docker logs "$container" >&2
    echo "ERROR: Elasticsearch $version did not start before the timeout." >&2
    exit 1
  fi

  curl -fsS -X PUT "http://127.0.0.1:$PORT/_snapshot/audit_repo" \
    -H 'Content-Type: application/json' \
    -d '{"type":"fs","settings":{"location":"/usr/share/elasticsearch/snapshots"}}' >/dev/null
  curl -fsS -X PUT "http://127.0.0.1:$PORT/audit_test/_doc/1?refresh=true" \
    -H 'Content-Type: application/json' \
    -d '{"message":"snapshot audit fixture"}' >/dev/null
  # audit_partial has two primaries; shard 0's Lucene directory is made unreadable so that its
  # snapshot fails. The resulting PARTIAL snapshot must not be reported as corruption.
  curl -fsS -X PUT "http://127.0.0.1:$PORT/audit_partial" \
    -H 'Content-Type: application/json' \
    -d '{"settings":{"number_of_shards":2,"number_of_replicas":0}}' >/dev/null
  for doc in 1 2 3 4 5 6 7 8; do
    curl -fsS -X PUT "http://127.0.0.1:$PORT/audit_partial/_doc/$doc" \
      -H 'Content-Type: application/json' \
      -d '{"message":"partial snapshot fixture"}' >/dev/null
  done
  curl -fsS -X POST "http://127.0.0.1:$PORT/audit_partial/_refresh" >/dev/null
  index_uuid="$(curl -fsS "http://127.0.0.1:$PORT/_cat/indices/audit_partial?h=uuid" | tr -d '[:space:]')"
  docker exec -u root "$container" chmod 000 \
    "/usr/share/elasticsearch/data/nodes/0/indices/$index_uuid/0/index"
  snapshot_response="$(curl -fsS -X PUT \
    "http://127.0.0.1:$PORT/_snapshot/audit_repo/snap-1?wait_for_completion=true" \
    -H 'Content-Type: application/json' \
    -d '{"indices":"audit_test,audit_partial","include_global_state":false,"partial":true}')"
  if ! python3 - "$snapshot_response" <<'PY'
import json
import sys

snapshot = json.loads(sys.argv[1])["snapshot"]
failures = sorted((failure["index"], failure["shard_id"]) for failure in snapshot.get("failures", []))
if snapshot["state"] != "PARTIAL" or failures != [("audit_partial", 0)]:
    raise SystemExit(f"unexpected fixture snapshot: state={snapshot['state']} failures={failures}")
PY
  then
    echo "ERROR: the fixture snapshot for $version is not PARTIAL with audit_partial shard 0 failed." >&2
    exit 1
  fi
  docker stop "$container" >/dev/null
  docker rm "$container" >/dev/null
  RUNNING_CONTAINER=""

  echo "=== Elasticsearch $version: audit a valid (partial) snapshot ==="
  audit_repo "$image" "$repo" "/tmp/esaudit-state-$version"

  echo "=== Elasticsearch $version: reject an unknown --index name ==="
  set +e
  audit_repo "$image" "$repo" "/tmp/esaudit-state-index-$version" --index missing_index >/dev/null 2>&1
  status=$?
  set -e
  if [ "$status" -ne 1 ]; then
    echo "ERROR: expected exit code 1 for an unknown --index name; received $status." >&2
    exit 1
  fi

  echo "=== Elasticsearch $version: container runner preserves repository hard links ==="
  output_blob="$(find "$repo/indices" -type f -name '__*' -print -quit)"
  if [ -z "$output_blob" ]; then
    echo "ERROR: no blob was found for the hard-link test in $version." >&2
    exit 1
  fi
  container_output="$TEMP_DIR/container-output"
  mkdir -p "$container_output"
  output_path="$container_output/output-hardlink.txt"
  ln "$output_blob" "$output_path"
  checksum_before="$(sha256sum "$output_blob" | cut -d ' ' -f 1)"
  set +e
  scan_output="$(bash "$PROJECT_DIR/scripts/run-container.sh" \
    "$version" "$repo" "$container_output" --output-file output-hardlink.txt --full --quiet)"
  status=$?
  set -e
  checksum_after="$(sha256sum "$output_blob" | cut -d ' ' -f 1)"
  if [ "$status" -ne 0 ]; then
    echo "ERROR: container runner failed for a valid snapshot ($version, exit=$status)." >&2
    echo "$scan_output" >&2
    exit 1
  fi
  if [ "$checksum_before" != "$checksum_after" ] || [ "$output_path" -ef "$output_blob" ]; then
    echo "ERROR: the container runner changed the blob or preserved its hard link ($version)." >&2
    exit 1
  fi
  if ! grep -Fq "Result: no corruption found" <<<"$scan_output" \
      || ! grep -Fq "Result: no corruption found" "$output_path"; then
    echo "ERROR: the scan result was not written to both the terminal and output file ($version)." >&2
    exit 1
  fi
  if grep -q '^#' "$output_path" || grep -q '^|' "$output_path"; then
    echo "ERROR: the optional output file is not plain text ($version)." >&2
    exit 1
  fi

  echo "=== Elasticsearch $version: detect corrupt blob ==="
  bad_repo="$TEMP_DIR/corrupt-repository"
  mkdir -p "$bad_repo"
  cp -a "$repo/." "$bad_repo/"
  blob="$(find "$bad_repo/indices" -type f -name '__*' -print -quit)"
  if [ -z "$blob" ]; then
    echo "ERROR: no segment blob was found in the $version snapshot." >&2
    exit 1
  fi
  python3 - "$blob" <<'PY'
import os
import sys

path = sys.argv[1]
with open(path, "r+b") as blob:
    blob.seek(os.path.getsize(path) // 2)
    original = blob.read(1)
    if not original:
        raise SystemExit("Test blob is empty.")
    blob.seek(-1, os.SEEK_CUR)
    blob.write(bytes([original[0] ^ 1]))
PY
  set +e
  audit_repo "$image" "$bad_repo" "/tmp/esaudit-state-corrupt-$version"
  status=$?
  set -e
  if [ "$status" -ne 2 ]; then
    echo "ERROR: expected exit code 2 for a corrupt blob; received $status." >&2
    exit 1
  fi

  rm -rf "$TEMP_DIR"
  TEMP_DIR=""
  echo "PASSED: Elasticsearch $version"
done

echo "Complete matrix: all 18 Elasticsearch 7.x minor versions passed."
