package me.raph.anticheat.replay;

import me.raph.anticheat.capture.TraceEntry;
import me.raph.anticheat.capture.TraceReader;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Prints a trace as JSON lines, one entry per line:
 * <pre>
 *   ./gradlew traceDump --args="path/to/file.actrace [--header]"
 * </pre>
 * {@code --header} prints only the header.
 */
public final class TraceDump {

    private TraceDump() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println("Usage: traceDump <file.actrace> [--header]");
            System.exit(2);
        }
        Path file = Path.of(args[0]);
        if (!Files.isRegularFile(file)) {
            System.err.println("No such file: " + file.toAbsolutePath());
            System.exit(2);
        }
        boolean headerOnly = args.length > 1 && args[1].equals("--header");
        OfflinePacketEvents.install();
        PrintStream stdout = System.out;
        BufferedWriter out = new BufferedWriter(new OutputStreamWriter(stdout, StandardCharsets.UTF_8));
        try (TraceReader reader = TraceReader.open(file)) {
            TraceEntry entry;
            while ((entry = reader.next()) != null) {
                out.write(TraceJson.entry(entry).toString());
                out.newLine();
                if (headerOnly) {
                    break;
                }
            }
            out.flush();
            if (reader.truncated()) {
                System.err.println("The trace is cut off: it ends in the middle of an entry");
            }
        }
    }
}
