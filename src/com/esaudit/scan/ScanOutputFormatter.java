package com.esaudit.scan;

import com.esaudit.repo.BlobRecord;
import com.esaudit.repo.BlobReference;
import com.esaudit.repo.ManifestError;
import com.esaudit.repo.SkippedShard;
import com.esaudit.verify.VerificationResult;

import java.time.Instant;
import java.time.format.DateTimeFormatter;

/** Formats scan results for the terminal or an optional plain-text output file. */
public final class ScanOutputFormatter {

    public String format(ScanOptions options, ScanSummary summary, int exitCode) {
        StringBuilder output = new StringBuilder();
        output.append("Elasticsearch snapshot repository audit\n");
        output.append("=======================================\n");
        output.append("Repository: ").append(options.repoPath.toAbsolutePath()).append('\n');
        output.append("Completed at: ").append(DateTimeFormatter.ISO_INSTANT.format(Instant.now())).append('\n');
        output.append("Mode: ").append(options.full ? "full" : "incremental").append('\n');
        output.append("Threads: ").append(options.threads).append('\n');
        output.append("Index filter: ")
                .append(options.indexFilter.isEmpty() ? "all indices" : options.indexFilter)
                .append("\n\n");

        output.append("Summary\n");
        output.append("-------\n");
        output.append("Unique blobs: ").append(summary.totalUniqueBlobs).append('\n');
        output.append("Verified in this run: ").append(summary.verifiedThisRun).append('\n');
        output.append("Skipped from cache: ").append(summary.skippedViaCache).append('\n');
        output.append("OK: ").append(summary.okCount).append('\n');
        output.append("Corrupt: ").append(summary.corruptCount).append('\n');
        output.append("Missing: ").append(summary.missingCount).append('\n');
        output.append("Inconclusive: ").append(summary.errorCount).append('\n');
        output.append("Unreadable snapshot metadata: ").append(summary.manifestErrors.size()).append('\n');
        output.append("Shards skipped (failed during snapshot): ").append(summary.skippedShards.size()).append('\n');

        if (!summary.manifestErrors.isEmpty()) {
            output.append("\nUnreadable snapshot metadata\n");
            output.append("----------------------------\n");
            for (ManifestError manifestError : summary.manifestErrors) {
                output.append(manifestError.describe()).append('\n');
            }
        }

        if (!summary.skippedShards.isEmpty()) {
            output.append("\nShards skipped (failed during snapshot)\n");
            output.append("---------------------------------------\n");
            for (SkippedShard skippedShard : summary.skippedShards) {
                output.append(skippedShard.describe()).append('\n');
            }
        }

        if (!summary.problems.isEmpty()) {
            output.append("\nBlob findings\n");
            output.append("-------------\n");
            for (VerificationResult result : summary.problems) {
                appendFinding(output, summary, result);
            }
        }

        output.append("\nResult: ").append(resultDescription(exitCode)).append('\n');
        output.append("Exit code: ").append(exitCode).append('\n');
        return output.toString();
    }

    private static void appendFinding(StringBuilder output, ScanSummary summary, VerificationResult result) {
        output.append('[').append(result.status).append("] ").append(result.key).append('\n');
        output.append("  Expected length: ").append(result.expectedLength).append('\n');
        output.append("  Actual length: ").append(result.actualLength).append('\n');
        output.append("  Metadata checksum: ").append(valueOrUnavailable(result.metadataChecksumBase36)).append('\n');
        output.append("  Computed checksum: ").append(valueOrUnavailable(result.computedChecksumBase36)).append('\n');
        output.append("  Footer checksum: ").append(valueOrUnavailable(result.footerChecksumBase36)).append('\n');
        output.append("  Details: ").append(result.detail).append('\n');

        BlobRecord record = summary.catalog.get(result.key.canonical());
        if (record != null && !record.references.isEmpty()) {
            output.append("  Affected snapshots:\n");
            for (BlobReference reference : record.references) {
                output.append("    ").append(reference.describe()).append('\n');
            }
        }
        output.append('\n');
    }

    private static String resultDescription(int exitCode) {
        switch (exitCode) {
            case 0:
                return "no corruption found";
            case 2:
                return "confirmed corruption or missing data";
            case 3:
                return "inconclusive checks found; no confirmed corruption";
            default:
                throw new IllegalArgumentException("Unexpected scan exit code: " + exitCode);
        }
    }

    private static String valueOrUnavailable(String value) {
        return value == null ? "unavailable" : value;
    }
}
