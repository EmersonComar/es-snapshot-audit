package com.esaudit.verify;

/**
 * {@code MISSING}: the blob referenced by the metadata is not present on disk.
 * {@code ERROR}: verification could not be completed, for example because of a permission or
 * unexpected I/O error. This is inconclusive and does not prove corruption.
 */
public enum VerificationStatus {
    OK, CORRUPT, MISSING, ERROR
}
