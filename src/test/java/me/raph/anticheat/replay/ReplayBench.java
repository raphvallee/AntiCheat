package me.raph.anticheat.replay;

import me.raph.anticheat.api.PerformanceProfile;
import me.raph.anticheat.profile.Profiler;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Measures what AntiCheat costs on the main thread, per player and per tick, without a server. One trace is replayed
 * as many players at once, one server tick at a time, on one thread: the time of each server tick is measured, and
 * the checks are measured by the {@link Profiler}. The report is printed and written to {@code --out}:
 * <pre>
 *  ./gradlew replayBench --args="&lt;trace.actrace&gt; [--players 1,10,50] [--rounds 3] [--warmup 5] [--out bench.txt]"
 * </pre>
 * Every player must replay faithfully in every round, or the benchmark stops: players that shared state would show
 * up there, and their numbers would mean nothing.
 */
public final class ReplayBench {

    private static final String USAGE = "Usage: replayBench <trace.actrace> [--players 1,10,50] [--rounds 3]"
            + " [--warmup 5] [--out bench.txt]";
    private static final String TRACE_SUFFIX = ".actrace";
    private static final int[] BUDGET_MILLIS = {5, 10, 25};
    private static final List<String> CAVEATS = List.of(
            "Replayed answers stand in for the server's reads (ServerView): live, those reads cost more than here.",
            "No Netty work: decoding packets (capture-client, capture-server) is not in these numbers.",
            "No trace recording: live Line numbers include the Flight Recorder writing the trace, these do not.",
            "One thread, players in turn: what grows with N here is cache pressure and memory, not lock contention.");

    private ReplayBench() {
    }

    public static void main(String[] args) throws IOException {
        Options options;
        try {
            options = Options.parse(args);
        } catch (IllegalArgumentException e) {
            System.err.println(e.getMessage());
            System.err.println(USAGE);
            System.exit(2);
            return;
        }
        ReplayHarness.Loaded trace = ReplayHarness.Session.load(options.trace());
        System.out.println(String.format(Locale.ROOT, "Loaded %d entries, truncated: %s", trace.entries().size(),
                trace.truncated() ? "yes" : "no"));
        warmUp(trace, options.warmup());
        List<Measurement> measurements = new ArrayList<>();
        for (int players : options.players()) {
            measurements.add(measure(trace, players, options.rounds()));
        }
        String report = report(options, measurements);
        System.out.print(report);
        Files.writeString(options.out(), report, StandardCharsets.UTF_8);
        System.out.println("Report written to " + options.out().toAbsolutePath());
    }

    /**
     * Replays the trace as one player, {@code times} times, without measuring: the hot code gets compiled first.
     */
    private static void warmUp(ReplayHarness.Loaded trace, int times) {
        System.out.println("Warm-up: replaying the trace " + times + " time(s) as one player, not measured");
        for (int i = 0; i < times; i++) {
            ReplayHarness.Session session = ReplayHarness.Session.open(trace, ReplayHarness.Mode.STRICT, Profiler.NONE);
            boolean more = true;
            while (more) {
                more = session.advanceTick();
            }
        }
    }

    /**
     * Replays the trace as {@code players} players at once, {@code rounds} times, timing every server tick of them.
     * The profiler is started once, so its checks sum over the rounds.
     */
    private static Measurement measure(ReplayHarness.Loaded trace, int players, int rounds) {
        Profiler profiler = new Profiler();
        profiler.start();
        Samples samples = new Samples();
        long playerTicks = 0;
        ReplayResult sample = null;
        for (int round = 1; round <= rounds; round++) {
            System.out.println(String.format(Locale.ROOT, "Measuring %d players, round %d of %d", players, round,
                    rounds));
            List<ReplayHarness.Session> sessions = new ArrayList<>(players);
            for (int i = 0; i < players; i++) {
                sessions.add(ReplayHarness.Session.open(trace, ReplayHarness.Mode.STRICT, profiler));
            }
            ReplayResult[] results = new ReplayResult[players];
            int active = players;
            while (active > 0) {
                long tickNanos = 0;
                int ticked = 0;
                for (int i = 0; i < players; i++) {
                    if (results[i] != null) {
                        continue;
                    }
                    ReplayHarness.Session session = sessions.get(i);
                    long begin = System.nanoTime();
                    boolean more = session.advanceTick();
                    tickNanos += System.nanoTime() - begin;
                    ticked++;
                    if (!more) {
                        results[i] = session.result();
                        active--;
                    }
                }
                samples.add(tickNanos);
                playerTicks += ticked;
            }
            for (int i = 0; i < players; i++) {
                requireFaithful(results[i], i, round);
            }
            if (sample == null) {
                sample = results[0];
            }
        }
        return new Measurement(players, samples.sorted(), playerTicks, profiler.snapshot(), sample);
    }

    /**
     * Stops the benchmark when a player did not reproduce the live outcome: its numbers would come from a broken
     * replay.
     */
    private static void requireFaithful(ReplayResult result, int player, int round) {
        if (result.failure() == null && result.faithful()) {
            return;
        }
        String why = result.failure() != null
                ? result.failure().kind() + ": " + result.failure().getMessage()
                : result.difference();
        System.err.println("Player index " + player + " in round " + round + " did not replay faithfully: " + why);
        System.exit(1);
    }

    private static String report(Options options, List<Measurement> measurements) {
        ReplayResult sample = measurements.get(0).sample();
        Measurement smallest = measurements.stream().min(Comparator.comparingInt(Measurement::players)).orElseThrow();
        Measurement largest = measurements.stream().max(Comparator.comparingInt(Measurement::players)).orElseThrow();
        StringBuilder out = new StringBuilder();
        out.append(String.format(Locale.ROOT,
                "Replay benchmark of %s: %d ticks per player, %d inputs, warm-up %d, %d rounds%n",
                options.trace().getFileName(), sample.ticks(), sample.inputs(), options.warmup(), options.rounds()));
        out.append("(each server tick replays one tick of every player in turn, on one thread; trace decoding is done"
                + " before timing)\n");
        out.append("Fidelity: every player of every round reproduced the live outcomes (checked after each round)\n\n");
        out.append(String.format(Locale.ROOT, "%7s %7s %12s %12s %12s %12s %12s %18s %16s%n", "players", "samples",
                "mean/tick", "p50", "p95", "p99", "max", "per player-tick", "share of 50 ms"));
        for (Measurement m : measurements) {
            long[] s = m.samples();
            out.append(String.format(Locale.ROOT, "%7d %7d %12s %12s %12s %12s %12s %18s %16s%n", m.players(),
                    s.length, millis(m.meanNanos()), millis(percentile(s, 0.50)), millis(percentile(s, 0.95)),
                    millis(percentile(s, 0.99)), millis(s[s.length - 1]), micros(m.perPlayerNanos()),
                    share(m.meanNanos() / PerformanceProfile.TICK_NANOS)));
        }
        out.append("samples: server ticks replayed, plus the trailing work after the last tick\n\n");
        out.append(String.format(Locale.ROOT,
                "Per player-tick cost at %s: %s; at the largest N (%s): %s (ratio Y/X = %.2f: above 1 means the cost"
                        + " per player grows with players)%n",
                playersText(smallest.players()), micros(smallest.perPlayerNanos()),
                playersText(largest.players()), micros(largest.perPlayerNanos()),
                largest.perPlayerNanos() / smallest.perPlayerNanos()));
        List<String> fits = new ArrayList<>();
        for (int budget : BUDGET_MILLIS) {
            fits.add(budget + " ms: " + (long) Math.floor(budget * 1_000_000.0 / largest.perPlayerNanos()));
        }
        out.append("Players that fit in a main thread budget, at the per player-tick cost of the largest N: ")
           .append(String.join(", ", fits)).append("\n\n");
        PerformanceProfile profile = largest.profile();
        long measured = largest.total();
        long checks = profile.checkNanos();
        out.append(String.format(Locale.ROOT, "Checks at %d players (all rounds), costliest first:%n",
                largest.players()));
        out.append(String.format(Locale.ROOT, "%-24s %10s %12s %12s %12s %20s%n", "", "calls", "total", "mean", "max",
                "share of all time"));
        profile.checks().entrySet().stream()
               .sorted(Comparator.comparingLong(
                       (Map.Entry<String, PerformanceProfile.Timing> entry) -> entry.getValue().totalNanos())
                                 .reversed())
               .forEach(entry -> out.append(check(entry.getKey(), entry.getValue(), measured)));
        out.append(String.format(Locale.ROOT, "Checks: %s of %s (%.2f%%), the rest is the framework (client view,"
                + " trackers, exemptions)%n", millis(checks), millis(measured), checks * 100.0 / measured));
        out.append('\n');
        CAVEATS.forEach(caveat -> out.append(caveat).append('\n'));
        return out.toString();
    }

    private static String check(String id, PerformanceProfile.Timing timing, long measured) {
        return String.format(Locale.ROOT, "%-24s %10d %12s %12s %12s %20s%n", id, timing.calls(),
                millis(timing.totalNanos()), micros(timing.meanNanos()), micros(timing.maxNanos()),
                share(timing.totalNanos() / (double) measured));
    }

    /**
     * Nearest rank percentile of sorted values: the same formula as {@link Profiler}, whose version is package private.
     */
    private static long percentile(long[] sorted, double fraction) {
        int rank = (int) Math.ceil(fraction * sorted.length);
        return sorted[Math.clamp(rank - 1, 0, sorted.length - 1)];
    }

    /**
     * Path of the report when {@code --out} is not given: next to the trace. A trace name without the trace suffix
     * gets the report suffix added, so the trace itself is never overwritten.
     */
    private static Path defaultOut(Path trace) {
        String name = trace.getFileName().toString();
        String stem = name.endsWith(TRACE_SUFFIX) ? name.substring(0, name.length() - TRACE_SUFFIX.length()) : name;
        return trace.resolveSibling(stem + ".bench.txt");
    }

    private static String playersText(int players) {
        return players + (players == 1 ? " player" : " players");
    }

    private static String millis(double nanos) {
        return String.format(Locale.ROOT, "%.3f ms", nanos / 1_000_000.0);
    }

    private static String micros(double nanos) {
        return String.format(Locale.ROOT, "%.2f us", nanos / 1_000.0);
    }

    private static String share(double fraction) {
        return String.format(Locale.ROOT, "%.2f%%", fraction * 100.0);
    }

    /**
     * The main thread time of each server tick, growable like the profiler's samples.
     */
    private static final class Samples {

        private long[] values = new long[1024];
        private int size;

        void add(long nanos) {
            if (size == values.length) {
                values = Arrays.copyOf(values, size * 2);
            }
            values[size++] = nanos;
        }

        long[] sorted() {
            long[] sorted = Arrays.copyOf(values, size);
            Arrays.sort(sorted);
            return sorted;
        }
    }

    /**
     * One players value over all its rounds: the sorted time of every server tick, the player ticks, the checks, and
     * one of the replays (for the ticks and inputs of the report).
     */
    private record Measurement(int players, long[] samples, long playerTicks, PerformanceProfile profile,
                               ReplayResult sample) {

        long total() {
            return Arrays.stream(samples).sum();
        }

        double meanNanos() {
            return (double) total() / samples.length;
        }

        double perPlayerNanos() {
            return (double) total() / playerTicks;
        }
    }

    /**
     * The command line, checked. Anything wrong is an {@link IllegalArgumentException}, reported with the usage line.
     */
    private record Options(Path trace, List<Integer> players, int rounds, int warmup, Path out) {

        static Options parse(String[] args) {
            Path trace = null;
            List<Integer> players = List.of(1, 10, 50);
            int rounds = 3;
            int warmup = 5;
            Path out = null;
            for (int i = 0; i < args.length; i++) {
                String arg = args[i];
                if (!arg.startsWith("--")) {
                    if (trace != null) {
                        throw new IllegalArgumentException("Unexpected argument " + arg);
                    }
                    trace = Path.of(arg);
                } else {
                    switch (arg) {
                        case "--players" -> players = positives(value(args, ++i, arg), arg);
                        case "--rounds" -> rounds = number(value(args, ++i, arg), arg, 1);
                        case "--warmup" -> warmup = number(value(args, ++i, arg), arg, 0);
                        case "--out" -> out = Path.of(value(args, ++i, arg));
                        default -> throw new IllegalArgumentException("Unknown option " + arg);
                    }
                }
            }
            if (trace == null) {
                throw new IllegalArgumentException("Missing trace file");
            }
            if (!Files.isRegularFile(trace)) {
                throw new IllegalArgumentException("Not a trace file: " + trace);
            }
            return new Options(trace, players, rounds, warmup, out == null ? defaultOut(trace) : out);
        }

        private static String value(String[] args, int index, String option) {
            if (index >= args.length) {
                throw new IllegalArgumentException("Missing value for " + option);
            }
            return args[index];
        }

        private static List<Integer> positives(String text, String option) {
            List<Integer> values = new ArrayList<>();
            for (String part : text.split(",", -1)) {
                values.add(number(part, option, 1));
            }
            return values;
        }

        private static int number(String text, String option, int minimum) {
            try {
                int value = Integer.parseInt(text);
                if (value >= minimum) {
                    return value;
                }
            } catch (NumberFormatException e) {
                // Reported below, like a number under the minimum.
            }
            throw new IllegalArgumentException("Bad value for " + option + ": '" + text
                    + "', expected a whole number of at least " + minimum);
        }
    }
}
