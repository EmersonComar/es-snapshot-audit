package com.esaudit.repo;

import org.elasticsearch.index.snapshots.blobstore.BlobStoreIndexShardSnapshot;
import org.elasticsearch.repositories.IndexId;
import org.elasticsearch.snapshots.SnapshotInfo;

import java.io.IOException;
import java.nio.file.Path;

/**
 * Reads snapshot metadata (SMILE format with its own checksum) using Elasticsearch's
 * {@code ChecksumBlobStoreFormat}, the same class used during a normal restore. It calls the
 * Elasticsearch parser directly on the file without using the REST API.
 *
 * <p>If a metadata file is corrupt, the read methods throw an {@link IOException}. This is recorded
 * as a {@link ManifestError}, because no file list is available to verify.
 */
public final class SnapshotMetadataReader {

    /** Reads a shard manifest ({@code indices/<id>/<shard>/snap-<uuid>.dat}). */
    public BlobStoreIndexShardSnapshot read(Path snapMetaFile) throws IOException {
        return ElasticsearchXContent.shardSnapshot(snapMetaFile);
    }

    /** Reads root snapshot metadata ({@code snap-<uuid>.dat}), which lists shards that failed. */
    public SnapshotInfo readSnapshotInfo(Path snapshotInfoFile) throws IOException {
        return ElasticsearchXContent.snapshotInfo(snapshotInfoFile);
    }

    /** Returns the path to a shard snapshot metadata file in an fs repository. */
    public static Path snapMetaPath(Path repoLocation, IndexId indexId, int shard, String snapshotUuid) {
        return repoShardDir(repoLocation, indexId, shard).resolve("snap-" + snapshotUuid + ".dat");
    }

    /** Returns the path to the root metadata file of a snapshot in an fs repository. */
    public static Path snapshotInfoPath(Path repoLocation, String snapshotUuid) {
        return repoLocation.resolve("snap-" + snapshotUuid + ".dat");
    }

    /** Returns the shard directory containing the blobs referenced by the metadata. */
    public static Path repoShardDir(Path repoLocation, IndexId indexId, int shard) {
        return repoLocation.resolve("indices").resolve(indexId.getId()).resolve(String.valueOf(shard));
    }
}
