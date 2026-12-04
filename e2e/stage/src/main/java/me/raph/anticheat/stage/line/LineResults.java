package me.raph.anticheat.stage.line;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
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
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The results of a Line run: {@code results-<time>.json} (every segment of every pass with its verdict, reasons and
 * measures), a copy as {@code results.json} for the launcher, and {@code report.txt} for people.
 */
final class LineResults {

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss", Locale.ROOT)
                                                                        .withZone(ZoneId.systemDefault());
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping()
                                                      .serializeSpecialFloatingPointValues().create();

    /**
     * One run.
     *
     * @param aborted why the run stopped early, {@code null} when it went through every pass
     * @param trace   where the agent's trace is kept, {@code null} when it was not recorded
     * @param grim    whether Grim was on the server (its offset is then a validity oracle)
     * @param lag     the server lag the stage injected, with its seed and what it did
     */
    record Run(long startedMillis, long endedMillis, @Nullable String aborted, String bot, List<Style> passes,
               int segments, @Nullable Path trace, boolean grim, LineLag lag, List<SegmentRun> runs) {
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
        root.addProperty("bot", run.bot());
        JsonArray passes = new JsonArray();
        run.passes().forEach(style -> passes.add(style.id()));
        root.add("passes", passes);
        root.addProperty("segmentsPerPass", run.segments());
        root.addProperty("trace", run.trace() == null ? null : run.trace().toAbsolutePath().toString());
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
        JsonArray segments = new JsonArray();
        for (SegmentRun segment : run.runs()) {
            segments.add(json(segment));
        }
        root.add("segments", segments);
        return root;
    }

    private static JsonObject json(SegmentRun run) {
        JsonObject object = new JsonObject();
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
        StringBuilder out = new StringBuilder();
        out.append("The Line, ").append(Instant.ofEpochMilli(run.startedMillis())).append(", ")
           .append((run.endedMillis() - run.startedMillis()) / 1000L).append(" s, agent ").append(run.bot())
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
        if (run.trace() != null) {
            out.append("Trace: ").append(run.trace().toAbsolutePath()).append('\n');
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
        return out.toString();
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
