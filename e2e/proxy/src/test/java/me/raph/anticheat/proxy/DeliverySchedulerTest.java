package me.raph.anticheat.proxy;

import org.junit.jupiter.api.Test;

import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class DeliverySchedulerTest {

    private static final long MS = TimeUnit.MILLISECONDS.toNanos(1);

    @Test
    void jitterNeverReordersADirection() {
        for (NetworkProfile profile : NetworkProfile.ALL) {
            DeliveryScheduler scheduler = new DeliveryScheduler(profile, new SplittableRandom(7), 0);
            SplittableRandom arrivals = new SplittableRandom(11);
            long arrival = 0;
            long previous = Long.MIN_VALUE;
            for (int i = 0; i < 200_000; i++) {
                // Bursts (several chunks in the same millisecond) and pauses.
                arrival += arrivals.nextInt(4) == 0 ? arrivals.nextLong(0, 50 * MS) : arrivals.nextLong(0, MS / 10);
                long delivery = scheduler.delivery(arrival);
                assertTrue(delivery >= previous, profile.name() + ": chunk " + i + " delivered before the previous");
                assertTrue(delivery >= arrival, profile.name() + ": chunk " + i + " delivered before it arrived");
                previous = delivery;
            }
        }
    }

    @Test
    void lanAddsNothing() {
        DeliveryScheduler scheduler = new DeliveryScheduler(NetworkProfile.LAN, new SplittableRandom(1), 0);
        for (long arrival = 0; arrival < 1_000 * MS; arrival += 3 * MS) {
            assertEquals(arrival, scheduler.delivery(arrival));
        }
    }

    @Test
    void theProfileNumbers() {
        assertEquals(0, NetworkProfile.LAN.roundTripMillis());
        assertEquals(50, NetworkProfile.AVERAGE.roundTripMillis());
        assertTrue(NetworkProfile.AVERAGE.jitterMillis() <= 5);
        assertFalse(NetworkProfile.AVERAGE.hasSpikes());

        NetworkProfile poor = NetworkProfile.POOR;
        long low = poor.roundTripMillis() - 2 * poor.jitterMillis();
        long high = poor.roundTripMillis() + 2 * poor.jitterMillis();
        assertTrue(low >= 140 && high <= 200, "poor round trip from " + low + " to " + high + " ms");
        assertTrue(poor.hasSpikes());
        assertTrue(poor.spikeMinMillis() >= 200 && poor.spikeMaxMillis() <= 400);

        assertEquals(NetworkProfile.POOR, NetworkProfile.byName("Poor").orElseThrow());
        assertTrue(NetworkProfile.byName("dialup").isEmpty());
    }

    @Test
    void averageDelayStaysNearHalfTheRoundTrip() {
        DeliveryScheduler scheduler = new DeliveryScheduler(NetworkProfile.AVERAGE, new SplittableRandom(3), 0);
        long total = 0;
        int count = 10_000;
        for (int i = 0; i < count; i++) {
            // Spaced out so ordering never holds a chunk back.
            long arrival = i * 100 * MS;
            long delay = scheduler.delivery(arrival) - arrival;
            assertTrue(delay >= 21 * MS && delay <= 29 * MS, "delay " + delay / MS + " ms");
            total += delay;
        }
        assertEquals(25.0, total / (double) count / MS, 0.5);
    }

    @Test
    void poorHasSpikesAtTheRightRate() {
        DeliveryScheduler scheduler = new DeliveryScheduler(NetworkProfile.POOR, new SplittableRandom(5), 0);
        long hour = TimeUnit.HOURS.toNanos(1);
        int spiked = 0;
        int runs = 0;
        boolean inSpike = false;
        long worst = 0;
        // A chunk every 50 ms (a client's ticks): count the stalls it runs into.
        for (long arrival = 0; arrival < hour; arrival += 50 * MS) {
            long delay = scheduler.delivery(arrival) - arrival;
            worst = Math.max(worst, delay);
            boolean spike = delay > (NetworkProfile.POOR.baseDelayMillis() + NetworkProfile.POOR.jitterMillis()) * MS;
            if (spike) {
                spiked++;
                if (!inSpike) {
                    runs++;
                }
            }
            inSpike = spike;
        }
        // 3600 s / 20 s = 180 stalls expected.
        assertTrue(runs > 130 && runs < 230, runs + " stalls in an hour");
        assertTrue(spiked > runs, "stalls should hold several chunks");
        assertTrue(worst <= (100 + 400) * MS, "worst delay " + worst / MS + " ms");
        assertTrue(worst >= (85 + 150) * MS, "worst delay " + worst / MS + " ms");
    }

    @Test
    void theSameSeedGivesTheSameDeliveries() {
        long[] first = run(42);
        long[] second = run(42);
        long[] other = run(43);
        assertArrayEquals(first, second);
        assertFalse(java.util.Arrays.equals(first, other));
    }

    private static long[] run(long seed) {
        DeliveryScheduler scheduler = new DeliveryScheduler(NetworkProfile.POOR, new SplittableRandom(seed), 0);
        long[] deliveries = new long[5_000];
        for (int i = 0; i < deliveries.length; i++) {
            deliveries[i] = scheduler.delivery(i * 37 * MS);
        }
        return deliveries;
    }
}
