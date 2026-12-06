package me.raph.anticheat.profile;

import me.raph.anticheat.api.PerformanceProfile;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.LongAdder;

/**
 * Measures what the anticheat costs: the time of every check call, of each part of the pipeline, and of the whole
 * main thread work of every server tick. Off until {@link #start()}; while off, each measuring point costs one
 * volatile read.
 *
 * <p>A measuring point is {@code long begin = profiler.begin(); ...; profiler.end(section, begin);}. Sections may be
 * timed from any thread (the capture runs on Netty threads); {@link #serverTick} is main thread only.
 *
 * <p>Every measured call includes the cost of the timer itself (two {@link System#nanoTime()} calls, tens of
 * nanoseconds): the numbers of a check that does almost nothing are mostly that.
 */
public final class Profiler {

    public static final String CAPTURE_CLIENT = PerformanceProfile.CAPTURE_CLIENT;
    public static final String CAPTURE_SERVER = PerformanceProfile.CAPTURE_SERVER;
    public static final String DRAIN = PerformanceProfile.DRAIN;
    public static final String TICK = PerformanceProfile.TICK;
    public static final String SERVER_READS = PerformanceProfile.SERVER_READS;
    public static final String RECORD = PerformanceProfile.RECORD;

    /**
     * Never started: what a {@code PlayerData} measures with until the plugin gives it its own.
     */
    public static final Profiler NONE = new Profiler(false);

    /**
     * Server ticks kept for the percentiles: 12 hours at 20 TPS. Later ticks still count in the mean and the max.
     */
    static final int MAX_TICK_SAMPLES = 12 * 60 * 60 * 20;
    private static final long OFF = Long.MIN_VALUE;

    private final boolean startable;
    private volatile boolean running;
    private volatile State state = new State();

    public Profiler() {
        this(true);
    }

    private Profiler(boolean startable) {
        this.startable = startable;
    }

    /**
     * Starts measuring from now, dropping what was measured before.
     */
    public void start() {
        if (!startable) {
            throw new UnsupportedOperationException("Profiler.NONE never starts");
        }
        state = new State();
        running = true;
    }

    public boolean isRunning() {
        return running;
    }

    /**
     * The start of a measured call: the current time, or a marker that tells {@link #end} to measure nothing.
     */
    public long begin() {
        return running ? System.nanoTime() : OFF;
    }

    /**
     * The end of a call to {@code section} that began at {@code begin}.
     *
     * @return the current time, to begin the next call with, or the marker when nothing was measured
     */
    public long end(String section, long begin) {
        if (begin == OFF) {
            return OFF;
        }
        long now = System.nanoTime();
        state.timing(state.sections, section).add(now - begin);
        return now;
    }

    /**
     * The end of a call to the check {@code checkId} that began at {@code begin}.
     */
    public void endCheck(String checkId, long begin) {
        if (begin == OFF) {
            return;
        }
        long nanos = System.nanoTime() - begin;
        state.timing(state.checks, checkId).add(nanos);
    }

    /**
     * Inputs (packets in both directions, integration updates) the drain processed.
     */
    public void inputs(int count) {
        if (running) {
            state.inputs.add(count);
        }
    }

    /**
     * The anticheat's main thread work of one server tick, from {@code begin} to {@code end}, with {@code players}
     * players online. Main thread only.
     */
    public void serverTick(long begin, long end, int players) {
        if (begin == OFF || end == OFF) {
            return;
        }
        state.tick(end - begin, players);
    }

    /**
     * What was measured since {@link #start()}, or {@code null} if it never started. Measuring goes on. Main thread.
     */
    public @Nullable PerformanceProfile snapshot() {
        if (!running) {
            return null;
        }
        return state.snapshot();
    }

    private static final class State {

        private final long startedNanos = System.nanoTime();
        private final long startedMillis = System.currentTimeMillis();
        private final Map<String, Timing> sections = new ConcurrentHashMap<>();
        private final Map<String, Timing> checks = new ConcurrentHashMap<>();
        private final LongAdder inputs = new LongAdder();
        // Main thread only.
        private long[] ticks = new long[1024];
        private int sampled;
        private long tickCount;
        private long tickTotal;
        private long tickMax;
        private long playerTicks;

        Timing timing(Map<String, Timing> map, String key) {
            Timing timing = map.get(key);
            return timing != null ? timing : map.computeIfAbsent(key, ignored -> new Timing());
        }

        void tick(long nanos, int players) {
            tickCount++;
            playerTicks += Math.max(0, players);
            tickTotal += nanos;
            tickMax = Math.max(tickMax, nanos);
            if (sampled == MAX_TICK_SAMPLES) {
                return;
            }
            if (sampled == ticks.length) {
                ticks = Arrays.copyOf(ticks, Math.min(MAX_TICK_SAMPLES, ticks.length * 2));
            }
            ticks[sampled++] = nanos;
        }

        PerformanceProfile snapshot() {
            long[] sorted = Arrays.copyOf(ticks, sampled);
            Arrays.sort(sorted);
            PerformanceProfile.Ticks tickStats = new PerformanceProfile.Ticks(tickCount,
                    tickCount == 0 ? 0L : tickTotal / tickCount, percentile(sorted, 0.50),
                    percentile(sorted, 0.95), percentile(sorted, 0.99), percentile(sorted, 0.999), tickMax,
                    playerTicks, playerTicks == 0 ? 0L : tickTotal / playerTicks);
            return new PerformanceProfile(startedMillis, (System.nanoTime() - startedNanos) / 1_000_000L,
                    inputs.sum(), tickStats, timings(sections), timings(checks));
        }

        private static Map<String, PerformanceProfile.Timing> timings(Map<String, Timing> map) {
            Map<String, PerformanceProfile.Timing> result = new TreeMap<>();
            map.forEach((key, timing) -> result.put(key, timing.snapshot()));
            return result;
        }
    }

    /**
     * Nearest rank percentile of sorted values, 0 when there are none.
     */
    static long percentile(long[] sorted, double fraction) {
        if (sorted.length == 0) {
            return 0L;
        }
        int rank = (int) Math.ceil(fraction * sorted.length);
        return sorted[Math.clamp(rank - 1, 0, sorted.length - 1)];
    }

    private static final class Timing {

        private final LongAdder calls = new LongAdder();
        private final LongAdder total = new LongAdder();
        private final AtomicLong max = new AtomicLong();

        void add(long nanos) {
            calls.increment();
            total.add(nanos);
            if (nanos > max.get()) {
                max.accumulateAndGet(nanos, Math::max);
            }
        }

        PerformanceProfile.Timing snapshot() {
            return new PerformanceProfile.Timing(calls.sum(), total.sum(), max.get());
        }
    }
}
