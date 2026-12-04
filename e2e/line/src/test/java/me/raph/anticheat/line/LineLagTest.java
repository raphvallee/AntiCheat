package me.raph.anticheat.line;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class LineLagTest {

    private static List<Long> stalls(LineLag lag, int ticks) {
        List<Long> stalls = new ArrayList<>();
        for (int i = 0; i < ticks; i++) {
            long millis = lag.tick();
            if (millis > 0) {
                stalls.add(millis);
            }
        }
        return stalls;
    }

    @Test
    void noLagNeverStalls() {
        LineLag lag = new LineLag(LineLag.Profile.NONE, 1L);
        assertTrue(stalls(lag, 10_000).isEmpty());
        assertEquals(0, lag.stalls());
    }

    @Test
    void spikesStallEveryFourToEightSecondsForAQuarterToThreeQuartersOfASecond() {
        LineLag lag = new LineLag(LineLag.Profile.SPIKES, 7L);
        int ticks = 20 * 600;
        List<Long> stalls = stalls(lag, ticks);

        assertTrue(stalls.size() >= ticks / 160 && stalls.size() <= ticks / 80, "stalls: " + stalls.size());
        assertTrue(stalls.stream().allMatch(ms -> ms >= 250 && ms <= 750));
        assertEquals(stalls.size(), lag.stalls());
        assertEquals(stalls.stream().mapToLong(Long::longValue).sum(), lag.stalledMillis());
    }

    @Test
    void lowTpsStallsEveryTick() {
        List<Long> stalls = stalls(new LineLag(LineLag.Profile.LOW_TPS, 3L), 2000);

        assertEquals(2000, stalls.size());
        assertTrue(stalls.stream().allMatch(ms -> ms == LineLag.LOW_TPS_TICK_MS || ms == LineLag.LOW_TPS_HICCUP_MS));
    }

    @Test
    void freezesAreRareAndLong() {
        List<Long> stalls = stalls(new LineLag(LineLag.Profile.FREEZES, 5L), 20 * 600);

        assertTrue(stalls.size() >= 15 && stalls.size() <= 30, "stalls: " + stalls.size());
        assertTrue(stalls.stream().allMatch(ms -> ms >= 2000 && ms <= 3000));
    }

    @Test
    void theSameSeedStallsAtTheSameTicks() {
        LineLag one = new LineLag(LineLag.Profile.SPIKES, 42L);
        LineLag two = new LineLag(LineLag.Profile.SPIKES, 42L);
        for (int i = 0; i < 5000; i++) {
            assertEquals(one.tick(), two.tick(), "tick " + i);
        }
    }

    @Test
    void profilesReadTheirIds() {
        assertEquals(LineLag.Profile.LOW_TPS, LineLag.Profile.of("low-tps"));
        assertEquals("low-tps", LineLag.Profile.LOW_TPS.id());
        assertThrows(IllegalArgumentException.class, () -> LineLag.Profile.of("dialup"));
    }
}
