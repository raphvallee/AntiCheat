package me.raph.anticheat.proxy;

import java.util.SplittableRandom;
import java.util.concurrent.TimeUnit;

/**
 * When each chunk of one direction of a connection is delivered: its arrival plus the profile's base delay, its own
 * jitter and the rest of a spike it arrived in, but never before the chunk before it, so bytes are never reordered:
 * {@code delivery = max(previous delivery, arrival + delay)}.
 *
 * <p>Deterministic: the same profile, random generator state and arrival times give the same deliveries. Not thread
 * safe; one direction has one reader thread.
 */
public final class DeliveryScheduler {

    private final NetworkProfile profile;
    private final SplittableRandom random;
    private final long base;
    private final long jitter;
    private long lastDelivery = Long.MIN_VALUE;
    private long spikeStart;
    private long spikeEnd;

    /**
     * @param startNanos when the direction opened, on the same clock as the arrivals (spikes are drawn from there)
     */
    public DeliveryScheduler(NetworkProfile profile, SplittableRandom random, long startNanos) {
        this.profile = profile;
        this.random = random;
        this.base = TimeUnit.MILLISECONDS.toNanos(profile.baseDelayMillis());
        this.jitter = TimeUnit.MILLISECONDS.toNanos(profile.jitterMillis());
        this.spikeEnd = startNanos;
        this.spikeStart = startNanos;
        if (profile.hasSpikes()) {
            nextSpike();
        }
    }

    /**
     * The delivery time of a chunk that arrived at {@code arrivalNanos}, never before the previous delivery.
     */
    public long delivery(long arrivalNanos) {
        long delay = base;
        if (jitter > 0) {
            delay += random.nextLong(-jitter, jitter + 1);
        }
        delay = Math.max(0, delay);
        if (profile.hasSpikes()) {
            while (arrivalNanos >= spikeEnd) {
                nextSpike();
            }
            if (arrivalNanos >= spikeStart) {
                delay += spikeEnd - arrivalNanos;
            }
        }
        long delivery = arrivalNanos + delay;
        if (lastDelivery != Long.MIN_VALUE && delivery < lastDelivery) {
            delivery = lastDelivery;
        }
        lastDelivery = delivery;
        return delivery;
    }

    /**
     * Draws the next stall after the current one: an exponential gap (a Poisson process), then a uniform length.
     */
    private void nextSpike() {
        double meanGap = TimeUnit.MILLISECONDS.toNanos(profile.spikeIntervalMillis());
        long gap = (long) (-meanGap * Math.log(1.0 - random.nextDouble()));
        long length = TimeUnit.MILLISECONDS.toNanos(
                random.nextLong(profile.spikeMinMillis(), profile.spikeMaxMillis() + 1));
        spikeStart = spikeEnd + gap;
        spikeEnd = spikeStart + length;
    }
}
