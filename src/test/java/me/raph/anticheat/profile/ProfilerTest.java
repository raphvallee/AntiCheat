package me.raph.anticheat.profile;

import me.raph.anticheat.api.PerformanceProfile;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProfilerTest {

    @Test
    void measuresNothingUntilStarted() {
        Profiler profiler = new Profiler();
        long begin = profiler.begin();
        profiler.end(Profiler.DRAIN, begin);
        profiler.endCheck("SpeedA", begin);
        profiler.inputs(5);
        profiler.serverTick(begin, profiler.begin(), 1);
        assertNull(profiler.snapshot());

        profiler.start();
        PerformanceProfile profile = profiler.snapshot();
        assertNotNull(profile);
        assertTrue(profile.sections().isEmpty());
        assertTrue(profile.checks().isEmpty());
        assertEquals(0L, profile.inputs());
        assertEquals(0L, profile.ticks().count());
    }

    @Test
    void timesSectionsChecksAndTicks() {
        Profiler profiler = new Profiler();
        profiler.start();
        for (int i = 0; i < 3; i++) {
            long begin = profiler.begin();
            long check = profiler.begin();
            profiler.endCheck("SpeedA", check);
            long drained = profiler.end(Profiler.DRAIN, begin);
            profiler.serverTick(begin, profiler.end(Profiler.TICK, drained), 2);
        }
        profiler.inputs(7);
        profiler.inputs(3);

        PerformanceProfile profile = profiler.snapshot();
        assertNotNull(profile);
        assertEquals(10L, profile.inputs());
        assertEquals(3L, profile.checks().get("SpeedA").calls());
        assertEquals(3L, profile.sections().get(Profiler.DRAIN).calls());
        assertEquals(3L, profile.sections().get(Profiler.TICK).calls());
        PerformanceProfile.Ticks ticks = profile.ticks();
        assertEquals(3L, ticks.count());
        assertEquals(6L, ticks.playerTicks());
        assertTrue(ticks.perPlayerNanos() <= ticks.meanNanos());
        assertTrue(ticks.p50Nanos() <= ticks.p99Nanos() && ticks.p99Nanos() <= ticks.maxNanos());
        PerformanceProfile.Timing drain = profile.sections().get(Profiler.DRAIN);
        assertTrue(drain.maxNanos() <= drain.totalNanos());
        assertTrue(profile.checkNanos() <= drain.totalNanos());
    }

    @Test
    void startDropsWhatWasMeasuredBefore() {
        Profiler profiler = new Profiler();
        profiler.start();
        profiler.endCheck("SpeedA", profiler.begin());
        profiler.start();
        PerformanceProfile profile = profiler.snapshot();
        assertNotNull(profile);
        assertFalse(profile.checks().containsKey("SpeedA"));
    }

    @Test
    void noneNeverStarts() {
        assertThrows(UnsupportedOperationException.class, Profiler.NONE::start);
        assertFalse(Profiler.NONE.isRunning());
    }

    @Test
    void percentilesAreNearestRank() {
        long[] sorted = new long[100];
        for (int i = 0; i < sorted.length; i++) {
            sorted[i] = i + 1;
        }
        assertEquals(50L, Profiler.percentile(sorted, 0.50));
        assertEquals(99L, Profiler.percentile(sorted, 0.99));
        assertEquals(100L, Profiler.percentile(sorted, 0.999));
        assertEquals(7L, Profiler.percentile(new long[]{7L}, 0.5));
        assertEquals(0L, Profiler.percentile(new long[0], 0.5));
    }
}
