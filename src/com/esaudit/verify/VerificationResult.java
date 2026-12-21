package com.esaudit.verify;

import com.esaudit.repo.BlobKey;

/** Result of verifying one deduplicated blob. */
public final class VerificationResult {

    public final BlobKey key;
    public final VerificationStatus status;
    public final long expectedLength;
    public final long actualLength;
    public final String metadataChecksumBase36;
    public final String computedChecksumBase36;
    public final String footerChecksumBase36;
    public final boolean footerMagicValid;
    public final boolean footerAlgorithmValid;
    public final String detail;

    private VerificationResult(
            BlobKey key,
            VerificationStatus status,
            long expectedLength,
            long actualLength,
            String metadataChecksumBase36,
            String computedChecksumBase36,
            String footerChecksumBase36,
            boolean footerMagicValid,
            boolean footerAlgorithmValid,
            String detail
    ) {
        this.key = key;
        this.status = status;
        this.expectedLength = expectedLength;
        this.actualLength = actualLength;
        this.metadataChecksumBase36 = metadataChecksumBase36;
        this.computedChecksumBase36 = computedChecksumBase36;
        this.footerChecksumBase36 = footerChecksumBase36;
        this.footerMagicValid = footerMagicValid;
        this.footerAlgorithmValid = footerAlgorithmValid;
        this.detail = detail;
    }

    public static VerificationResult ok(BlobKey key, long length, String checksum) {
        return new VerificationResult(key, VerificationStatus.OK, length, length,
                checksum, checksum, checksum, true, true, "valid");
    }

    public static VerificationResult corrupt(
            BlobKey key,
            long expectedLength,
            long actualLength,
            String metadataChecksum,
            String computedChecksum,
            String footerChecksum,
            boolean magicValid,
            boolean algoValid,
            String detail
    ) {
        return new VerificationResult(key, VerificationStatus.CORRUPT, expectedLength, actualLength,
                metadataChecksum, computedChecksum, footerChecksum, magicValid, algoValid, detail);
    }

    public static VerificationResult missing(BlobKey key, long expectedLength, String detail) {
        return new VerificationResult(key, VerificationStatus.MISSING, expectedLength, -1,
                null, null, null, false, false, detail);
    }

    public static VerificationResult error(BlobKey key, long expectedLength, String detail) {
        return new VerificationResult(key, VerificationStatus.ERROR, expectedLength, -1,
                null, null, null, false, false, detail);
    }

    public boolean isProblem() {
        return status != VerificationStatus.OK;
    }
}
