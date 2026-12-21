package com.esaudit.verify;

import com.esaudit.repo.BlobKey;
import org.elasticsearch.index.snapshots.blobstore.BlobStoreIndexShardSnapshot.FileInfo;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.NoSuchFileException;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Verifies blob integrity without depending on {@code org.apache.lucene.store.IndexInput} or
 * {@code CodecUtil.checksumEntireFile(IndexInput)}. This JDK-only implementation reads bytes
 * sequentially from one source or an ordered concatenation of parts and reproduces the Lucene
 * footer format:
 *
 * <p>The last 16 bytes of a Lucene file are {@code [4-byte magic][4-byte algorithmId, always 0]
 * [8-byte CRC32 packed as a long]}, in big-endian order. The stored CRC32 covers all bytes except
 * the final 8 bytes, including the footer magic and algorithm ID.
 *
 * <p>Both checks must pass for a result of {@code OK}:
 * <ol>
 *   <li>Footer consistency: valid magic, {@code algorithmId == 0}, and footer CRC matching the
 *       computed CRC.</li>
 *   <li>Snapshot metadata cross-check: computed CRC matching {@code fi.checksum()}, decoded from
 *       base 36.</li>
 * </ol>
 */
public final class ChecksumVerifier {

    private static final int FOOTER_LENGTH = 16;
    private static final int FOOTER_MAGIC = -1071082520; // org.apache.lucene.codecs.CodecUtil.FOOTER_MAGIC
    private static final int ALGORITHM_ID_EXPECTED = 0;
    private static final int BUFFER_SIZE = 64 * 1024;

    public VerificationResult verify(BlobKey key, FileInfo fi, List<ByteSource> sources) {
        long expectedLength = fi.length();
        if (expectedLength < FOOTER_LENGTH) {
            return VerificationResult.corrupt(key, expectedLength, -1, fi.checksum(), null, null, false, false,
                    "Metadata length (" + expectedLength + ") is smaller than the 16-byte Lucene footer");
        }

        long crcFeedEnd = expectedLength - 8;
        long tailStart = expectedLength - FOOTER_LENGTH;

        CRC32 crc = new CRC32();
        byte[] tail = new byte[FOOTER_LENGTH];
        long position = 0;
        byte[] buf = new byte[BUFFER_SIZE];

        try {
            for (ByteSource src : sources) {
                try (InputStream in = src.open()) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        long chunkStart = position;
                        long chunkEnd = position + n;

                        long feedFrom = Math.max(chunkStart, 0);
                        long feedTo = Math.min(chunkEnd, crcFeedEnd);
                        if (feedTo > feedFrom) {
                            crc.update(buf, (int) (feedFrom - chunkStart), (int) (feedTo - feedFrom));
                        }

                        long tailFrom = Math.max(chunkStart, tailStart);
                        long tailTo = Math.min(chunkEnd, expectedLength);
                        if (tailTo > tailFrom) {
                            System.arraycopy(buf, (int) (tailFrom - chunkStart), tail,
                                    (int) (tailFrom - tailStart), (int) (tailTo - tailFrom));
                        }

                        position = chunkEnd;
                    }
                }
            }
        } catch (NoSuchFileException e) {
            return VerificationResult.missing(key, expectedLength, "Blob is missing: " + e.getFile());
        } catch (IOException e) {
            return VerificationResult.error(key, expectedLength, "I/O error while reading blob: " + e);
        }

        if (position != expectedLength) {
            return VerificationResult.corrupt(key, expectedLength, position, fi.checksum(), null, null, false, false,
                    "Read length (" + position + ") differs from metadata length (" + expectedLength + ")");
        }

        int magic = readIntBE(tail, 0);
        int algorithmId = readIntBE(tail, 4);
        long footerCrc = readLongBE(tail, 8) & 0xFFFFFFFFL;
        long computedCrc = crc.getValue() & 0xFFFFFFFFL;

        boolean magicValid = magic == FOOTER_MAGIC;
        boolean algoValid = algorithmId == ALGORITHM_ID_EXPECTED;
        boolean footerOk = magicValid && algoValid && footerCrc == computedCrc;

        long metadataCrc;
        try {
            metadataCrc = Long.parseLong(fi.checksum(), Character.MAX_RADIX);
        } catch (NumberFormatException e) {
            return VerificationResult.error(key, expectedLength,
                    "Invalid metadata checksum (not base 36): '" + fi.checksum() + "'");
        }
        boolean matchesMetadata = computedCrc == metadataCrc;

        if (footerOk && matchesMetadata) {
            return VerificationResult.ok(key, expectedLength, fi.checksum());
        }

        String detail = String.format(
                "magic=%s algorithmId=%d footerChecksum=%s computedChecksum=%s metadataChecksum=%s",
                magicValid ? "OK" : ("0x" + Integer.toHexString(magic)), algorithmId,
                Long.toString(footerCrc, Character.MAX_RADIX), Long.toString(computedCrc, Character.MAX_RADIX),
                fi.checksum());
        return VerificationResult.corrupt(key, expectedLength, position, fi.checksum(),
                Long.toString(computedCrc, Character.MAX_RADIX), Long.toString(footerCrc, Character.MAX_RADIX),
                magicValid, algoValid, detail);
    }

    private static int readIntBE(byte[] b, int off) {
        return ((b[off] & 0xFF) << 24)
                | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    private static long readLongBE(byte[] b, int off) {
        long hi = readIntBE(b, off) & 0xFFFFFFFFL;
        long lo = readIntBE(b, off + 4) & 0xFFFFFFFFL;
        return (hi << 32) | lo;
    }
}
