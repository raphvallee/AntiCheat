package me.raph.anticheat.api;

import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;

/**
 * What the anticheat cost while it was profiled ({@link AntiCheatApi#startProfiling()}). Times are in nanoseconds.
 *
 * @param startedMillis when profiling started (epoch milliseconds)
 * @param elapsedMillis how long it has been profiling
 * @param inputs        packets and integration updates processed on the main thread
 * @param ticks         the anticheat's main thread work per server tick (the drain, then the tick)
 * @param sections      parts of the pipeline by name: {@link #CAPTURE_CLIENT} and {@link #CAPTURE_SERVER} (Netty
 *                      threads), {@link #DRAIN} and {@link #TICK} (main thread), and within those two,
 *                      {@link #SERVER_READS} and {@link #RECORD}
 * @param checks        every check call by check id, on the main thread; part of {@code drain} and {@code tick}
 */
public record PerformanceProfile(long startedMillis, long elapsedMillis, long inputs, Ticks ticks,
                                 Map<String, Timing> sections, Map<String, Timing> checks) {

    /**
     * Decoding a client packet into a record and queueing it, on the Netty thread.
     */
    public static final String CAPTURE_CLIENT = "capture-client";
    /**
     * Decoding a server packet into records and queueing them, on the Netty thread.
     */
    public static final String CAPTURE_SERVER = "capture-server";
    /**
     * Draining every inbox at the start of the tick: client view, trackers and the checks of each packet.
     */
    public static final String DRAIN = "drain";
    /**
     * The tick after the drain: live exemptions and tick checks.
     */
    public static final String TICK = "tick";
    /**
     * Reads of the server (Bukkit) through ServerView, on the main thread; part of drain and tick.
     */
    public static final String SERVER_READS = "server-reads";
    /**
     * Writing the player's trace (Flight Recorder or rolling buffer), on the main thread; part of drain and tick.
     * Zero for players nobody records. Includes the server reads a rolling buffer makes for its keyframes.
     */
    public static final String RECORD = "record";
    /**
     * Length of a server tick at 20 TPS.
     */
    public static final long TICK_NANOS = 50_000_000L;

    public PerformanceProfile {
        // Sorted by name, so reports and files list them in a stable order.
        sections = Collections.unmodifiableSortedMap(new TreeMap<>(sections));
        checks = Collections.unmodifiableSortedMap(new TreeMap<>(checks));
    }

    /**
     * Main thread time of every check together.
     */
    public long checkNanos() {
        long total = 0L;
        for (Timing timing : checks.values()) {
            total += timing.totalNanos();
        }
        return total;
    }

    /**
     * Calls of one measured part.
     */
    public record Timing(long calls, long totalNanos, long maxNanos) {

        public double meanNanos() {
            return calls == 0 ? 0.0 : (double) totalNanos / calls;
        }
    }

    /**
     * The anticheat's main thread time per server tick. Percentiles are nearest rank.
     *
     * @param playerTicks    the players online at each tick, summed over the ticks
     * @param perPlayerNanos main thread time per player and tick: every tick's time over {@code playerTicks}, so
     *                       it stays right when players join and leave during the profile
     */
    public record Ticks(long count, long meanNanos, long p50Nanos, long p95Nanos, long p99Nanos, long p999Nanos,
                        long maxNanos, long playerTicks, long perPlayerNanos) {

        /**
         * Share of a 50 ms tick the anticheat takes on average.
         */
        public double budgetShare() {
            return (double) meanNanos / TICK_NANOS;
        }
    }
}
