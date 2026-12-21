package com.esaudit.scan;

import com.esaudit.cache.StateCache;
import com.esaudit.repo.BlobCatalog;
import com.esaudit.repo.BlobRecord;
import com.esaudit.repo.RepositoryDataLoader;
import com.esaudit.util.EsAuditException;
import com.esaudit.verify.BlobByteSourceResolver;
import com.esaudit.verify.ByteSource;
import com.esaudit.verify.ChecksumVerifier;
import com.esaudit.verify.VerificationResult;
import com.esaudit.verify.VerificationStatus;
import org.elasticsearch.repositories.RepositoryData;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Coordinates the {@code scan} command. Cache and output-file paths are validated at runtime so
 * they cannot resolve inside {@code --repo-path}; repository blobs and metadata remain read-only.
 * Every {@code --index} name must exist in the repository, so a typo cannot produce an empty scan
 * that reports success.
 */
public final class ScanOrchestrator {

    private final ChecksumVerifier verifier = new ChecksumVerifier();

    public ScanSummary run(ScanOptions options) throws IOException, EsAuditException {
        validate(options);

        RepositoryData repositoryData = new RepositoryDataLoader().load(options.repoPath);
        for (String indexName : options.indexFilter) {
            RepositoryDataLoader.resolveIndexOrThrow(repositoryData, indexName);
        }
        StateCache cache = StateCache.load(options.statePath, options.repoPath);
        BlobCatalog.BuildResult catalog = new BlobCatalog().build(
                options.repoPath,
                repositoryData,
                options.indexFilter
        );

        List<BlobRecord> toVerify = new ArrayList<>();
        List<BlobRecord> skipped = new ArrayList<>();
        for (BlobRecord record : catalog.blobsByKey.values()) {
            boolean canSkip = options.full == false
                    && cache.hasValidOkEntry(
                            record.key,
                            record.fileInfo.checksum(),
                            record.fileInfo.length()
                    );
            (canSkip ? skipped : toVerify).add(record);
        }

        if (options.quiet == false) {
            System.out.println("Catalog: " + catalog.blobsByKey.size() + " unique blob(s), "
                    + catalog.manifestErrors.size() + " unreadable metadata file(s), "
                    + catalog.skippedShards.size() + " shard(s) skipped (failed during snapshot), "
                    + skipped.size() + " confirmed from cache, " + toVerify.size() + " to verify.");
        }

        ExecutorService pool = Executors.newFixedThreadPool(Math.max(1, options.threads));
        ExecutorCompletionService<VerificationResult> completionService =
                new ExecutorCompletionService<>(pool);
        for (BlobRecord record : toVerify) {
            completionService.submit(() -> verifyOne(record));
        }

        List<VerificationResult> results = new ArrayList<>();
        try {
            for (int i = 0; i < toVerify.size(); i++) {
                VerificationResult result;
                try {
                    result = completionService.take().get();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new IOException("Interrupted while verifying blobs.", e);
                } catch (ExecutionException e) {
                    // This is a safeguard; verifyOne() should not let exceptions escape.
                    throw new IOException("Unexpected failure while verifying a blob: " + e.getCause(), e.getCause());
                }
                results.add(result);
                if (result.status == VerificationStatus.OK) {
                    cache.recordOk(result.key, result.expectedLength, result.metadataChecksumBase36);
                }
                if (options.quiet == false) {
                    printProgress(result);
                }
            }
        } finally {
            pool.shutdown();
        }

        cache.save(options.statePath, options.repoPath);
        return ScanSummary.build(catalog, skipped, results);
    }

    /** Converts unexpected per-blob failures into ERROR results so the scan can continue. */
    private VerificationResult verifyOne(BlobRecord rec) {
        try {
            List<ByteSource> sources = BlobByteSourceResolver.resolve(rec.fileInfo, rec.shardDir);
            return verifier.verify(rec.key, rec.fileInfo, sources);
        } catch (Exception e) {
            return VerificationResult.error(rec.key, rec.fileInfo.length(), "Unexpected failure: " + e);
        }
    }

    private void printProgress(VerificationResult result) {
        System.out.println("[" + result.status + "] " + result.key
                + (result.isProblem() ? " - " + result.detail : ""));
    }

    private static void validate(ScanOptions options) throws IOException, EsAuditException {
        if (options.repoPath == null) {
            throw new EsAuditException("Missing required option: --repo-path");
        }
        if (Files.isDirectory(options.repoPath) == false) {
            throw new EsAuditException("--repo-path is not an existing directory: " + options.repoPath);
        }
        if (options.statePath == null) {
            throw new EsAuditException("Missing required option: --state");
        }

        Path repositoryPath = options.repoPath.toRealPath();
        Path statePath = resolveWriteTarget(options.statePath, "--state");
        rejectWriteInsideRepository(statePath, "--state", repositoryPath);

        if (options.outputFilePath != null) {
            Path outputFilePath = resolveWriteTarget(options.outputFilePath, "--output-file");
            rejectWriteInsideRepository(outputFilePath, "--output-file", repositoryPath);
            if (outputFilePath.equals(statePath)) {
                throw new EsAuditException("--output-file and --state must not refer to the same file: "
                        + outputFilePath);
            }
        }
        if (options.threads < 1) {
            throw new EsAuditException("--threads must be greater than or equal to 1");
        }
    }

    private static Path resolveWriteTarget(Path path, String option) throws IOException, EsAuditException {
        Path absolute = path.toAbsolutePath();
        Path resolved = absolute.getRoot();

        for (Path component : absolute) {
            String name = component.toString();
            if (".".equals(name)) {
                continue;
            }
            if ("..".equals(name)) {
                Path parent = resolved.getParent();
                if (parent != null) {
                    resolved = parent;
                }
                continue;
            }
            resolved = resolved.resolve(component);
            if (Files.isSymbolicLink(resolved)) {
                throw new EsAuditException(option + " must not resolve through a symbolic link: " + resolved);
            }
        }

        Path existing = resolved;
        while (existing != null && !Files.exists(existing, LinkOption.NOFOLLOW_LINKS)) {
            existing = existing.getParent();
        }
        if (existing == null) {
            return resolved.normalize();
        }
        return existing.toRealPath().resolve(existing.relativize(resolved)).normalize();
    }

    private static void rejectWriteInsideRepository(Path target, String option, Path repoPath)
            throws EsAuditException {
        if (target.startsWith(repoPath)) {
            throw new EsAuditException(option + " (" + target + ") must not be inside --repo-path ("
                    + repoPath + "). Output files cannot be written to the Elasticsearch repository.");
        }
    }
}
