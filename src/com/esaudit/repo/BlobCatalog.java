package com.esaudit.repo;

import org.elasticsearch.index.snapshots.blobstore.BlobStoreIndexShardSnapshot;
import org.elasticsearch.repositories.IndexId;
import org.elasticsearch.repositories.RepositoryData;
import org.elasticsearch.snapshots.SnapshotId;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.nio.file.DirectoryStream;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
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
 * <p>A manifest read failure does not abort catalog construction. It is recorded in
 * {@code manifestErrors}, and processing continues.
 */
public final class BlobCatalog {

    public static final class BuildResult {
        public final Map<String, BlobRecord> blobsByKey;
        public final List<ManifestError> manifestErrors;

        BuildResult(Map<String, BlobRecord> blobsByKey, List<ManifestError> manifestErrors) {
            this.blobsByKey = blobsByKey;
            this.manifestErrors = manifestErrors;
        }
    }

    private final SnapshotMetadataReader metadataReader = new SnapshotMetadataReader();

    public BuildResult build(Path repoPath, RepositoryData repoData, Set<String> indexNameFilter) throws IOException {
        Map<String, BlobRecord> blobsByKey = new LinkedHashMap<>();
        List<ManifestError> manifestErrors = new ArrayList<>();

        Map<String, IndexId> indices = RepositoryDataLoader.filterIndices(repoData, indexNameFilter);

        for (IndexId indexId : indices.values()) {
            List<Integer> shardIds = shardIds(repoPath, indexId, repoData);
            Collection<SnapshotId> snapshots = repoData.getSnapshots(indexId);

            for (int shard : shardIds) {
                Path shardDir = SnapshotMetadataReader.repoShardDir(repoPath, indexId, shard);

                for (SnapshotId snapId : snapshots) {
                    Path manifestPath = SnapshotMetadataReader.snapMetaPath(repoPath, indexId, shard, snapId.getUUID());
                    BlobStoreIndexShardSnapshot manifest;
                    try {
                        manifest = metadataReader.read(manifestPath);
                    } catch (IOException e) {
                        manifestErrors.add(new ManifestError(indexId.getName(), indexId.getId(), shard,
                                snapId.getName(), snapId.getUUID(), manifestPath, String.valueOf(e.getMessage())));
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

        return new BuildResult(blobsByKey, manifestErrors);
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
        if (!java.nio.file.Files.isDirectory(indexDir)) {
            return new ArrayList<>(ids);
        }
        try (DirectoryStream<Path> stream = java.nio.file.Files.newDirectoryStream(indexDir)) {
            for (Path child : stream) {
                if (!java.nio.file.Files.isDirectory(child)) {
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
