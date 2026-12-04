package me.raph.anticheat.replay;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.raph.anticheat.server.Outcome;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The end of a Line run (section 4.4): replays the agent's trace with this build (the fidelity rule, 3.2), deletes it
 * when it is clean and faithful (2.9), and fails when the run found a false positive:
 * <pre>
 *   ./gradlew lineFidelity [--args="[results.json] [--keep] [--no-fail]"]
 * </pre>
 * The results default to those of the Line server task ({@link #DEFAULT_RESULTS}). Clean means nothing flagged
 * but the canary, which flags in every pass by design. A trace that is kept gets its replay page next to it.
 *
 * <p>Exit code 1 when the run was aborted, a segment failed or the replay was not faithful; {@code --no-fail} only
 * reports.
 */
public final class LineFidelity {

    static final Path DEFAULT_RESULTS = Path.of("e2e/stage/run/line/plugins/AntiCheatStage/line/results.json");
    static final String CANARY_CHECK = "BadPacketsA";

    private LineFidelity() {
    }

    public static void main(String[] args) throws IOException {
        Path results = DEFAULT_RESULTS;
        boolean keep = false;
        boolean fail = true;
        for (String arg : args) {
            switch (arg) {
                case "--keep" -> keep = true;
                case "--no-fail" -> fail = false;
                default -> results = Path.of(arg);
            }
        }
        if (!Files.isRegularFile(results)) {
            System.err.println("No Line results at " + results.toAbsolutePath() + ": did the Line server run?");
            System.exit(2);
        }
        Path report = results.resolveSibling("report.txt");
        if (Files.isRegularFile(report)) {
            System.out.println(Files.readString(report, StandardCharsets.UTF_8));
        }
        JsonObject run = JsonParser.parseString(Files.readString(results, StandardCharsets.UTF_8)).getAsJsonObject();
        List<String> problems = new ArrayList<>();
        if (!run.get("complete").getAsBoolean()) {
            problems.add("the run was aborted: " + run.get("aborted").getAsString());
        }
        int failed = run.getAsJsonObject("summary").get("FAIL").getAsInt();
        if (failed > 0) {
            problems.add(failed + " segment" + (failed == 1 ? "" : "s") + " failed: false positives to fix");
        }

        String fidelity;
        JsonElement traceField = run.get("trace");
        Path trace = traceField == null || traceField.isJsonNull() ? null : Path.of(traceField.getAsString());
        if (trace == null || !Files.isRegularFile(trace)) {
            fidelity = "no trace to replay" + (trace == null ? " (the agent was not recorded)" : " at " + trace);
            problems.add(fidelity);
        } else {
            ReplayResult result = ReplayHarness.replay(trace, ReplayHarness.Mode.STRICT);
            if (result.failure() != null || !result.faithful()) {
                fidelity = "NOT faithful: " + (result.failure() != null ? result.failure().toString()
                        : result.difference());
                problems.add("the replay of " + trace.getFileName() + " differs from live: a server read is"
                        + " missing from the seams (plan 3.2)");
                page(trace, result);
            } else if (clean(result)) {
                fidelity = "faithful and clean (" + result.ticks() + " ticks)";
                if (!keep) {
                    Files.delete(trace);
                    fidelity += ", deleted";
                }
            } else {
                fidelity = "faithful, " + result.triggers().size() + " triggers: kept";
                page(trace, result);
            }
        }
        System.out.println("Self-replay: " + fidelity);
        Files.writeString(results.resolveSibling("fidelity.txt"), fidelity + "\n", StandardCharsets.UTF_8);

        if (problems.isEmpty()) {
            System.out.println("The Line: OK");
            return;
        }
        System.out.println("The Line: " + String.join("; ", problems));
        if (fail) {
            System.exit(1);
        }
    }

    /**
     * Nothing flagged but the canary.
     */
    static boolean clean(ReplayResult result) {
        for (Outcome outcome : result.triggers()) {
            if (!(outcome.kind() == Outcome.Kind.FLAG && outcome.checkId().equals(CANARY_CHECK))) {
                return false;
            }
        }
        return true;
    }

    private static void page(Path trace, ReplayResult result) throws IOException {
        Path page = trace.resolveSibling(trace.getFileName().toString().replaceFirst("\\.actrace$", "")
                + ".replay.html");
        Files.writeString(page, TraceReport.render(trace, result), StandardCharsets.UTF_8);
        System.out.println("Replay page: " + page.toAbsolutePath());
    }
}
