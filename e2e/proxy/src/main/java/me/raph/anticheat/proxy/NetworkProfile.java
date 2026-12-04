package me.raph.anticheat.proxy;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * A network condition the proxy imitates (docs/false-positive-testing.md, section 4.4, the matrix). Every number is
 * one way, for one direction of a connection: the proxy delays both directions independently, so a round trip pays
 * twice the base delay plus two independent jitters.
 *
 * <ul>
 *     <li>{@code baseDelayMillis}: half the target round trip time.</li>
 *     <li>{@code jitterMillis}: each chunk gets an extra delay drawn uniformly in [-jitter, +jitter] (the total never
 *     goes below zero). Jitter never reorders bytes: a chunk is never delivered before the previous one of its
 *     direction.</li>
 *     <li>Spikes: stalls like a bad wifi. They come as a Poisson process with a mean interval of
 *     {@code spikeIntervalMillis} (0 means no spikes), each lasting between {@code spikeMinMillis} and
 *     {@code spikeMaxMillis}. Everything that arrives during a stall is held until its end, then released at once
 *     (plus the usual delay), as a wifi link flushes its buffer after retransmitting.</li>
 * </ul>
 *
 * <p>No packet loss: the proxy speaks TCP, which would only retransmit, and spikes already cover the resulting stall.
 */
public record NetworkProfile(String name, long baseDelayMillis, long jitterMillis, long spikeIntervalMillis,
                             long spikeMinMillis, long spikeMaxMillis) {

    /**
     * A local network: no added delay at all (the proxy only forwards).
     */
    public static final NetworkProfile LAN = new NetworkProfile("lan", 0, 0, 0, 0, 0);

    /**
     * A typical player: about 50 ms round trip (25 ms each way), +-4 ms of jitter each way, no spikes.
     */
    public static final NetworkProfile AVERAGE = new NetworkProfile("average", 25, 4, 0, 0, 0);

    /**
     * A poor connection: about 170 ms round trip (85 ms each way, so 140 to 200 ms with jitter), +-15 ms of jitter
     * each way, and a stall of 200 to 400 ms every 20 s on average in each direction.
     */
    public static final NetworkProfile POOR = new NetworkProfile("poor", 85, 15, 20_000, 200, 400);

    public static final List<NetworkProfile> ALL = List.of(LAN, AVERAGE, POOR);

    public NetworkProfile {
        if (baseDelayMillis < 0 || jitterMillis < 0 || spikeIntervalMillis < 0 || spikeMinMillis < 0
                || spikeMaxMillis < spikeMinMillis) {
            throw new IllegalArgumentException("Invalid network profile " + name);
        }
    }

    public static Optional<NetworkProfile> byName(String name) {
        String key = name.toLowerCase(Locale.ROOT);
        return ALL.stream().filter(profile -> profile.name.equals(key)).findFirst();
    }

    public boolean hasSpikes() {
        return spikeIntervalMillis > 0 && spikeMaxMillis > 0;
    }

    /**
     * The nominal round trip time this profile adds, without jitter or spikes.
     */
    public long roundTripMillis() {
        return 2 * baseDelayMillis;
    }

    @Override
    public String toString() {
        String text = name + " (RTT " + roundTripMillis() + " ms, jitter +-" + jitterMillis + " ms each way";
        if (hasSpikes()) {
            text += ", spikes of " + spikeMinMillis + "-" + spikeMaxMillis + " ms every " + spikeIntervalMillis / 1000.0
                    + " s on average";
        }
        return text + ")";
    }
}
