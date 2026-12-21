package com.esaudit.repo;

import org.elasticsearch.index.snapshots.blobstore.BlobStoreIndexShardSnapshot;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Deduplicated catalog entry for a blob. The {@code fileInfo} instance represents all references
 * to the same {@link BlobKey}, which share the same content, checksum, and length.
 */
public final class BlobRecord {

    public final BlobKey key;
    public final Path shardDir;
    public final BlobStoreIndexShardSnapshot.FileInfo fileInfo;
    public final List<BlobReference> references = new ArrayList<>();

    public BlobRecord(BlobKey key, Path shardDir, BlobStoreIndexShardSnapshot.FileInfo fileInfo) {
        this.key = key;
        this.shardDir = shardDir;
        this.fileInfo = fileInfo;
    }

    public void addReference(BlobReference ref) {
        references.add(ref);
    }
}
