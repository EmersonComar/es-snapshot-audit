package com.esaudit.repo;

import org.elasticsearch.index.snapshots.blobstore.BlobStoreIndexShardSnapshot;
import org.elasticsearch.repositories.IndexId;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Reads shard metadata from a snapshot (SMILE format with its own checksum) using Elasticsearch's
 * {@code ChecksumBlobStoreFormat}, the same class used during a normal restore. It calls the
 * Elasticsearch parser directly on the file without using the REST API.
 *
 * <p>If a {@code snap-*.dat} file is corrupt, {@code read()} throws an {@link IOException}. This
 * is recorded as a {@link ManifestError}, because no file list is available to verify.
 */
public final class SnapshotMetadataReader {

    public BlobStoreIndexShardSnapshot read(Path snapMetaFile) throws IOException {
        return ElasticsearchXContent.shardSnapshot(snapMetaFile);
    }

    /** Returns the path to a shard snapshot metadata file in an fs repository. */
    public static Path snapMetaPath(Path repoLocation, IndexId indexId, int shard, String snapshotUuid) {
        return repoShardDir(repoLocation, indexId, shard).resolve("snap-" + snapshotUuid + ".dat");
    }

    /** Returns the shard directory containing the blobs referenced by the metadata. */
    public static Path repoShardDir(Path repoLocation, IndexId indexId, int shard) {
        return repoLocation.resolve("indices").resolve(indexId.getId()).resolve(String.valueOf(shard));
    }
}
