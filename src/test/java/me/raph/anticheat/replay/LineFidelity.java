package me.raph.anticheat.replay;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import me.raph.anticheat.server.Outcome;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * The end of a Line run (section 4.4): replays each agent's trace with this build (the fidelity rule, 3.2), deletes it
 * when it is clean and faithful (2.9), and fails when the run found a false positive:
 * <pre>
 *   ./gradlew lineFidelity [--args="[results.json] [--keep] [--no-fail]"]
 * </pre>
 * The Line plays with several clients at once, each with its own trace: the results list them in {@code agents}, each
 * with its name. Results without {@code agents} (one client) have one top-level {@code trace}, named by {@code bot}.
 * The results default to those of the Line server task ({@link #DEFAULT_RESULTS}). Clean means nothing flagged but the
 * canary, which flags in every pass by design. A trace that is kept gets its replay page next to it.
 *
 * <p>Exit code 1 when the run was aborted, a segment failed, an agent has no trace to replay or the replay was not
 * faithful; {@code --no-fail} only reports.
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

        // The agents array is the multi-client format; without it, the one trace of an older run.
        JsonElement agentsField = run.get("agents");
        boolean named = agentsField != null && agentsField.isJsonArray();
        List<Agent> agents = named ? namedAgents(agentsField.getAsJsonArray()) : List.of(legacyAgent(run));
        if (agents.isEmpty()) {
            problems.add("no agents in the results");
        }
        StringBuilder fidelities = new StringBuilder();
        for (Agent agent : agents) {
            String fidelity = selfReplay(agent, named, keep, problems);
            System.out.println((named ? "Self-replay of " + agent.name() : "Self-replay") + ": " + fidelity);
            fidelities.append(named ? agent.name() + ": " : "").append(fidelity).append('\n');
        }
        Files.writeString(results.resolveSibling("fidelity.txt"), fidelities.toString(), StandardCharsets.UTF_8);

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
     * Replays one agent's trace, deletes it when it is clean and faithful, and returns its line for fidelity.txt. The
     * problems go to {@code problems}, naming the agent when the results name their agents.
     */
    private static String selfReplay(Agent agent, boolean named, boolean keep, List<String> problems)
            throws IOException {
        Path trace = agent.trace();
        if (trace == null || !Files.isRegularFile(trace)) {
            String where = trace == null ? "(the agent was not recorded)" : "at " + trace;
            problems.add("no trace to replay" + (named ? " for " + agent.name() : "") + " " + where);
            return "no trace to replay " + where;
        }
        ReplayResult result = ReplayHarness.replay(trace, ReplayHarness.Mode.STRICT);
        if (result.failure() != null || !result.faithful()) {
            String fidelity = "NOT faithful: "
                    + (result.failure() != null ? result.failure().toString() : result.difference());
            String subject = named ? "the replay of " + agent.name() + " (" + trace.getFileName() + ")"
                    : "the replay of " + trace.getFileName();
            problems.add(subject + " differs from live: a server read is missing from the seams (plan 3.2)");
            page(trace, result);
            return fidelity;
        }
        if (clean(result)) {
            String fidelity = "faithful and clean (" + result.ticks() + " ticks)";
            if (!keep) {
                Files.delete(trace);
                fidelity += ", deleted";
            }
            return fidelity;
        }
        page(trace, result);
        return "faithful, " + result.triggers().size() + " triggers: kept";
    }

    /**
     * The agents of the results, in order.
     */
    private static List<Agent> namedAgents(JsonArray array) {
        List<Agent> agents = new ArrayList<>();
        for (JsonElement element : array) {
            JsonObject agent = element.getAsJsonObject();
            agents.add(new Agent(agent.get("name").getAsString(), tracePath(agent.get("trace"))));
        }
        return agents;
    }

    /**
     * The one agent of a result without the agents array: named by {@code bot} when it has that, else "agent".
     */
    private static Agent legacyAgent(JsonObject run) {
        JsonElement bot = run.get("bot");
        String name = bot == null || bot.isJsonNull() ? "agent" : bot.getAsString();
        return new Agent(name, tracePath(run.get("trace")));
    }

    private static @Nullable Path tracePath(@Nullable JsonElement field) {
        return field == null || field.isJsonNull() ? null : Path.of(field.getAsString());
    }

    /**
     * One agent of the Line run: its name, and its trace (null when the agent was not recorded).
     */
    private record Agent(String name, @Nullable Path trace) {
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
