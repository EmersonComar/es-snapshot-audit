package com.esaudit.cache;

import com.esaudit.repo.BlobKey;
import com.esaudit.util.EsAuditException;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Incremental cache of verified blobs, stored as tab-separated text with a
 * {@code # repo-path=...} header to prevent reuse with another repository.
 *
 * <p>Only {@code OK} entries are persisted. {@code CORRUPT}, {@code MISSING}, and {@code ERROR}
 * entries are always verified again, even without {@code --full}. This ensures that a previous
 * result does not hide a change to the repository.
 *
 * <p>Writes are atomic: a random, owner-only temporary file is created in the destination directory
 * and moved into place with {@code ATOMIC_MOVE} and {@code REPLACE_EXISTING}. The state file is
 * therefore created with owner-only permissions.
 *
 * <p>This class is not thread-safe. {@code recordOk} is called sequentially by the
 * {@code ScanOrchestrator} thread.
 */
public final class StateCache {

    private static final String HEADER_LINE = "# es-snapshot-audit-state v1";
    private static final String REPO_PATH_PREFIX = "# repo-path=";
    private static final DateTimeFormatter ISO = DateTimeFormatter.ISO_INSTANT;

    public static final class Entry {
        public final String indexId;
        public final int shard;
        public final String blobName;
        public final String metadataChecksum;
        public final long length;
        public final Instant verifiedAt;

        Entry(String indexId, int shard, String blobName, String metadataChecksum, long length, Instant verifiedAt) {
            this.indexId = indexId;
            this.shard = shard;
            this.blobName = blobName;
            this.metadataChecksum = metadataChecksum;
            this.length = length;
            this.verifiedAt = verifiedAt;
        }

        String key() {
            return indexId + "/" + shard + "/" + blobName;
        }
    }

    private final Map<String, Entry> okEntries;

    private StateCache(Map<String, Entry> okEntries) {
        this.okEntries = okEntries;
    }

    public static StateCache load(Path stateFile, Path repoPath) throws IOException, EsAuditException {
        Path repoAbs = repoPath.toAbsolutePath().normalize();
        Map<String, Entry> entries = new LinkedHashMap<>();

        if (!Files.exists(stateFile)) {
            return new StateCache(entries);
        }

        int lineNo = 0;
        try (BufferedReader reader = Files.newBufferedReader(stateFile, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                lineNo++;
                if (line.isBlank()) {
                    continue;
                }

                if (line.startsWith(REPO_PATH_PREFIX)) {
                    String recorded = line.substring(REPO_PATH_PREFIX.length()).trim();
                    Path recordedAbs = Paths.get(recorded).toAbsolutePath().normalize();
                    if (!recordedAbs.equals(repoAbs)) {
                        throw new EsAuditException("State file '" + stateFile + "' was created for a different "
                                + "repository (" + recordedAbs + "), not " + repoAbs
                                + ". Use a correct --state path or remove the file if this is intentional.");
                    }
                    continue;
                }
                if (line.startsWith("#")) {
                    continue;
                }

                String[] cols = line.split("\t");
                if (cols.length != 7) {
                    System.err.println("WARNING: ignoring state cache line " + lineNo
                            + " (unexpected format): " + line);
                    continue;
                }
                try {
                    String indexId = cols[0];
                    int shard = Integer.parseInt(cols[1]);
                    String blobName = cols[2];
                    String status = cols[3];
                    long length = Long.parseLong(cols[4]);
                    String checksum = cols[5];
                    Instant verifiedAt = Instant.parse(cols[6]);
                    if (!"OK".equals(status)) {
                        continue;
                    }
                    Entry entry = new Entry(indexId, shard, blobName, checksum, length, verifiedAt);
                    entries.put(entry.key(), entry);
                } catch (RuntimeException e) {
                    System.err.println("WARNING: ignoring state cache line " + lineNo + " (" + e + "): " + line);
                }
            }
        }

        return new StateCache(entries);
    }

    /** Returns whether the cache contains an OK entry matching the current checksum and length. */
    public boolean hasValidOkEntry(BlobKey key, String expectedChecksum, long expectedLength) {
        Entry e = okEntries.get(key.canonical());
        if (e == null) {
            return false;
        }
        return e.length == expectedLength && e.metadataChecksum.equals(expectedChecksum);
    }

    public void recordOk(BlobKey key, long length, String metadataChecksum) {
        Entry entry = new Entry(key.indexId, key.shard, key.blobName, metadataChecksum, length, Instant.now());
        okEntries.put(entry.key(), entry);
    }

    public void save(Path stateFile, Path repoPath) throws IOException {
        Path absStateFile = stateFile.toAbsolutePath();
        Path parent = absStateFile.getParent();
        if (parent == null) {
            throw new IOException("Unable to determine the state directory: " + stateFile);
        }
        Files.createDirectories(parent);

        // A random, owner-only temporary file avoids a predictable name that another local user could
        // pre-create or point at a symbolic link; the rename then replaces the state file atomically.
        Path tmp = Files.createTempFile(parent, "." + absStateFile.getFileName() + ".", ".tmp");
        try {
            try (BufferedWriter writer = Files.newBufferedWriter(tmp, StandardCharsets.UTF_8,
                    StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
                writer.write(HEADER_LINE);
                writer.newLine();
                writer.write(REPO_PATH_PREFIX + repoPath.toAbsolutePath().normalize());
                writer.newLine();
                writer.write("# generated-at=" + ISO.format(Instant.now()));
                writer.newLine();
                for (Entry e : okEntries.values()) {
                    writer.write(e.indexId + "\t" + e.shard + "\t" + e.blobName + "\tOK\t" + e.length + "\t"
                            + e.metadataChecksum + "\t" + ISO.format(e.verifiedAt));
                    writer.newLine();
                }
            }
            Files.move(tmp, absStateFile, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException e) {
            try {
                Files.deleteIfExists(tmp);
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
    }
}
