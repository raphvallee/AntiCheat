package me.raph.anticheat.stage.line;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import me.raph.anticheat.api.PerformanceProfile;
import me.raph.anticheat.line.LineLag;
import me.raph.anticheat.line.SegmentRun;
import me.raph.anticheat.line.Style;
import me.raph.anticheat.line.Verdict;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The results of a Line run: {@code results-<time>.json} (every segment of every pass with its verdict, reasons and
 * measures, and what AntiCheat cost), a copy as {@code results.json} for the launcher, and {@code report.txt} for
 * people.
 */
final class LineResults {

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
                                                                        .withZone(ZoneId.systemDefault());
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping()
                                                      .serializeSpecialFloatingPointValues().create();

    /**
     * One agent of a run.
     *
     * @param name   the agent's player name
     * @param passes the passes it played, in order
     * @param trace  where its trace is kept, {@code null} when it was not recorded
     * @param joined whether it joined the run
     */
    record Agent(String name, List<Style> passes, @Nullable Path trace, boolean joined) {
    }

    /**
     * One run.
     *
     * @param aborted why the run stopped early, {@code null} when every agent went through its passes
     * @param agents  the agents, in agent order
     * @param passes  every pass of the run, in order (the columns of the report's grid)
     * @param grim    whether Grim was on the server (its offset is then a validity oracle)
     * @param lag     the server lag the stage injected, with its seed and what it did
     * @param profile what AntiCheat cost from the first join to the end, {@code null} when no agent joined
     */
    record Run(long startedMillis, long endedMillis, @Nullable String aborted, List<Agent> agents, List<Style> passes,
               int segments, boolean grim, LineLag lag, List<SegmentRun> runs, @Nullable PerformanceProfile profile) {
    }

    private final Path folder;
    private final Logger logger;

    LineResults(Path folder, Logger logger) {
        this.folder = folder;
        this.logger = logger;
    }

    void write(Run run) {
        try {
            Files.createDirectories(folder);
            Path json = folder.resolve("results-" + FILE_TIME.format(Instant.ofEpochMilli(run.startedMillis()))
                    + ".json");
            Files.writeString(json, GSON.toJson(json(run)), StandardCharsets.UTF_8);
            Files.copy(json, folder.resolve("results.json"), StandardCopyOption.REPLACE_EXISTING);
            String report = report(run);
            Files.writeString(folder.resolve("report.txt"), report, StandardCharsets.UTF_8);
            logger.info("[Line] Results in {}\n{}", json.toAbsolutePath(), report);
        } catch (IOException e) {
            logger.error("[Line] Could not write the results to {}", folder, e);
        }
    }

    static Map<Verdict, Integer> counts(List<SegmentRun> runs) {
        Map<Verdict, Integer> counts = new EnumMap<>(Verdict.class);
        for (Verdict verdict : Verdict.values()) {
            counts.put(verdict, 0);
        }
        for (SegmentRun run : runs) {
            counts.merge(run.verdict(), 1, Integer::sum);
        }
        return counts;
    }

    private static JsonObject json(Run run) {
        JsonObject root = new JsonObject();
        root.addProperty("started", Instant.ofEpochMilli(run.startedMillis()).toString());
        root.addProperty("ended", Instant.ofEpochMilli(run.endedMillis()).toString());
        root.addProperty("complete", run.aborted() == null);
        root.addProperty("aborted", run.aborted());
        JsonArray agents = new JsonArray();
        run.agents().forEach(agent -> agents.add(json(agent)));
        root.add("agents", agents);
        JsonArray passes = new JsonArray();
        run.passes().forEach(style -> passes.add(style.id()));
        root.add("passes", passes);
        root.addProperty("segmentsPerPass", run.segments());
        root.addProperty("grim", run.grim());
        JsonObject lag = new JsonObject();
        lag.addProperty("profile", run.lag().profile().id());
        lag.addProperty("seed", run.lag().seed());
        lag.addProperty("stalls", run.lag().stalls());
        lag.addProperty("stalledMillis", run.lag().stalledMillis());
        root.add("lag", lag);
        JsonObject summary = new JsonObject();
        counts(run.runs()).forEach((verdict, count) -> summary.addProperty(verdict.name(), count));
        root.add("summary", summary);
        root.add("performance", run.profile() == null ? null : json(run.profile()));
        Map<Style, String> owners = new EnumMap<>(Style.class);
        run.agents().forEach(agent -> agent.passes().forEach(style -> owners.put(style, agent.name())));
        JsonArray segments = new JsonArray();
        for (SegmentRun segment : run.runs()) {
            segments.add(json(segment, owners));
        }
        root.add("segments", segments);
        return root;
    }

    /**
     * One agent: its name, its passes, where its trace is kept and whether it joined.
     */
    private static JsonObject json(Agent agent) {
        JsonObject object = new JsonObject();
        object.addProperty("name", agent.name());
        JsonArray passes = new JsonArray();
        agent.passes().forEach(style -> passes.add(style.id()));
        object.add("passes", passes);
        object.addProperty("trace", agent.trace() == null ? null : agent.trace().toAbsolutePath().toString());
        object.addProperty("joined", agent.joined());
        return object;
    }

    /**
     * Times in nanoseconds, as measured.
     */
    private static JsonObject json(PerformanceProfile profile) {
        JsonObject object = new JsonObject();
        object.addProperty("startedMillis", profile.startedMillis());
        object.addProperty("elapsedMillis", profile.elapsedMillis());
        object.addProperty("inputs", profile.inputs());
        PerformanceProfile.Ticks ticks = profile.ticks();
        JsonObject tick = new JsonObject();
        tick.addProperty("count", ticks.count());
        tick.addProperty("meanNanos", ticks.meanNanos());
        tick.addProperty("p50Nanos", ticks.p50Nanos());
        tick.addProperty("p95Nanos", ticks.p95Nanos());
        tick.addProperty("p99Nanos", ticks.p99Nanos());
        tick.addProperty("p999Nanos", ticks.p999Nanos());
        tick.addProperty("maxNanos", ticks.maxNanos());
        tick.addProperty("budgetShare", ticks.budgetShare());
        tick.addProperty("playerTicks", ticks.playerTicks());
        tick.addProperty("perPlayerNanos", ticks.perPlayerNanos());
        object.add("ticks", tick);
        object.add("sections", json(profile.sections()));
        object.add("checks", json(profile.checks()));
        return object;
    }

    private static JsonObject json(Map<String, PerformanceProfile.Timing> timings) {
        JsonObject object = new JsonObject();
        timings.forEach((name, timing) -> {
            JsonObject entry = new JsonObject();
            entry.addProperty("calls", timing.calls());
            entry.addProperty("totalNanos", timing.totalNanos());
            entry.addProperty("meanNanos", timing.meanNanos());
            entry.addProperty("maxNanos", timing.maxNanos());
            object.add(name, entry);
        });
        return object;
    }

    private static JsonObject json(SegmentRun run, Map<Style, String> owners) {
        JsonObject object = new JsonObject();
        object.addProperty("agent", owners.get(run.style()));
        object.addProperty("pass", run.style().id());
        object.addProperty("segment", run.segment().id());
        object.addProperty("group", run.segment().group());
        object.addProperty("verdict", run.verdict().name());
        JsonArray reasons = new JsonArray();
        run.reasons().forEach(reasons::add);
        object.add("reasons", reasons);
        object.addProperty("end", run.end() == null ? null : run.end().name());
        object.addProperty("arrived", run.arrivedMillis());
        object.addProperty("started", run.startedMillis());
        object.addProperty("ended", run.endedMillis());
        object.addProperty("ticks", run.ticks());
        object.addProperty("startY", finite(run.startY()));
        object.addProperty("minY", finite(run.minY()));
        object.addProperty("maxY", finite(run.maxY()));
        object.addProperty("lateral", run.lateral());
        object.addProperty("stalls", run.stalls());
        object.addProperty("stalledMillis", run.stalledMillis());
        object.addProperty("velocity", run.velocityReceived());
        object.addProperty("teleported", run.wasTeleported());
        object.addProperty("glided", run.glided());
        object.addProperty("rode", run.rode());
        object.addProperty("grimOffset", run.grimOffset());
        object.addProperty("corrections", run.corrections());
        object.addProperty("exemptTicks", run.exemptTicks());
        JsonArray exemptions = new JsonArray();
        run.exemptions().forEach(exemptions::add);
        object.add("exemptions", exemptions);
        JsonArray outcomes = new JsonArray();
        for (SegmentRun.Hit hit : run.hits()) {
            JsonObject outcome = new JsonObject();
            outcome.addProperty("kind", hit.kind());
            outcome.addProperty("check", hit.check());
            outcome.addProperty("value", hit.value());
            outcome.addProperty("millis", hit.millis());
            outcomes.add(outcome);
        }
        object.add("outcomes", outcomes);
        JsonArray witnesses = new JsonArray();
        run.witnesses().forEach(witnesses::add);
        object.add("witnesses", witnesses);
        return object;
    }

    private static @Nullable Double finite(double value) {
        return Double.isFinite(value) ? value : null;
    }

    /**
     * Summary, then every segment that did not pass, then the grid (one letter per pass and segment).
     */
    static String report(Run run) {
        List<String> names = run.agents().stream().map(Agent::name).toList();
        StringBuilder out = new StringBuilder();
        out.append("The Line, ").append(Instant.ofEpochMilli(run.startedMillis())).append(", ")
           .append((run.endedMillis() - run.startedMillis()) / 1000L).append(" s, ")
           .append(names.size() == 1 ? "agent " : "agents ").append(String.join(", ", names))
           .append(run.grim() ? ", with Grim" : ", without Grim").append('\n');
        if (run.lag().profile() != LineLag.Profile.NONE) {
            out.append("Server lag: ").append(run.lag().profile().id()).append(" (seed ").append(run.lag().seed())
               .append("), ").append(run.lag().stalls()).append(" stalls, ").append(run.lag().stalledMillis())
               .append(" ms in all").append('\n');
        }
        if (run.aborted() != null) {
            out.append("ABORTED: ").append(run.aborted()).append('\n');
        }
        out.append(counts(run.runs())).append('\n');
        for (Agent agent : run.agents()) {
            if (agent.trace() != null) {
                out.append(names.size() == 1 ? "Trace: " : "Trace of " + agent.name() + ": ")
                   .append(agent.trace().toAbsolutePath()).append('\n');
            }
        }
        out.append('\n');
        for (SegmentRun segment : run.runs()) {
            if (segment.verdict() != Verdict.PASS) {
                String lagged = segment.stalledMillis() > 0 ? " (server stalled " + segment.stalledMillis() + " ms)" : "";
                out.append(String.format(Locale.ROOT, "%-7s %-14s %-16s %s%s%n", segment.verdict(),
                        segment.style().id(), segment.segment().id(), String.join("; ", segment.reasons()), lagged));
            }
        }
        out.append('\n');
        Map<String, Map<Style, Verdict>> grid = new LinkedHashMap<>();
        for (SegmentRun segment : run.runs()) {
            grid.computeIfAbsent(segment.segment().id(), id -> new EnumMap<>(Style.class))
                .put(segment.style(), segment.verdict());
        }
        List<String> header = new ArrayList<>();
        for (Style style : run.passes()) {
            header.add(String.format(Locale.ROOT, "%-3s", initials(style)));
        }
        out.append(String.format(Locale.ROOT, "%-16s %s%n", "", String.join(" ", header)));
        grid.forEach((id, verdicts) -> {
            List<String> cells = new ArrayList<>();
            for (Style style : run.passes()) {
                Verdict verdict = verdicts.get(style);
                cells.add(String.format(Locale.ROOT, "%-3s", verdict == null ? "." : verdict.name().substring(0, 1)));
            }
            out.append(String.format(Locale.ROOT, "%-16s %s%n", id, String.join(" ", cells)));
        });
        out.append("(P pass, W warn, I invalid, F fail; columns: ");
        List<String> legend = new ArrayList<>();
        for (Style style : run.passes()) {
            legend.add(initials(style) + " " + style.id());
        }
        out.append(String.join(", ", legend)).append(")\n");
        if (run.profile() != null) {
            out.append('\n').append(performance(run.profile()));
        }
        return out.toString();
    }

    /**
     * What AntiCheat cost: main thread time per tick, each part of the pipeline, then the checks, costliest first.
     */
    static String performance(PerformanceProfile profile) {
        StringBuilder out = new StringBuilder();
        PerformanceProfile.Ticks ticks = profile.ticks();
        out.append(String.format(Locale.ROOT, "AntiCheat performance: %d s, %d ticks, %d inputs%n",
                profile.elapsedMillis() / 1000L, ticks.count(), profile.inputs()));
        out.append(String.format(Locale.ROOT,
                "Main thread per tick: mean %s, p50 %s, p95 %s, p99 %s, p99.9 %s, max %s (%.3f%% of a 50 ms tick)%n",
                millis(ticks.meanNanos()), millis(ticks.p50Nanos()), millis(ticks.p95Nanos()),
                millis(ticks.p99Nanos()), millis(ticks.p999Nanos()), millis(ticks.maxNanos()),
                ticks.budgetShare() * 100.0));
        out.append(String.format(Locale.ROOT, "Main thread per player and tick: %s (%d player ticks)%n",
                millis(ticks.perPlayerNanos()), ticks.playerTicks()));
        long checks = profile.checkNanos();
        long mainThread = total(profile, PerformanceProfile.DRAIN) + total(profile, PerformanceProfile.TICK);
        out.append(String.format(Locale.ROOT, "Checks: %s of %s on the main thread (%.1f%%), the rest is the"
                        + " framework (client view, trackers, exemptions)%n", millis(checks), millis(mainThread),
                mainThread == 0L ? 0.0 : checks * 100.0 / mainThread));
        long serverReads = total(profile, PerformanceProfile.SERVER_READS);
        long recording = total(profile, PerformanceProfile.RECORD);
        out.append(String.format(Locale.ROOT, "Server reads: %s (%.1f%% of the main thread), trace recording: %s"
                        + " (%.1f%%)%n", millis(serverReads),
                mainThread == 0L ? 0.0 : serverReads * 100.0 / mainThread, millis(recording),
                mainThread == 0L ? 0.0 : recording * 100.0 / mainThread));
        out.append('\n');
        out.append(String.format(Locale.ROOT, "%-16s %12s %12s %12s %12s%n", "", "calls", "total", "mean", "max"));
        profile.sections().forEach((name, timing) -> out.append(row(name, timing)));
        out.append('\n');
        profile.checks().entrySet().stream()
               .sorted(Comparator.comparingLong(
                       (Map.Entry<String, PerformanceProfile.Timing> entry) -> entry.getValue().totalNanos())
                                 .reversed())
               .forEach(entry -> out.append(row(entry.getKey(), entry.getValue())));
        out.append("(capture runs on Netty threads, the rest on the main thread; every call includes the timer,"
                + " tens of ns)\n");
        return out.toString();
    }

    private static long total(PerformanceProfile profile, String section) {
        PerformanceProfile.Timing timing = profile.sections().get(section);
        return timing == null ? 0L : timing.totalNanos();
    }

    private static String row(String name, PerformanceProfile.Timing timing) {
        return String.format(Locale.ROOT, "%-16s %12d %12s %12s %12s%n", name, timing.calls(),
                millis(timing.totalNanos()), micros(timing.meanNanos()), micros(timing.maxNanos()));
    }

    private static String millis(double nanos) {
        return String.format(Locale.ROOT, "%.3f ms", nanos / 1_000_000.0);
    }

    private static String micros(double nanos) {
        return String.format(Locale.ROOT, "%.2f us", nanos / 1_000.0);
    }

    private static String initials(Style style) {
        StringBuilder initials = new StringBuilder();
        for (String part : style.id().split("-")) {
            initials.append(Character.toUpperCase(part.charAt(0)));
        }
        if (initials.length() == 1) {
            initials.append(style.id().charAt(1));
        }
        return initials.toString();
    }
}
