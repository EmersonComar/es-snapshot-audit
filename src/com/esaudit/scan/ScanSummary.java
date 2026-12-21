package com.esaudit.scan;

import com.esaudit.repo.BlobCatalog;
import com.esaudit.repo.BlobRecord;
import com.esaudit.repo.ManifestError;
import com.esaudit.repo.SkippedShard;
import com.esaudit.verify.VerificationResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Aggregated results from one {@code scan} execution. */
public final class ScanSummary {

    public int totalUniqueBlobs;
    public int verifiedThisRun;
    public int skippedViaCache;
    public int okCount;
    public int corruptCount;
    public int missingCount;
    public int errorCount;
    public final List<VerificationResult> problems = new ArrayList<>();
    public final List<ManifestError> manifestErrors = new ArrayList<>();
    /** Shards that failed during their snapshot and therefore have nothing to verify. */
    public final List<SkippedShard> skippedShards = new ArrayList<>();
    public Map<String, BlobRecord> catalog;

    public static ScanSummary build(BlobCatalog.BuildResult built, List<BlobRecord> skipped,
                                     List<VerificationResult> results) {
        ScanSummary s = new ScanSummary();
        s.catalog = built.blobsByKey;
        s.manifestErrors.addAll(built.manifestErrors);
        s.skippedShards.addAll(built.skippedShards);
        s.totalUniqueBlobs = built.blobsByKey.size();
        s.skippedViaCache = skipped.size();
        s.verifiedThisRun = results.size();
        s.okCount = skipped.size();

        for (VerificationResult r : results) {
            switch (r.status) {
                case OK:
                    s.okCount++;
                    break;
                case CORRUPT:
                    s.corruptCount++;
                    s.problems.add(r);
                    break;
                case MISSING:
                    s.missingCount++;
                    s.problems.add(r);
                    break;
                case ERROR:
                    s.errorCount++;
                    s.problems.add(r);
                    break;
            }
        }
        return s;
    }

    /** Returns whether the scan found confirmed corruption, missing data, or unreadable metadata. */
    public boolean hasBlockingFindings() {
        return corruptCount > 0 || missingCount > 0 || !manifestErrors.isEmpty();
    }

    /** Returns whether the scan found inconclusive errors. */
    public boolean hasInconclusiveFindings() {
        return errorCount > 0;
    }
}
