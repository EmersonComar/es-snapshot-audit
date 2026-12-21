package com.esaudit.repo;

/**
 * Snapshot, index, shard, and physical-name reference to a blob. The references in a
 * {@link BlobRecord} describe the affected snapshots when the blob is corrupt.
 */
public final class BlobReference {

    public final String indexName;
    public final String indexId;
    public final int shard;
    public final String snapshotName;
    public final String snapshotUuid;
    public final String physicalName;

    public BlobReference(
            String indexName,
            String indexId,
            int shard,
            String snapshotName,
            String snapshotUuid,
            String physicalName
    ) {
        this.indexName = indexName;
        this.indexId = indexId;
        this.shard = shard;
        this.snapshotName = snapshotName;
        this.snapshotUuid = snapshotUuid;
        this.physicalName = physicalName;
    }

    /** Returns a human-readable snapshot reference. */
    public String describe() {
        return "snapshot=" + snapshotName + " (uuid=" + snapshotUuid + ") index=" + indexName
                + " shard=" + shard + " file=" + physicalName;
    }
}
