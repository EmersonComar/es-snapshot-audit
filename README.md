# es-snapshot-audit

Read-only integrity scanner for Elasticsearch filesystem (`fs`) snapshot
repositories. It checks Lucene file checksums against snapshot metadata before
a restore is needed. The scan reads repository files directly; the cluster
does not need to be running.

## Why

Elasticsearch 7.x has no native API to verify the contents of existing
snapshot blobs:

- `_verify` checks repository access, not stored snapshot data.
- `_analyze` (7.13+) tests with synthetic blobs.
- `_verify_integrity` was introduced as experimental in Elasticsearch 8.16.
  Setting `verify_blob_contents=true` reads every blob.

See the [official API documentation][verify-integrity-api].

## Checks and safety

The scanner validates Lucene footer CRC32 checksums and compares them with the
checksums recorded in snapshot metadata. Shared blobs are verified only once.
The incremental state cache stores successful checks only; failed and
inconclusive checks are retried on each run.

Repository data is never modified. The required `--state` file and optional
`--output-file` must be outside the repository. The output file is plain text,
written atomically, and results are always printed to the terminal. Use an
operating-system account or read-only mount that prevents writes to the
repository.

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

## Containerized execution

For stronger isolation, use the Docker wrapper. It builds against the selected
official Elasticsearch image, mounts the project and snapshot repository
read-only, disables networking, and keeps build files in a temporary filesystem.
It does not start an Elasticsearch node.

Run as an unprivileged host user with read access to the repository. The output
directory must be writable and separate from both the repository and project.
The wrapper stores its cache as `state.tsv` in that directory. The optional
`--output-file` value must be a file name within the output directory.

```sh
mkdir -p /var/lib/es-snapshot-audit
scripts/run-container.sh 7.17.29 \
  /var/backups/elasticsearch \
  /var/lib/es-snapshot-audit \
  --full --output-file scan.txt
```

Use the Elasticsearch version associated with the repository. Docker downloads
the official image if it is not already available locally. Other scan options,
such as `--threads`, `--index`, and `--quiet`, can be passed to the wrapper.

### Options

- `--repo-path <path>`: filesystem snapshot repository path (required).
- `--state <path>`: incremental cache path (required; outside the repository).
- `--output-file <path>`: optional plain-text summary and findings.
- `--full`: verify all blobs, ignoring cached successful checks.
- `--threads <n>`: verification thread count (default: `4`).
- `--index <name1,name2>`: limit the scan to selected indices.
- `--quiet`: suppress per-blob progress; the final summary is still printed.

### Exit codes

- `0`: no corruption found.
- `1`: invalid configuration or paths.
- `2`: confirmed corruption, missing blob, or unreadable shard metadata.
- `3`: inconclusive checks only.
- `4`: unexpected failure.

## Scope

Supports local `fs` repositories and Elasticsearch 7.0–7.17. The build uses
the target installation's Elasticsearch and Lucene libraries to accommodate
version-specific internal APIs. Cloud repositories (`s3`, `azure`, `gcs`) are
not supported.


## Validation

The Docker matrix builds against each version and tests a real snapshot,
write-path protections, output-file hard-link safety, and corrupt-blob
detection. Run it with Docker, `curl`, `python3`, and `sha256sum`:

```sh
bash tests/test-version-matrix.sh
```

Latest tested patch for each Elasticsearch 7.x minor:

```text
7.0.1  7.1.1  7.2.1  7.3.2  7.4.2  7.5.2
7.6.2  7.7.1  7.8.1  7.9.3  7.10.2 7.11.2
7.12.1 7.13.4 7.14.2 7.15.2 7.16.3 7.17.29
```

All 18 versions passed on 2026-12-12. Elasticsearch 8.16.6 was tested
separately using its native `_verify_integrity` API: 4 blobs verified,
`result=pass`, and `total_anomalies=0`. This does not indicate 8.x support by
this tool.

[verify-integrity-api]: https://www.elastic.co/docs/api/elasticsearch/operation/operation-snapshot-repository-verify-integrity
