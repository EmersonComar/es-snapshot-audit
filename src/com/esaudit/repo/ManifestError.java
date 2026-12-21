package com.esaudit.repo;

import java.nio.file.Path;

/**
 * A shard snapshot metadata file ({@code snap-*.dat}) could not be read or parsed. Unlike a
 * corrupt data blob, its file list is unavailable. The error is recorded separately, and catalog
 * processing continues.
 */
public final class ManifestError {

    public final String indexName;
    public final String indexId;
    public final int shard;
    public final String snapshotName;
    public final String snapshotUuid;
    public final Path manifestPath;
    public final String reason;

    public ManifestError(
            String indexName,
            String indexId,
            int shard,
            String snapshotName,
            String snapshotUuid,
            Path manifestPath,
            String reason
    ) {
        this.indexName = indexName;
        this.indexId = indexId;
        this.shard = shard;
        this.snapshotName = snapshotName;
        this.snapshotUuid = snapshotUuid;
        this.manifestPath = manifestPath;
        this.reason = reason;
    }
}
