package com.esaudit.repo;

import java.nio.file.Path;

/**
 * Snapshot metadata that could not be read or parsed: either a shard manifest
 * ({@code indices/<id>/<shard>/snap-*.dat}) or the root metadata of a snapshot
 * ({@code snap-*.dat}). Unlike a corrupt data blob, the file list is unavailable, so the error is
 * recorded separately and catalog processing continues. Either kind blocks a restore.
 */
public final class ManifestError {

    /** Index name, or {@code null} for root snapshot metadata. */
    public final String indexName;
    public final String indexId;
    /** Shard number, or {@code -1} for root snapshot metadata. */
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

    /** Creates an error for unreadable root snapshot metadata ({@code snap-<uuid>.dat}). */
    public static ManifestError forSnapshot(String snapshotName, String snapshotUuid, Path path, String reason) {
        return new ManifestError(null, null, -1, snapshotName, snapshotUuid, path, reason);
    }

    public boolean isSnapshotLevel() {
        return indexName == null;
    }

    /** Returns a human-readable description of the error. */
    public String describe() {
        if (isSnapshotLevel()) {
            return "Snapshot metadata: " + manifestPath + " (snapshot=" + snapshotName + "): " + reason;
        }
        return "Manifest: " + manifestPath + " (index=" + indexName + ", shard=" + shard
                + ", snapshot=" + snapshotName + "): " + reason;
    }
}
