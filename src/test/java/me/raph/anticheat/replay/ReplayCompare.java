package me.raph.anticheat.replay;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.reflect.TypeToken;
import me.raph.anticheat.capture.TraceFormat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

/**
 * Replays many traces with the current build and compares, per trace and per check, the triggers they had live
 * (the build that recorded them) with the triggers now:
 * <pre>
 *   ./gradlew replayCompare --args="[trace or folder ...] [--save results.json] [--against results.json]"
 * </pre>
 * Without paths, the corpus. To compare two builds (A/B), run it on the first with {@code --save}, then on the
 * second with {@code --against} the saved file: the last column is then the first build's count.
 */
public final class ReplayCompare {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private ReplayCompare() {
    }

    public static void main(String[] args) throws IOException {
        List<Path> roots = new ArrayList<>();
        Path save = null;
        Path against = null;
        for (int i = 0; i < args.length; i++) {
            switch (args[i]) {
                case "--save" -> save = Path.of(args[++i]);
                case "--against" -> against = Path.of(args[++i]);
                default -> roots.add(Path.of(args[i]));
            }
        }
        if (roots.isEmpty()) {
            roots.add(Corpus.SOURCE);
        }
        Map<String, Map<String, Integer>> baseline = against == null ? Map.of()
                : GSON.fromJson(Files.readString(against, StandardCharsets.UTF_8),
                new TypeToken<Map<String, Map<String, Integer>>>() {
                }.getType());

        List<Path> traces = new ArrayList<>();
        for (Path root : roots) {
            if (Files.isDirectory(root)) {
                try (Stream<Path> files = Files.walk(root)) {
                    files.filter(file -> file.getFileName().toString().endsWith(TraceFormat.EXTENSION)).sorted()
                         .forEach(traces::add);
                }
            } else {
                traces.add(root);
            }
        }
        if (traces.isEmpty()) {
            System.out.println("No trace found in " + roots);
            return;
        }

        Map<String, Map<String, Integer>> results = new TreeMap<>();
        Map<String, int[]> totals = new TreeMap<>();
        boolean withBaseline = against != null;
        for (Path trace : traces) {
            String name = roots.size() == 1 && Files.isDirectory(roots.getFirst())
                    ? roots.getFirst().relativize(trace).toString().replace('\\', '/') : trace.toString();
            ReplayResult result = ReplayHarness.replay(trace, ReplayHarness.Mode.LENIENT);
            System.out.println(name + "  (" + result.approximations()
                    + (result.failure() == null ? "" : ", STOPPED: " + result.failure()) + ")");
            Map<String, Integer> now = new TreeMap<>();
            Map<String, int[]> perCheck = result.triggersPerCheck();
            Map<String, Integer> before = baseline.getOrDefault(name, Map.of());
            java.util.Set<String> keys = new java.util.TreeSet<>(perCheck.keySet());
            keys.addAll(before.keySet());
            for (String key : keys) {
                int[] counts = perCheck.getOrDefault(key, new int[2]);
                int previous = before.getOrDefault(key, 0);
                now.put(key, counts[1]);
                int[] total = totals.computeIfAbsent(key, k -> new int[3]);
                total[0] += counts[0];
                total[1] += counts[1];
                total[2] += previous;
                System.out.println(String.format(Locale.ROOT, "    %-28s live %4d   now %4d%s", key, counts[0],
                        counts[1], withBaseline ? String.format(Locale.ROOT, "   saved %4d", previous) : ""));
            }
            results.put(name, now);
        }

        System.out.println();
        System.out.println(String.format(Locale.ROOT, "%-30s %6s %6s%s", "Total", "live", "now",
                withBaseline ? String.format(Locale.ROOT, " %6s", "saved") : ""));
        totals.forEach((key, total) -> System.out.println(String.format(Locale.ROOT, "%-30s %6d %6d%s", key,
                total[0], total[1], withBaseline ? String.format(Locale.ROOT, " %6d", total[2]) : "")));
        if (save != null) {
            Files.writeString(save, GSON.toJson(results) + "\n", StandardCharsets.UTF_8);
            System.out.println("Saved to " + save.toAbsolutePath());
        }
    }
}
