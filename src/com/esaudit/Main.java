package com.esaudit;

import com.esaudit.scan.ScanOptions;
import com.esaudit.scan.ScanOrchestrator;
import com.esaudit.scan.ScanOutputFormatter;
import com.esaudit.scan.ScanSummary;
import com.esaudit.util.EsAuditException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Entry point for the {@code scan} command.
 *
 * <p>The tool only reads the audited repository and never calls the Elasticsearch REST API.
 * The repository path is local, so the scan can run while the cluster is stopped.
 */
public class Main {

    /** Options that take no value. */
    private static final Set<String> FLAG_OPTIONS = Set.of("full", "quiet");

    /** Options that require a value. */
    private static final Set<String> VALUE_OPTIONS = Set.of("repo-path", "state", "output-file", "threads", "index");

    public static void main(String[] args) {
        try {
            if (args.length == 0) {
                printUsage();
                System.exit(1);
            }
            String subcommand = args[0];
            switch (subcommand) {
                case "scan":
                    System.exit(runScan(parseOptions(args, 1)));
                    break;
                case "help":
                case "--help":
                case "-h":
                    printUsage();
                    break;
                default:
                    System.err.println("Unknown subcommand: " + subcommand);
                    printUsage();
                    System.exit(1);
            }
        } catch (EsAuditException e) {
            System.err.println("ERROR: " + e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            System.err.println("UNEXPECTED FAILURE: " + e);
            e.printStackTrace();
            System.exit(4);
        }
    }

    private static int runScan(Map<String, String> options) throws Exception {
        ScanOptions scanOptions = new ScanOptions();
        scanOptions.repoPath = toPath("repo-path", require(options, "repo-path"));
        scanOptions.statePath = toPath("state", require(options, "state"));
        if (options.containsKey("output-file")) {
            scanOptions.outputFilePath = toPath("output-file", options.get("output-file"));
        }
        scanOptions.full = options.containsKey("full");
        scanOptions.quiet = options.containsKey("quiet");
        if (options.containsKey("threads")) {
            scanOptions.threads = parseThreads(options.get("threads"));
        }
        if (options.containsKey("index")) {
            scanOptions.indexFilter = parseIndexFilter(options.get("index"));
        }

        ScanSummary summary = new ScanOrchestrator().run(scanOptions);
        int exitCode = summary.hasBlockingFindings() ? 2 : summary.hasInconclusiveFindings() ? 3 : 0;
        String output = new ScanOutputFormatter().format(scanOptions, summary, exitCode);
        System.out.print(output);

        if (scanOptions.outputFilePath != null) {
            writeOutputAtomically(scanOptions.outputFilePath, output);
            System.out.println("Output saved to: " + scanOptions.outputFilePath);
        }
        return exitCode;
    }

    private static String require(Map<String, String> options, String key) throws EsAuditException {
        String value = options.get(key);
        if (value == null) {
            throw new EsAuditException("Missing required option: --" + key);
        }
        return value;
    }

    private static Path toPath(String key, String value) throws EsAuditException {
        try {
            return Path.of(value);
        } catch (InvalidPathException e) {
            throw new EsAuditException("--" + key + " is not a valid path: " + e.getMessage());
        }
    }

    private static int parseThreads(String value) throws EsAuditException {
        int threads;
        try {
            threads = Integer.parseInt(value.trim());
        } catch (NumberFormatException e) {
            throw new EsAuditException("--threads must be an integer greater than or equal to 1, not '" + value + "'");
        }
        if (threads < 1) {
            throw new EsAuditException("--threads must be greater than or equal to 1, not " + threads);
        }
        return threads;
    }

    private static Set<String> parseIndexFilter(String value) throws EsAuditException {
        Set<String> names = new LinkedHashSet<>();
        for (String name : value.split(",", -1)) {
            String trimmed = name.trim();
            if (trimmed.isEmpty()) {
                throw new EsAuditException("--index must be a comma-separated list of index names without empty "
                        + "entries, not '" + value + "'");
            }
            names.add(trimmed);
        }
        return names;
    }

    private static void writeOutputAtomically(Path outputFilePath, String output) throws IOException {
        Path absolutePath = outputFilePath.toAbsolutePath();
        Path parent = absolutePath.getParent();
        if (parent == null) {
            throw new IOException("Unable to determine the output directory: " + outputFilePath);
        }
        Files.createDirectories(parent);
        Path temporaryPath = Files.createTempFile(parent, "." + absolutePath.getFileName() + ".", ".tmp");
        try {
            Files.writeString(temporaryPath, output);
            Files.move(
                    temporaryPath,
                    absolutePath,
                    StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING
            );
        } catch (IOException e) {
            try {
                Files.deleteIfExists(temporaryPath);
            } catch (IOException cleanupError) {
                e.addSuppressed(cleanupError);
            }
            throw e;
        }
    }

    /**
     * Parses {@code --option value} and {@code --option=value} arguments. Unknown options, repeated
     * options, flags given a value, and value options without a value are rejected, so a typo cannot
     * silently change what the scan does or where it writes.
     */
    private static Map<String, String> parseOptions(String[] args, int from) throws EsAuditException {
        Map<String, String> options = new LinkedHashMap<>();
        for (int i = from; i < args.length; i++) {
            String argument = args[i];
            if (!argument.startsWith("--") || argument.length() == 2) {
                throw new EsAuditException("Unexpected argument '" + argument + "'. Options start with --; "
                        + "run 'help' for usage.");
            }
            String key = argument.substring(2);
            String value = null;
            int separator = key.indexOf('=');
            if (separator >= 0) {
                value = key.substring(separator + 1);
                key = key.substring(0, separator);
            }

            if (FLAG_OPTIONS.contains(key)) {
                if (value != null) {
                    throw new EsAuditException("--" + key + " does not take a value");
                }
                value = "true";
            } else if (VALUE_OPTIONS.contains(key)) {
                if (value == null) {
                    if (i + 1 >= args.length || args[i + 1].startsWith("--")) {
                        throw new EsAuditException("--" + key + " requires a value");
                    }
                    value = args[++i];
                }
                if (value.isEmpty()) {
                    throw new EsAuditException("--" + key + " requires a non-empty value");
                }
            } else {
                throw new EsAuditException("Unknown option: --" + key);
            }

            if (options.put(key, value) != null) {
                throw new EsAuditException("--" + key + " was specified more than once");
            }
        }
        return options;
    }

    private static void printUsage() {
        System.err.println("Usage: esaudit <command> [--option value ...]");
        System.err.println("Commands:");
        System.err.println("  scan --repo-path <path> --state <path> [--output-file <path>]");
        System.err.println("       [--full] [--threads 4] [--index name1,name2] [--quiet]");
        System.err.println();
        System.err.println("Options may also be written as --option=value. Unknown options are rejected.");
        System.err.println("Every name given to --index must exist in the repository.");
        System.err.println("The repository is read-only. State and output files must be outside it.");
        System.err.println("The tool does not modify repository data or call the Elasticsearch REST API.");
        System.err.println();
        System.err.println("Exit codes: 0 no corruption | 1 configuration error | 2 confirmed corruption or missing data");
        System.err.println("            | 3 inconclusive results only | 4 unexpected failure");
    }
}
