package com.esaudit.repo;

/**
 * A shard that failed while its snapshot was taken, as recorded in the root snapshot metadata of a
 * {@code PARTIAL} snapshot. It has no shard manifest and no data in the repository, so there is
 * nothing to verify. Elasticsearch restores such shards as empty; the scan reports them without
 * treating them as corruption.
 */
public final class SkippedShard {

    public final String indexName;
    public final String indexId;
    public final int shard;
    public final String snapshotName;
    public final String snapshotUuid;
    public final String reason;

    public SkippedShard(
            String indexName,
            String indexId,
            int shard,
            String snapshotName,
            String snapshotUuid,
            String reason
    ) {
        this.indexName = indexName;
        this.indexId = indexId;
        this.shard = shard;
        this.snapshotName = snapshotName;
        this.snapshotUuid = snapshotUuid;
        this.reason = reason;
    }

    /** Returns a human-readable description of the skipped shard. */
    public String describe() {
        return "snapshot=" + snapshotName + " (uuid=" + snapshotUuid + ") index=" + indexName
                + " shard=" + shard + ": " + reason;
    }
}
