package com.esaudit;

import com.esaudit.scan.ScanOptions;
import com.esaudit.scan.ScanOrchestrator;
import com.esaudit.scan.ScanOutputFormatter;
import com.esaudit.scan.ScanSummary;
import com.esaudit.util.EsAuditException;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.HashMap;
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

    public static void main(String[] args) {
        try {
            if (args.length == 0) {
                printUsage();
                System.exit(1);
            }
            String subcommand = args[0];
            Map<String, String> options = parseOptions(args, 1);

            switch (subcommand) {
                case "scan":
                    System.exit(runScan(options));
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
        scanOptions.repoPath = Path.of(require(options, "repo-path"));
        scanOptions.statePath = Path.of(require(options, "state"));
        if (options.containsKey("output-file")) {
            scanOptions.outputFilePath = Path.of(options.get("output-file"));
        }
        scanOptions.full = "true".equals(options.get("full"));
        scanOptions.quiet = "true".equals(options.get("quiet"));
        if (options.containsKey("threads")) {
            scanOptions.threads = Integer.parseInt(options.get("threads"));
        }
        if (options.containsKey("index")) {
            scanOptions.indexFilter = new LinkedHashSet<>(Arrays.asList(options.get("index").split(",")));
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

    /** Parses {@code --flag value} arguments; a flag without a value is set to {@code true}. */
    private static Map<String, String> parseOptions(String[] args, int from) {
        Map<String, String> options = new HashMap<>();
        for (int i = from; i < args.length; i++) {
            String argument = args[i];
            if (argument.startsWith("--")) {
                String key = argument.substring(2);
                String value = i + 1 < args.length && !args[i + 1].startsWith("--") ? args[++i] : "true";
                options.put(key, value);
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
        System.err.println("The repository is read-only. State and output files must be outside it.");
        System.err.println("The tool does not modify repository data or call the Elasticsearch REST API.");
        System.err.println();
        System.err.println("Exit codes: 0 no corruption | 1 configuration error | 2 confirmed corruption or missing data");
        System.err.println("            | 3 inconclusive results only | 4 unexpected failure");
    }
}
