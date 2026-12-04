package me.raph.anticheat.replay;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.capture.TraceEntry;
import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.capture.TraceReader;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.Step;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Writes a trace as an HTML page: what was recorded, a speed timeline with every trigger on it, and for each
 * trigger everything the pipeline processed in the {@link #WINDOW_MS} before it (packets, server answers, events).
 * No replay: this shows what was recorded live.
 * <pre>
 *   ./gradlew traceReport --args="path/to/file.actrace [--out report.html]"
 * </pre>
 */
public final class TraceReport {

    static final long WINDOW_MS = 2000L;
    static final int MAX_ROWS_PER_TRIGGER = 600;
    static final int MAX_POINTS = 4000;

    private static final Pattern LONG_DECIMALS = Pattern.compile("(-?\\d+\\.\\d{4})\\d+");

    private TraceReport() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length == 0) {
            System.err.println("Usage: traceReport <file.actrace> [--out report.html]");
            System.exit(2);
        }
        Path file = Path.of(args[0]);
        if (!Files.isRegularFile(file)) {
            System.err.println("No such file: " + file.toAbsolutePath());
            System.exit(2);
        }
        Path out = args.length > 2 && args[1].equals("--out") ? Path.of(args[2])
                : file.resolveSibling(file.getFileName().toString().replaceFirst("\\.actrace(\\.part)?$", "") + ".html");
        OfflinePacketEvents.install();
        Files.writeString(out, render(file), StandardCharsets.UTF_8);
        System.out.println("Wrote " + out.toAbsolutePath());
    }

    private record Row(long millis, String kind, String text) {
    }

    private record Point(long millis, double speed) {
    }

    /**
     * @param where the zone and station the stage last noted before it, empty when none
     */
    private record Trigger(Outcome outcome, List<Row> before, String where) {
    }

    /**
     * The page for one trace.
     */
    public static String render(Path file) throws IOException {
        return render(file, null);
    }

    /**
     * The page for one trace, with what a replay of it gave when {@code replay} is not {@code null}.
     */
    public static String render(Path file, @Nullable ReplayResult replay) throws IOException {
        TraceHeader header = null;
        Deque<Row> window = new ArrayDeque<>();
        List<Trigger> triggers = new ArrayList<>();
        List<Outcome> others = new ArrayList<>();
        List<TraceEntry.Note> notes = new ArrayList<>();
        String zone = "";
        String station = "";
        List<Point> speeds = new ArrayList<>();
        long millis = 0L;
        long stepNanos = 0L;
        long lastMillis = 0L;
        double[] last = null;
        boolean truncated;
        boolean ended = false;
        try (TraceReader reader = TraceReader.open(file)) {
            TraceEntry entry;
            while ((entry = reader.next()) != null) {
                switch (entry) {
                    case TraceEntry.Header h -> header = h.header();
                    case TraceEntry.StepEntry step -> {
                        millis = step.millis();
                        stepNanos = step.nanos();
                        lastMillis = Math.max(lastMillis, millis);
                        while (!window.isEmpty() && window.peekFirst().millis() < millis - WINDOW_MS) {
                            window.removeFirst();
                        }
                        if (step.step() != Step.TICK) {
                            add(window, new Row(millis, "step", step.step() + " tick " + step.tick()));
                        }
                    }
                    case TraceEntry.InputEntry input -> {
                        double agoMs = (stepNanos - input.nanos()) / 1_000_000.0;
                        add(window, new Row(millis, "in", input.input().getClass().getSimpleName() + " "
                                + compact(TraceJson.value(input.input()).toString())
                                + String.format(Locale.ROOT, "  (received %.1f ms earlier)", agoMs)));
                        if (input.input() instanceof ClientPacket.Flying flying && flying.hasPosition()) {
                            if (last != null) {
                                double dx = flying.x() - last[0];
                                double dz = flying.z() - last[1];
                                speeds.add(new Point(millis, Math.sqrt(dx * dx + dz * dz)));
                            }
                            last = new double[]{flying.x(), flying.z()};
                        }
                    }
                    case TraceEntry.AnswerEntry answer -> add(window, new Row(millis, "answer",
                            answer.question().name() + (answer.argument() == null ? "" : "(" + answer.argument() + ")")
                                    + " = " + compact(TraceJson.value(answer.value()).toString())));
                    case TraceEntry.EventEntry event -> add(window, new Row(millis, "event",
                            event.event().getClass().getSimpleName() + " "
                                    + compact(TraceJson.value(event.event()).toString())));
                    case TraceEntry.OutcomeEntry outcome -> {
                        Outcome value = outcome.outcome();
                        add(window, new Row(millis, "outcome", value.signature() + "  " + value.detail()));
                        boolean trigger = value.kind().isTrigger() && (header == null || header.nearMisses()
                                || value.kind() != Outcome.Kind.NEAR_MISS);
                        if (trigger && triggers.size() < TraceHeader.MAX_TRIGGERS) {
                            triggers.add(new Trigger(value, List.copyOf(window),
                                    station.isEmpty() ? zone : zone + " > " + station));
                        } else if (!trigger) {
                            others.add(value);
                        }
                    }
                    case TraceEntry.Note note -> {
                        add(window, new Row(millis, "note", note.kind() + ": " + note.text()));
                        switch (note.kind()) {
                            case AntiCheatApi.NOTE_ZONE -> {
                                zone = note.text();
                                station = "";
                            }
                            case AntiCheatApi.NOTE_STATION -> station = note.text();
                            default -> {
                                if (notes.size() < 2000) {
                                    notes.add(note);
                                }
                            }
                        }
                    }
                    case TraceEntry.End end -> ended = true;
                }
            }
            truncated = reader.truncated();
        }
        if (header == null) {
            throw new IOException("Trace without a header");
        }
        return html(file, header, triggers, others, notes, downsample(speeds), lastMillis, truncated, ended, replay);
    }

    private static void add(Deque<Row> window, Row row) {
        window.addLast(row);
        if (window.size() > MAX_ROWS_PER_TRIGGER) {
            window.removeFirst();
        }
    }

    private static String compact(String json) {
        return LONG_DECIMALS.matcher(json).replaceAll("$1");
    }

    private static List<Point> downsample(List<Point> points) {
        if (points.size() <= MAX_POINTS) {
            return points;
        }
        List<Point> kept = new ArrayList<>(MAX_POINTS);
        double step = points.size() / (double) MAX_POINTS;
        for (int i = 0; i < MAX_POINTS; i++) {
            int from = (int) (i * step);
            int to = Math.min(points.size(), (int) ((i + 1) * step));
            Point peak = points.get(from);
            for (int j = from; j < to; j++) {
                if (points.get(j).speed() > peak.speed()) {
                    peak = points.get(j);
                }
            }
            kept.add(peak);
        }
        return kept;
    }

    // ---------------------------------------------------------------- HTML

    private static String html(Path file, TraceHeader header, List<Trigger> triggers, List<Outcome> others,
                               List<TraceEntry.Note> notes, List<Point> speeds, long lastMillis, boolean truncated, boolean ended,
                               @Nullable ReplayResult replay) {
        long start = header.startMillis();
        long end = Math.max(lastMillis, start + 1000L);
        StringBuilder page = new StringBuilder(64 * 1024);
        page.append("""
                <!doctype html>
                <html lang="en"><head><meta charset="utf-8">
                <meta name="viewport" content="width=device-width, initial-scale=1">
                <title>Trace %s</title>
                <style>
                :root { --bg:#fbfbfa; --fg:#1d1d1b; --muted:#6b6a66; --line:#e3e2de; --panel:#ffffff;
                  --speed:#2f6fb0; --flag:#c0392b; --near:#d68910; --setback:#7d3c98; --other:#5d6d7e; }
                @media (prefers-color-scheme: dark) { :root { --bg:#161615; --fg:#ecebe7; --muted:#9a9893;
                  --line:#2e2d2b; --panel:#1e1e1c; --speed:#6ea8e0; --flag:#ef6f5e; --near:#f0b44c;
                  --setback:#b886cf; --other:#9aa7b4; } }
                body { background:var(--bg); color:var(--fg); font:14px/1.45 system-ui, sans-serif; margin:0;
                  padding:24px 16px; }
                main { max-width:1100px; margin:0 auto; }
                h1 { font-size:20px; margin:0 0 4px; } h2 { font-size:16px; margin:28px 0 8px; }
                .muted { color:var(--muted); }
                .panel { background:var(--panel); border:1px solid var(--line); border-radius:8px; padding:12px 14px; }
                dl { display:grid; grid-template-columns:max-content 1fr; gap:4px 16px; margin:0; }
                dt { color:var(--muted); } dd { margin:0; overflow-wrap:anywhere; }
                table { border-collapse:collapse; width:100%%; font:12px/1.4 ui-monospace, monospace; }
                td { border-top:1px solid var(--line); padding:2px 6px; vertical-align:top; overflow-wrap:anywhere; }
                td.t { white-space:nowrap; color:var(--muted); width:1%%; } td.k { white-space:nowrap; width:1%%; }
                tr.outcome td { font-weight:600; } tr.answer td.k, tr.event td.k { color:var(--muted); }
                details { margin:8px 0; } summary { cursor:pointer; font-weight:600; }
                .FLAG { color:var(--flag); } .NEAR_MISS { color:var(--near); } .SETBACK { color:var(--setback); }
                .KICK, .CHECK_FAILURE { color:var(--flag); }
                svg { width:100%%; height:auto; display:block; }
                .scroll { overflow-x:auto; }
                pre { white-space:pre-wrap; margin:6px 0; font:12px/1.4 ui-monospace, monospace; }
                </style></head><body><main>
                """.formatted(escape(header.playerName())));

        page.append("<h1>Trace of ").append(escape(header.playerName())).append("</h1>");
        page.append("<p class=\"muted\">").append(escape(file.getFileName().toString()));
        if (truncated) {
            page.append(" &middot; <strong>cut off</strong>: the file ends in the middle of an entry");
        } else if (!ended) {
            page.append(" &middot; no end entry (the recording did not end normally)");
        }
        page.append("</p>");

        page.append("<div class=\"panel\"><dl>");
        definition(page, "Player", header.playerName() + "  " + header.player());
        definition(page, "Labels", String.join(", ", header.labels()));
        definition(page, "Source", header.source());
        definition(page, "Client brand", String.valueOf(header.brand()));
        if (header.attestation() != null) {
            definition(page, "Consent", Instant.ofEpochMilli(header.attestation().millis()) + ", brand "
                    + header.attestation().brand());
        }
        definition(page, "Start", Instant.ofEpochMilli(start).toString());
        TraceHeader.Window window = header.window();
        if (window != null) {
            StringBuilder text = new StringBuilder(window.reason());
            if (window.by() != null) {
                text.append(" by ").append(window.by());
            }
            if (window.note() != null) {
                text.append(": \"").append(window.note()).append('"');
            }
            text.append(window.warmupMillis() == 0L ? ", starts at the join"
                    : ", starts at a keyframe, warm-up until +" + seconds(window.warmupEndMillis() - start)
                      + " (not compared)");
            if (window.flagMillis() > 0L) {
                text.append(", flag at +").append(seconds(window.flagMillis() - start));
            }
            if (window.rejected() != null) {
                text.append(", vouch rejected: ").append(window.rejected());
            }
            definition(page, "Window", text.toString());
        }
        definition(page, "Recorded", seconds(end - start) + " (end: " + header.endReason() + ")");
        definition(page, "Server", header.serverVersion() + ", protocol " + header.serverProtocol()
                + ", client protocol " + header.clientProtocol());
        definition(page, "Plugin", header.pluginVersion() + ", Grim bridge " + (header.predictionAvailable()
                ? "running" : "off") + ", keep-on " + header.keepOn());
        StringBuilder outcomes = new StringBuilder();
        header.outcomes().forEach((key, count) -> outcomes.append(key).append(" x").append(count).append("   "));
        definition(page, "Outcomes", outcomes.isEmpty() ? "none" : outcomes.toString().trim());
        page.append("</dl></div>");

        if (replay != null) {
            replaySection(page, replay);
        }

        page.append("<h2>Horizontal speed per move</h2>");
        page.append("<div class=\"panel scroll\">").append(chart(speeds, triggers, start, end)).append("</div>");
        page.append("<p class=\"muted\">Blocks moved horizontally between two positions the client sent. Vertical"
                + " lines are triggers.</p>");

        page.append("<h2>Triggers (").append(triggers.size()).append(")</h2>");
        if (triggers.isEmpty()) {
            page.append("<p class=\"muted\">None.</p>");
        }
        for (Trigger trigger : triggers) {
            Outcome outcome = trigger.outcome();
            page.append("<details><summary><span class=\"").append(outcome.kind().name()).append("\">")
                .append(escape(String.format(Locale.ROOT, "+%s  %s %s  %.2f", seconds(outcome.millis() - start),
                        outcome.kind(), outcome.checkId(), outcome.value())))
                .append("</span>");
            if (outcome.millis() < header.warmupEndMillis()) {
                page.append(" <span class=\"muted\">(warm-up)</span>");
            }
            if (!trigger.where().isEmpty()) {
                page.append(" <span class=\"muted\">at ").append(escape(trigger.where())).append("</span>");
            }
            page.append("</summary>");
            if (!outcome.detail().isEmpty()) {
                page.append("<pre>").append(escape(outcome.detail())).append("</pre>");
            }
            page.append("<div class=\"scroll\"><table>");
            for (Row row : trigger.before()) {
                page.append("<tr class=\"").append(row.kind()).append("\"><td class=\"t\">+")
                    .append(seconds(row.millis() - start)).append("</td><td class=\"k\">").append(row.kind())
                    .append("</td><td>").append(escape(row.text())).append("</td></tr>");
            }
            page.append("</table></div></details>");
        }

        if (!notes.isEmpty()) {
            page.append("<h2>Session notes (").append(notes.size()).append(")</h2><div class=\"panel\"><table>");
            for (TraceEntry.Note note : notes) {
                page.append("<tr><td class=\"t\">+").append(seconds(note.millis() - start)).append("</td><td class=\"k\">")
                    .append(escape(note.kind())).append("</td><td>").append(escape(note.text())).append("</td></tr>");
            }
            page.append("</table></div>");
        }

        if (!others.isEmpty()) {
            page.append("<h2>Flags while exempt (").append(others.size()).append(")</h2><div class=\"panel\"><table>");
            for (Outcome outcome : others.subList(0, Math.min(500, others.size()))) {
                page.append("<tr><td class=\"t\">+").append(seconds(outcome.millis() - start)).append("</td><td>")
                    .append(escape(outcome.signature() + "  " + outcome.detail())).append("</td></tr>");
            }
            page.append("</table></div>");
        }
        page.append("</main></body></html>\n");
        return page.toString();
    }

    private static void replaySection(StringBuilder page, ReplayResult replay) {
        page.append("<h2>Replay with this build</h2><div class=\"panel\"><dl>");
        String verdict;
        if (replay.failure() != null) {
            verdict = "stopped: " + replay.failure();
        } else if (replay.faithful()) {
            verdict = "same outcome as live";
        } else {
            verdict = "different from live: " + replay.difference();
        }
        definition(page, "Result", verdict);
        definition(page, "Replayed", replay.inputs() + " inputs, " + replay.ticks() + " ticks, answers "
                + replay.approximations());
        page.append("</dl><table><tr><td class=\"k\"><strong>Trigger</strong></td><td class=\"t\"><strong>Live"
                + "</strong></td><td><strong>Replay</strong></td></tr>");
        replay.triggersPerCheck().forEach((key, counts) -> page.append("<tr><td class=\"k\">").append(escape(key))
                .append("</td><td class=\"t\">").append(counts[0]).append("</td><td>").append(counts[1])
                .append("</td></tr>"));
        page.append("</table></div>");
    }

    private static String chart(List<Point> speeds, List<Trigger> triggers, long start, long end) {
        int width = 1060;
        int height = 180;
        int left = 40;
        int bottom = 20;
        double max = 1.0;
        for (Point point : speeds) {
            max = Math.max(max, Math.min(point.speed(), 20.0));
        }
        double span = Math.max(1L, end - start);
        StringBuilder svg = new StringBuilder();
        svg.append("<svg viewBox=\"0 0 ").append(width).append(' ').append(height)
           .append("\" role=\"img\" aria-label=\"Horizontal speed over time\">");
        for (int i = 0; i <= 4; i++) {
            double value = max * i / 4.0;
            double y = (height - bottom) - (height - bottom - 10) * i / 4.0;
            svg.append(String.format(Locale.ROOT, "<line x1=\"%d\" x2=\"%d\" y1=\"%.1f\" y2=\"%.1f\" "
                    + "stroke=\"var(--line)\"/><text x=\"2\" y=\"%.1f\" font-size=\"10\" fill=\"var(--muted)\">%.2f"
                    + "</text>", left, width, y, y, y + 3, value));
        }
        for (Trigger trigger : triggers) {
            double x = left + (width - left) * (trigger.outcome().millis() - start) / span;
            svg.append(String.format(Locale.ROOT, "<line x1=\"%.1f\" x2=\"%.1f\" y1=\"0\" y2=\"%d\" stroke-width=\"1.5\" "
                            + "class=\"%s\" stroke=\"currentColor\"><title>%s</title></line>", x, x, height - bottom,
                    trigger.outcome().kind().name(), escape(trigger.outcome().signature())));
        }
        StringBuilder line = new StringBuilder();
        for (Point point : speeds) {
            double x = left + (width - left) * (point.millis() - start) / span;
            double y = (height - bottom) - (height - bottom - 10) * Math.min(point.speed(), max) / max;
            line.append(String.format(Locale.ROOT, "%.1f,%.1f ", x, y));
        }
        svg.append("<polyline fill=\"none\" stroke=\"var(--speed)\" stroke-width=\"1.2\" points=\"")
           .append(line.toString().trim()).append("\"/>");
        svg.append(String.format(Locale.ROOT, "<text x=\"%d\" y=\"%d\" font-size=\"10\" fill=\"var(--muted)\">0 s</text>"
                        + "<text x=\"%d\" y=\"%d\" font-size=\"10\" fill=\"var(--muted)\" text-anchor=\"end\">%s</text>",
                left, height - 4, width, height - 4, seconds(end - start)));
        svg.append("</svg>");
        return svg.toString();
    }

    private static void definition(StringBuilder page, String term, String value) {
        page.append("<dt>").append(escape(term)).append("</dt><dd>").append(escape(value)).append("</dd>");
    }

    static String seconds(long millis) {
        return String.format(Locale.ROOT, "%.3fs", millis / 1000.0);
    }

    static String escape(String text) {
        StringBuilder escaped = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '<' -> escaped.append("&lt;");
                case '>' -> escaped.append("&gt;");
                case '&' -> escaped.append("&amp;");
                case '"' -> escaped.append("&quot;");
                default -> escaped.append(c);
            }
        }
        return escaped.toString();
    }
}
