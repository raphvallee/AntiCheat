package me.raph.anticheat.replay;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordedFrame;
import jdk.jfr.consumer.RecordedStackTrace;
import jdk.jfr.consumer.RecordedThread;
import jdk.jfr.consumer.RecordingFile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Compares what AntiCheat and Grim cost during a Line run with both installed, from the server's Java Flight
 * Recording ({@code -PwithGrim -Pline.jfr}):
 * <pre>
 *   ./gradlew lineCompare [--args="[line.jfr] [results.json]"]
 * </pre>
 * Only the samples from the agent's join to the end of the run count, the window of AntiCheat's own profiler (the
 * {@code performance} of {@code results.json}); the report goes to {@code compare.txt} next to the results.
 * Both are measured the same way, which AntiCheat's own profiler cannot do for Grim: every CPU sample JFR took
 * ({@code jdk.ExecutionSample}) belongs to the plugin whose frame is nearest the top of its stack, so what a plugin
 * does inside the server or Netty counts for that plugin, and AntiCheat's Grim bridge (called by Grim) counts for
 * AntiCheat. A Netty handler calls the next one, so the search stops at the pipeline: the handlers after a plugin's
 * (the server's own decoding and handling) never count for it. Samples are split by thread: the server's main thread, Netty, and the rest (Grim's own threads).
 */
public final class LineCompare {

    static final Path DEFAULT_RECORDING = Path.of("e2e/stage/run/line/line.jfr");
    static final Path DEFAULT_RESULTS = LineFidelity.DEFAULT_RESULTS;
    /**
     * The test tools that run on the Line server (the stage, the Line's data): neither plugin's cost.
     */
    private static final String[] TOOLS = {"me.raph.anticheat.stage.", "me.raph.anticheat.line."};
    private static final int HOTSPOTS = 10;
    /**
     * Where Netty hands a packet from one pipeline handler to the next.
     */
    private static final String PIPELINE = "io.netty.channel.AbstractChannelHandlerContext";

    enum Owner {
        ANTICHEAT("AntiCheat", "me.raph.anticheat."),
        GRIM("Grim", "ac.grim.grimac.", "com.lmax.disruptor.");

        final String label;
        final String[] packages;

        Owner(String label, String... packages) {
            this.label = label;
            this.packages = packages;
        }

        static Owner of(String className) {
            for (Owner owner : values()) {
                for (String prefix : owner.packages) {
                    if (className.startsWith(prefix)) {
                        return owner;
                    }
                }
            }
            return null;
        }
    }

    enum Where {
        MAIN("main thread"), NETTY("Netty"), OTHER("other threads");

        final String label;

        Where(String label) {
            this.label = label;
        }

        static Where of(RecordedThread thread) {
            String name = thread == null || thread.getJavaName() == null ? "" : thread.getJavaName();
            if (name.equals("Server thread")) {
                return MAIN;
            }
            return name.contains("Netty") || name.contains("netty") ? NETTY : OTHER;
        }
    }

    /**
     * Samples of one plugin: by thread kind, and by its topmost method (where its own time goes).
     */
    static final class Tally {
        final Map<Where, Long> byThread = new EnumMap<>(Where.class);
        final Map<String, Long> methods = new HashMap<>();
        long total;

        void add(Where where, String method) {
            total++;
            byThread.merge(where, 1L, Long::sum);
            methods.merge(method, 1L, Long::sum);
        }
    }

    private LineCompare() {
    }

    public static void main(String[] args) throws IOException {
        Path recording = args.length > 0 ? Path.of(args[0]) : DEFAULT_RECORDING;
        Path results = args.length > 1 ? Path.of(args[1]) : DEFAULT_RESULTS;
        if (!Files.isRegularFile(recording)) {
            System.err.println("No recording at " + recording.toAbsolutePath()
                    + ": run the Line with -PwithGrim -Pline.jfr");
            System.exit(2);
        }
        Instant from = Instant.MIN;
        Instant to = Instant.MAX;
        if (Files.isRegularFile(results)) {
            JsonObject run = JsonParser.parseString(Files.readString(results, StandardCharsets.UTF_8))
                                       .getAsJsonObject();
            JsonElement performance = run.get("performance");
            if (performance != null && performance.isJsonObject()) {
                JsonObject profile = performance.getAsJsonObject();
                from = Instant.ofEpochMilli(profile.get("startedMillis").getAsLong());
                to = from.plusMillis(profile.get("elapsedMillis").getAsLong());
            }
        }
        if (from.equals(Instant.MIN)) {
            System.out.println("No profiled window in " + results.toAbsolutePath()
                    + ": counting the whole recording, server start included");
        }
        String report = report(recording, from, to);
        System.out.println(report);
        Files.writeString(results.resolveSibling("compare.txt"), report, StandardCharsets.UTF_8);
    }

    static String report(Path recording, Instant from, Instant to) throws IOException {
        Map<Owner, Tally> tallies = new EnumMap<>(Owner.class);
        for (Owner owner : Owner.values()) {
            tallies.put(owner, new Tally());
        }
        Map<Where, Long> all = new EnumMap<>(Where.class);
        long samples = 0;
        String period = null;
        try (RecordingFile file = new RecordingFile(recording)) {
            while (file.hasMoreEvents()) {
                RecordedEvent event = file.readEvent();
                String type = event.getEventType().getName();
                if (type.equals("jdk.ActiveSetting") && event.getString("name").equals("period")
                        && isExecutionSample(event.getLong("id"), file)) {
                    period = event.getString("value");
                    continue;
                }
                if (!type.equals("jdk.ExecutionSample") || event.getStartTime().isBefore(from)
                        || event.getStartTime().isAfter(to)) {
                    continue;
                }
                samples++;
                Where where = Where.of(event.getThread("sampledThread"));
                all.merge(where, 1L, Long::sum);
                RecordedStackTrace stack = event.getStackTrace();
                if (stack == null) {
                    continue;
                }
                for (RecordedFrame frame : stack.getFrames()) {
                    if (frame.getMethod() == null || frame.getMethod().getType() == null) {
                        continue;
                    }
                    String className = frame.getMethod().getType().getName();
                    if (className.startsWith(PIPELINE) || isTool(className)) {
                        // The next Netty handler runs inside the previous one: what is above this frame is not
                        // the work of the plugin handler below it.
                        break;
                    }
                    Owner owner = Owner.of(className);
                    if (owner != null) {
                        tallies.get(owner).add(where, shortName(className) + "." + frame.getMethod().getName());
                        break;
                    }
                }
            }
        }
        return format(recording, samples, all, tallies, period);
    }

    private static boolean isTool(String className) {
        for (String prefix : TOOLS) {
            if (className.startsWith(prefix)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isExecutionSample(long settingId, RecordingFile file) throws IOException {
        for (var type : file.readEventTypes()) {
            if (type.getId() == settingId) {
                return type.getName().equals("jdk.ExecutionSample");
            }
        }
        return false;
    }

    private static String shortName(String className) {
        for (Owner owner : Owner.values()) {
            for (String prefix : owner.packages) {
                if (className.startsWith(prefix)) {
                    return className.substring(prefix.length());
                }
            }
        }
        return className;
    }

    static String format(Path recording, long samples, Map<Where, Long> all, Map<Owner, Tally> tallies,
                         String period) {
        StringBuilder out = new StringBuilder();
        out.append("AntiCheat and Grim, CPU samples of ").append(recording.getFileName()).append(": ")
           .append(samples).append(" samples of running Java code");
        if (period != null) {
            out.append(", one every ").append(period).append(" per thread");
        }
        out.append('\n');
        out.append(String.format(Locale.ROOT, "%-10s %10s %8s", "", "samples", "share"));
        for (Where where : Where.values()) {
            out.append(String.format(Locale.ROOT, " %16s", where.label));
        }
        out.append('\n');
        for (Owner owner : Owner.values()) {
            Tally tally = tallies.get(owner);
            out.append(String.format(Locale.ROOT, "%-10s %10d %7.2f%%", owner.label, tally.total,
                    percent(tally.total, samples)));
            for (Where where : Where.values()) {
                long count = tally.byThread.getOrDefault(where, 0L);
                out.append(String.format(Locale.ROOT, " %8d %6.2f%%", count, percent(count, all.getOrDefault(where,
                        0L))));
            }
            out.append('\n');
        }
        long anticheat = tallies.get(Owner.ANTICHEAT).total;
        long grim = tallies.get(Owner.GRIM).total;
        if (anticheat > 0 && grim > 0) {
            out.append(String.format(Locale.ROOT, "Grim takes %.2fx the CPU of AntiCheat%n", (double) grim / anticheat));
        }
        out.append("(share of every sample, then per thread kind the plugin's samples and their share of that"
                + " thread kind's samples)\n");
        for (Owner owner : Owner.values()) {
            Tally tally = tallies.get(owner);
            out.append('\n').append(owner.label).append(", where its samples are (its topmost method):\n");
            List<Map.Entry<String, Long>> top = new ArrayList<>(tally.methods.entrySet());
            top.sort(Map.Entry.<String, Long>comparingByValue(Comparator.reverseOrder())
                              .thenComparing(Map.Entry.comparingByKey()));
            for (Map.Entry<String, Long> entry : top.subList(0, Math.min(HOTSPOTS, top.size()))) {
                out.append(String.format(Locale.ROOT, "  %7d %6.2f%%  %s%n", entry.getValue(),
                        percent(entry.getValue(), tally.total), entry.getKey()));
            }
        }
        out.append("\nSampled, not timed: a plugin with few samples has a wide margin. Grim simulates every move"
                + " (a prediction engine), AntiCheat does not: this compares cost, not what each one catches.\n");
        return out.toString();
    }

    private static double percent(long part, long whole) {
        return whole == 0 ? 0.0 : part * 100.0 / whole;
    }
}
