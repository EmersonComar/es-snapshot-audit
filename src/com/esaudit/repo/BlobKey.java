package com.esaudit.repo;

import java.util.Objects;

/**
 * Unique identity of a physical repository blob. Incremental snapshots can refer to the same blob,
 * but only within the same index and shard.
 */
public final class BlobKey {

    public final String indexId;
    public final int shard;
    public final String blobName;

    public BlobKey(String indexId, int shard, String blobName) {
        this.indexId = indexId;
        this.shard = shard;
        this.blobName = blobName;
    }

    /** Returns the canonical key used by maps and the state cache. */
    public String canonical() {
        return indexId + "/" + shard + "/" + blobName;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (!(o instanceof BlobKey)) {
            return false;
        }
        BlobKey other = (BlobKey) o;
        return shard == other.shard && indexId.equals(other.indexId) && blobName.equals(other.blobName);
    }

    @Override
    public int hashCode() {
        return Objects.hash(indexId, shard, blobName);
    }

    @Override
    public String toString() {
        return canonical();
    }
}
