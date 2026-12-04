package me.raph.anticheat.replay;

import me.raph.anticheat.server.Outcome;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

/**
 * Replays one trace with the current build, prints what it gave next to the live outcome, and writes the HTML page
 * with the replay verdict:
 * <pre>
 *   ./gradlew replay --args="&lt;trace&gt; [--check SpeedA] [--lenient] [--out report.html]"
 * </pre>
 * Strict by default (the fidelity rule, for a trace recorded by this build); a trace from another build that
 * desyncs is replayed again leniently.
 */
public final class Replay {

    private Replay() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println("Usage: replay <trace> [--check <id>] [--lenient] [--out report.html]");
            System.exit(2);
        }
        Path trace = Path.of(args[0]);
        String check = null;
        boolean lenient = false;
        Path out = null;
        for (int i = 1; i < args.length; i++) {
            switch (args[i]) {
                case "--check" -> check = args[++i];
                case "--lenient" -> lenient = true;
                case "--out" -> out = Path.of(args[++i]);
                default -> {
                    System.err.println("Unknown option " + args[i]);
                    System.exit(2);
                }
            }
        }
        if (!Files.isRegularFile(trace)) {
            System.err.println("No such trace: " + trace.toAbsolutePath());
            System.exit(2);
        }
        ReplayResult result = ReplayHarness.replay(trace, lenient ? ReplayHarness.Mode.LENIENT
                : ReplayHarness.Mode.STRICT);
        if (!lenient && result.failure() != null && result.failure().kind() == ReplayFailure.Kind.DESYNC) {
            System.out.println("Strict replay desynced (" + result.failure().getMessage()
                    + "): the trace comes from another build. Replaying leniently.");
            result = ReplayHarness.replay(trace, ReplayHarness.Mode.LENIENT);
        }

        System.out.println("Trace of " + result.header().playerName() + " (" + String.join(", ",
                result.header().labels()) + ")");
        System.out.println("Replayed " + result.inputs() + " inputs and " + result.ticks() + " ticks, answers "
                + result.approximations());
        if (result.failure() != null) {
            System.out.println("Stopped early: " + result.failure());
        } else if (result.faithful()) {
            System.out.println("Same outcome as live.");
        } else {
            System.out.println("Different from live: " + result.difference());
        }
        System.out.println();
        System.out.println(String.format(Locale.ROOT, "%-28s %6s %6s", "Trigger", "Live", "Replay"));
        String filter = check;
        result.triggersPerCheck().forEach((key, counts) -> {
            if (filter == null || key.toLowerCase(Locale.ROOT).endsWith(" " + filter.toLowerCase(Locale.ROOT))) {
                System.out.println(String.format(Locale.ROOT, "%-28s %6d %6d", key, counts[0], counts[1]));
            }
        });
        if (filter != null) {
            System.out.println();
            for (Outcome outcome : result.replayed()) {
                if (outcome.checkId().equalsIgnoreCase(filter)) {
                    System.out.println(String.format(Locale.ROOT, "+%s %s  %s",
                            TraceReport.seconds(outcome.millis() - result.header().startMillis()),
                            outcome.signature(), outcome.detail()));
                }
            }
        }

        Path page = out != null ? out : trace.resolveSibling(trace.getFileName().toString()
                .replaceFirst("\\.actrace$", "") + ".replay.html");
        Files.writeString(page, TraceReport.render(trace, result), StandardCharsets.UTF_8);
        System.out.println();
        System.out.println("Wrote " + page.toAbsolutePath());
        if (result.failure() != null) {
            System.exit(1);
        }
    }
}
