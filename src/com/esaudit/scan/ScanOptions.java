package com.esaudit.scan;

import java.nio.file.Path;
import java.util.Set;

public final class ScanOptions {
    public Path repoPath;
    public Path statePath;
    public Path outputFilePath;
    public boolean full = false;
    public boolean quiet = false;
    public int threads = 4;
    public Set<String> indexFilter = Set.of();
}
