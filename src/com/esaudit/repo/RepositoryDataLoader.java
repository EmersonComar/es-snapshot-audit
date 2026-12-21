package com.esaudit.repo;

import com.esaudit.util.EsAuditException;
import org.elasticsearch.common.bytes.BytesArray;
import org.elasticsearch.repositories.IndexId;
import org.elasticsearch.repositories.RepositoryData;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads the root repository metadata file (the {@code index-N} file with the highest generation)
 * and returns the {@code RepositoryData} mapping used by {@code BlobStoreRepository}.
 *
 * <p>This class does not query the cluster API or depend on the binary format of
 * {@code index.latest}. Elasticsearch also uses the highest-generation {@code index-N} file when
 * opening the repository, so this tool can run while the cluster is stopped.
 */
public final class RepositoryDataLoader {

    private static final Pattern GENERATION_PATTERN = Pattern.compile("^index-(\\d+)$");

    public RepositoryData load(Path repoLocation) throws IOException, EsAuditException {
        Path indexFile = findLatestIndexFile(repoLocation);
        long generation = parseGeneration(indexFile);
        byte[] raw = Files.readAllBytes(indexFile);

        try (java.io.Closeable parser = ElasticsearchXContent.parser(new BytesArray(raw))) {
            return ElasticsearchXContent.repositoryData(parser, generation);
        }
    }

    /** Filters by index name; a {@code null} or empty set includes all repository indices. */
    public static Map<String, IndexId> filterIndices(RepositoryData data, Set<String> nameFilter) {
        Map<String, IndexId> all = data.getIndices();
        if (nameFilter == null || nameFilter.isEmpty()) {
            return all;
        }
        Map<String, IndexId> filtered = new LinkedHashMap<>();
        for (String name : nameFilter) {
            IndexId found = all.get(name);
            if (found != null) {
                filtered.put(name, found);
            }
        }
        return filtered;
    }

    public static IndexId resolveIndexOrThrow(RepositoryData data, String indexName) throws EsAuditException {
        IndexId found = data.getIndices().get(indexName);
        if (found == null) {
            throw new EsAuditException("Index '" + indexName + "' was not found in the repository "
                    + "(known indices: " + data.getIndices().keySet() + ")");
        }
        return found;
    }

    private Path findLatestIndexFile(Path repoLocation) throws IOException, EsAuditException {
        Path latest = null;
        long latestGeneration = -1;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(repoLocation, "index-*")) {
            for (Path candidate : stream) {
                Matcher m = GENERATION_PATTERN.matcher(candidate.getFileName().toString());
                if (!m.matches()) {
                    continue;
                }
                long generation = Long.parseLong(m.group(1));
                if (generation > latestGeneration) {
                    latestGeneration = generation;
                    latest = candidate;
                }
            }
        }
        if (latest == null) {
            throw new EsAuditException("--repo-path does not contain an Elasticsearch snapshot repository "
                    + "(no index-N metadata file was found): " + repoLocation);
        }
        return latest;
    }

    private static long parseGeneration(Path indexFile) {
        Matcher m = GENERATION_PATTERN.matcher(indexFile.getFileName().toString());
        if (!m.matches()) {
            throw new IllegalStateException("Unexpected metadata file name: " + indexFile);
        }
        return Long.parseLong(m.group(1));
    }
}
