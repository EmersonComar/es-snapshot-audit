package com.esaudit.repo;

import org.elasticsearch.index.snapshots.blobstore.BlobStoreIndexShardSnapshot;
import org.elasticsearch.repositories.IndexId;
import org.elasticsearch.repositories.RepositoryData;
import org.elasticsearch.snapshots.SnapshotId;
import org.elasticsearch.snapshots.SnapshotInfo;
import org.elasticsearch.snapshots.SnapshotShardFailure;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/**
 * Builds a deduplicated repository blob catalog. Each shard snapshot manifest contributes its
 * {@code FileInfo} entries to a {@link BlobRecord}; blobs shared by incremental snapshots are
 * verified only once.
 *
 * <p>A metadata read failure does not abort catalog construction. It is recorded in
 * {@code manifestErrors}, and processing continues.
 *
 * <p>Shards that failed while a snapshot was taken ({@code PARTIAL} snapshots) have no manifest and
 * no data in the repository. They are listed in the root snapshot metadata, which is the same source
 * Elasticsearch uses to restore such shards as empty, and are reported in {@code skippedShards}
 * rather than as unreadable manifests.
 */
public final class BlobCatalog {

    public static final class BuildResult {
        public final Map<String, BlobRecord> blobsByKey;
        public final List<ManifestError> manifestErrors;
        public final List<SkippedShard> skippedShards;

        BuildResult(Map<String, BlobRecord> blobsByKey, List<ManifestError> manifestErrors,
                    List<SkippedShard> skippedShards) {
            this.blobsByKey = blobsByKey;
            this.manifestErrors = manifestErrors;
            this.skippedShards = skippedShards;
        }
    }

    private final SnapshotMetadataReader metadataReader = new SnapshotMetadataReader();

    public BuildResult build(Path repoPath, RepositoryData repoData, Set<String> indexNameFilter) throws IOException {
        Map<String, BlobRecord> blobsByKey = new LinkedHashMap<>();
        List<ManifestError> manifestErrors = new ArrayList<>();
        List<SkippedShard> skippedShards = new ArrayList<>();
        // Failed shards by snapshot UUID, then index name, then shard number, with the failure reason.
        Map<String, Map<String, Map<Integer, String>>> failedShardsBySnapshot = new HashMap<>();

        Map<String, IndexId> indices = RepositoryDataLoader.filterIndices(repoData, indexNameFilter);

        for (IndexId indexId : indices.values()) {
            List<Integer> shardIds = shardIds(repoPath, indexId, repoData);
            Collection<SnapshotId> snapshots = repoData.getSnapshots(indexId);

            for (int shard : shardIds) {
                Path shardDir = SnapshotMetadataReader.repoShardDir(repoPath, indexId, shard);

                for (SnapshotId snapId : snapshots) {
                    Map<String, Map<Integer, String>> failedShards = failedShardsBySnapshot.get(snapId.getUUID());
                    if (failedShards == null) {
                        failedShards = readFailedShards(repoPath, snapId, manifestErrors);
                        failedShardsBySnapshot.put(snapId.getUUID(), failedShards);
                    }
                    String failureReason = failedShards.getOrDefault(indexId.getName(), Map.of()).get(shard);
                    if (failureReason != null) {
                        skippedShards.add(new SkippedShard(indexId.getName(), indexId.getId(), shard,
                                snapId.getName(), snapId.getUUID(), failureReason));
                        continue;
                    }

                    Path manifestPath = SnapshotMetadataReader.snapMetaPath(repoPath, indexId, shard, snapId.getUUID());
                    BlobStoreIndexShardSnapshot manifest;
                    try {
                        manifest = metadataReader.read(manifestPath);
                    } catch (IOException e) {
                        manifestErrors.add(new ManifestError(indexId.getName(), indexId.getId(), shard,
                                snapId.getName(), snapId.getUUID(), manifestPath, describeReadError(e)));
                        continue;
                    }

                    for (BlobStoreIndexShardSnapshot.FileInfo fi : manifest.indexFiles()) {
                        BlobKey key = new BlobKey(indexId.getId(), shard, fi.name());
                        BlobRecord rec = blobsByKey.computeIfAbsent(key.canonical(),
                                k -> new BlobRecord(key, shardDir, fi));
                        rec.addReference(new BlobReference(indexId.getName(), indexId.getId(), shard,
                                snapId.getName(), snapId.getUUID(), fi.physicalName()));
                    }
                }
            }
        }

        return new BuildResult(blobsByKey, manifestErrors, skippedShards);
    }

    /**
     * Returns the shards that failed in a snapshot, keyed by index name and shard number, from the
     * root snapshot metadata. Unreadable root metadata is recorded as a blocking error: without it
     * Elasticsearch cannot list or restore the snapshot.
     */
    private Map<String, Map<Integer, String>> readFailedShards(Path repoPath, SnapshotId snapId,
                                                              List<ManifestError> manifestErrors) {
        Path path = SnapshotMetadataReader.snapshotInfoPath(repoPath, snapId.getUUID());
        Map<String, Map<Integer, String>> failedShards = new HashMap<>();
        SnapshotInfo info;
        try {
            info = metadataReader.readSnapshotInfo(path);
        } catch (IOException e) {
            manifestErrors.add(ManifestError.forSnapshot(snapId.getName(), snapId.getUUID(), path,
                    describeReadError(e)));
            return failedShards;
        }

        List<SnapshotShardFailure> failures = info.shardFailures();
        if (failures == null) {
            return failedShards;
        }
        for (SnapshotShardFailure failure : failures) {
            String reason = failure.reason() == null || failure.reason().isEmpty()
                    ? "shard failed during the snapshot"
                    : failure.reason();
            failedShards.computeIfAbsent(failure.index(), name -> new HashMap<>()).put(failure.shardId(), reason);
        }
        return failedShards;
    }

    private static String describeReadError(IOException e) {
        if (e instanceof NoSuchFileException) {
            return "file is missing: " + e.getMessage();
        }
        return String.valueOf(e.getMessage());
    }

    private static List<Integer> shardIds(Path repoPath, IndexId indexId, RepositoryData repoData) throws IOException {
        try {
            Method shardGenerationsMethod = repoData.getClass().getMethod("shardGenerations");
            Object shardGenerations = shardGenerationsMethod.invoke(repoData);
            Method getGensMethod = shardGenerations.getClass().getMethod("getGens", IndexId.class);
            Object generations = getGensMethod.invoke(shardGenerations, indexId);
            if (generations instanceof Map<?, ?>) {
                TreeSet<Integer> ids = new TreeSet<>();
                for (Object id : ((Map<?, ?>) generations).keySet()) {
                    if (id instanceof Number) {
                        ids.add(((Number) id).intValue());
                    }
                }
                return ids.isEmpty() ? shardDirectories(repoPath, indexId) : new ArrayList<>(ids);
            }
            int count;
            if (generations instanceof Collection<?>) {
                count = ((Collection<?>) generations).size();
            } else {
                count = ((Number) generations.getClass().getMethod("size").invoke(generations)).intValue();
            }
            if (count == 0) {
                return shardDirectories(repoPath, indexId);
            }
            List<Integer> ids = new ArrayList<>(count);
            for (int shard = 0; shard < count; shard++) {
                ids.add(shard);
            }
            return ids;
        } catch (NoSuchMethodException e) {
            return shardDirectories(repoPath, indexId);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IOException("Unable to read shard generations for index " + indexId.getName(), e);
        }
    }

    private static List<Integer> shardDirectories(Path repoPath, IndexId indexId) throws IOException {
        Path indexDir = repoPath.resolve("indices").resolve(indexId.getId());
        TreeSet<Integer> ids = new TreeSet<>();
        if (!Files.isDirectory(indexDir)) {
            return new ArrayList<>(ids);
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(indexDir)) {
            for (Path child : stream) {
                if (!Files.isDirectory(child)) {
                    continue;
                }
                try {
                    ids.add(Integer.parseInt(child.getFileName().toString()));
                } catch (NumberFormatException ignored) {
                    // Index metadata files and other non-shard entries are not shard directories.
                }
            }
        }
        return new ArrayList<>(ids);
    }
}
