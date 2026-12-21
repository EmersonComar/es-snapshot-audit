package com.esaudit.verify;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/**
 * Read-only source for a blob segment.
 */
public interface ByteSource {

    InputStream open() throws IOException;

    static ByteSource ofBytes(byte[] data) {
        return () -> new ByteArrayInputStream(data);
    }

    static ByteSource ofFile(Path file) {
        return () -> Files.newInputStream(file, StandardOpenOption.READ);
    }
}
