package com.esaudit.verify;

import org.apache.lucene.util.BytesRef;
import org.elasticsearch.index.snapshots.blobstore.BlobStoreIndexShardSnapshot;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Resolves the Elasticsearch snapshot {@code FileInfo} formats to an ordered list of
 * {@link ByteSource} instances. The sources are read sequentially to reconstruct the original
 * Lucene file:
 *
 * <ul>
 *   <li>{@code v__...}: small files embedded in snapshot metadata, with bytes in
 *       {@code fi.metadata().hash()}.</li>
 *   <li>{@code numberOfParts() == 1}: a single repository blob.</li>
 *   <li>Multi-part files: the ordered concatenation of
 *       {@code partName(0..numberOfParts()-1)}.</li>
 * </ul>
 */
public final class BlobByteSourceResolver {

    private BlobByteSourceResolver() {
    }

    public static List<ByteSource> resolve(BlobStoreIndexShardSnapshot.FileInfo fi, Path shardDir) {
        if (fi.name().startsWith("v__")) {
            BytesRef hash = fi.metadata().hash();
            byte[] copy = Arrays.copyOfRange(hash.bytes, hash.offset, hash.offset + hash.length);
            return List.of(ByteSource.ofBytes(copy));
        }

        int numberOfParts = Math.toIntExact(fi.numberOfParts());
        if (numberOfParts == 1) {
            return List.of(ByteSource.ofFile(shardDir.resolve(fi.name())));
        }

        List<ByteSource> parts = new ArrayList<>(numberOfParts);
        for (int i = 0; i < numberOfParts; i++) {
            parts.add(ByteSource.ofFile(shardDir.resolve(fi.partName(i))));
        }
        return parts;
    }
}
