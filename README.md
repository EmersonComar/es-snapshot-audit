# es-snapshot-audit

Read-only integrity scanner for Elasticsearch filesystem (`fs`) snapshot
repositories. It checks Lucene file checksums against snapshot metadata before
a restore is needed. The scan reads repository files directly; the cluster
does not need to be running.

## Why

Elasticsearch 7.x has no native API to verify the contents of existing
snapshot blobs:

- `_verify` checks repository access, not stored snapshot data.
- `_analyze` (7.12+) tests with synthetic blobs.
- `_verify_integrity` was introduced as experimental in Elasticsearch 8.16.
  Setting `verify_blob_contents=true` reads every blob.

See the [official API documentation][verify-integrity-api].

## Checks and safety

The scanner validates Lucene footer CRC32 checksums and compares them with the
checksums recorded in snapshot metadata. Shared blobs are verified only once.
The incremental state cache stores successful checks only; failed and
inconclusive checks are retried on each run.

Shards that failed while a snapshot was taken (`PARTIAL` snapshots) have no
manifest and no data in the repository. They are identified from the root
snapshot metadata, the same source Elasticsearch uses to restore such shards as
empty, and are reported as skipped. They do not affect the exit code.
Unreadable root snapshot metadata is reported as a blocking error.

Repository data is never modified. The required `--state` file and optional
`--output-file` must be outside the repository and must not pass through a
symbolic link at any point of their path, including parent directories (for
example `/var/run` on a merged-`/usr` system). Both files are written
atomically and created with owner-only permissions. Results are always printed
to the terminal. Use an operating-system account or read-only mount that
prevents writes to the repository.

The state file is trusted on the next incremental run: a recorded entry means
the blob is skipped. Keep it writable only by the account that runs the audit,
and run `--full` periodically so that every blob is read again.

Options are parsed strictly. Unknown options, repeated options, flags given a
value, and value options without a value are rejected with exit code `1`, and
every name passed to `--index` must exist in the repository. A typo fails the
run instead of silently changing what is scanned or where output is written.

## Usage

Build against the Elasticsearch installation used to create or read the
repository, then run the scan:

```sh
scripts/build.sh /usr/share/elasticsearch
scripts/run.sh -- scan \
  --repo-path /var/backups/elasticsearch \
  --state /var/lib/es-snapshot-audit/state
```

Add `--output-file /var/log/es-snapshot-audit/scan.txt` to save a formatted
text copy of the summary and findings.

`run.sh` loads the libraries from `/usr/share/elasticsearch` by default. If
the build used another installation, pass it before the `--` separator:
`scripts/run.sh /opt/elasticsearch -- scan ...`. Both scripts honour
`ESAUDIT_BUILD_DIR` to place the compiled classes somewhere other than `out/`.

### Deployment to another host

`scripts/deploy.sh user@host [/opt/es-snapshot-audit]` copies `src/`,
`scripts/`, and `tests/` with `rsync`. Binaries are never distributed: each
host compiles against its own Elasticsearch and Lucene jars with `build.sh`.
`scripts/fetch-dev-libs.sh user@host [es_home]` copies the jars of a reference
host into the git-ignored `.dev-libs/` directory for IDE use only; `build.sh`
never reads it.

## Containerized execution

For stronger isolation, use the Docker wrapper. It builds against the selected
official Elasticsearch image, mounts the project and snapshot repository
read-only, disables networking, and keeps build files in a temporary filesystem.
It does not start an Elasticsearch node.

The container runs as the owner of the output directory, so create that
directory for the unprivileged user that will run the wrapper. A root-owned
output directory makes the container run as root inside its sandbox. The output
directory must be writable and separate from both the repository and project.
The wrapper stores its cache as `state.tsv` in that directory. The optional
`--output-file` value must be a file name within the output directory.

```sh
sudo install -d -o "$USER" -g "$USER" /var/lib/es-snapshot-audit
scripts/run-container.sh 7.17.29 \
  /var/backups/elasticsearch \
  /var/lib/es-snapshot-audit \
  --full --output-file scan.txt
```

Use the Elasticsearch version associated with the repository. Docker downloads
the official image if it is not already available locally. Other scan options,
such as `--threads`, `--index`, and `--quiet`, can be passed to the wrapper.

### Options

Options may be written as `--option value` or `--option=value`.

- `--repo-path <path>`: filesystem snapshot repository path (required).
- `--state <path>`: incremental cache path (required; outside the repository).
- `--output-file <path>`: optional plain-text summary and findings.
- `--full`: verify all blobs, ignoring cached successful checks.
- `--threads <n>`: verification thread count (default: `4`).
- `--index <name1,name2>`: limit the scan to selected indices; every name must
  exist in the repository.
- `--quiet`: suppress per-blob progress; the final summary is still printed.

### Exit codes

- `0`: no corruption found.
- `1`: invalid configuration, options, or paths.
- `2`: confirmed corruption, missing blob, or unreadable snapshot or shard
  metadata.
- `3`: inconclusive checks only.
- `4`: unexpected failure.

## Scope

Supports local `fs` repositories and Elasticsearch 7.0–7.17. The build uses
the target installation's Elasticsearch and Lucene libraries to accommodate
version-specific internal APIs. Cloud repositories (`s3`, `azure`, `gcs`) are
not supported.

## Validation

The Docker matrix builds against each version and tests a real snapshot,
including a `PARTIAL` snapshot with a failed shard, write-path and
option-parsing protections, rejection of unknown `--index` names, output-file
hard-link safety, and corrupt-blob detection. Run it with Docker, `curl`,
`python3`, and `sha256sum`:

```sh
bash tests/test-version-matrix.sh
ES_TEST_VERSIONS="7.17.29 7.10.2" bash tests/test-version-matrix.sh   # subset
```

`tests/test-safety.sh <ES_HOME>` runs the write-path and option-parsing checks
alone on any host where the project has been built.

Latest tested patch for each Elasticsearch 7.x minor:

```text
7.0.1  7.1.1  7.2.1  7.3.2  7.4.2  7.5.2
7.6.2  7.7.1  7.8.1  7.9.3  7.10.2 7.11.2
7.12.1 7.13.4 7.14.2 7.15.2 7.16.3 7.17.29
```

All 18 versions passed on 2026-12-12 with the previous revision. On 2026-12-21
the current revision was validated against the 7.17.29 and 7.0.1 images and on
a Debian 12 host running Elasticsearch 7.17.29; the full matrix was not re-run.
Elasticsearch 8.16.6 was tested separately using its native `_verify_integrity`
API: 4 blobs verified, `result=pass`, and `total_anomalies=0`. This does not
indicate 8.x support by this tool.

[verify-integrity-api]: https://www.elastic.co/docs/api/elasticsearch/operation/operation-snapshot-repository-verify-integrity
