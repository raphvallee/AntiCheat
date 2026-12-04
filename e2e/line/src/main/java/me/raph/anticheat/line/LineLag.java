package me.raph.anticheat.line;

import java.util.Locale;
import java.util.Random;

/**
 * Server lag the stage injects into a Line run (section 4.4, phase 6): it stalls the main thread, so ticks come late
 * and in bursts, the client's packets queue up, and the server answers late. A vanilla client must still pass
 * everything. Seeded: the same seed stalls at the same ticks.
 */
public final class LineLag {

    /**
     * How the server lags.
     */
    public enum Profile {
        /**
         * No lag.
         */
        NONE,
        /**
         * Lag spikes, like a slow autosave or a GC pause: every 4 to 8 seconds the server stalls 250 to 750 ms.
         */
        SPIKES,
        /**
         * A slow server: every tick takes 60 ms (about 16 TPS), with a 150 ms hiccup now and then.
         */
        LOW_TPS,
        /**
         * Rare long freezes: every 20 to 40 seconds the server stalls 2 to 3 seconds.
         */
        FREEZES;

        public String id() {
            return name().toLowerCase(Locale.ROOT).replace('_', '-');
        }

        /**
         * The profile of an id such as {@code low-tps}.
         *
         * @throws IllegalArgumentException for an unknown id
         */
        public static Profile of(String id) {
            return valueOf(id.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        }
    }

    public static final int TICKS_PER_SECOND = 20;
    public static final long LOW_TPS_TICK_MS = 60L;
    public static final long LOW_TPS_HICCUP_MS = 150L;
    /**
     * One tick in this many has a hiccup on a low TPS server.
     */
    public static final int LOW_TPS_HICCUP_ONE_IN = 200;

    private final Profile profile;
    private final long seed;
    private final Random random;
    private int countdown;
    private int stalls;
    private long stalledMillis;

    public LineLag(Profile profile, long seed) {
        this.profile = profile;
        this.seed = seed;
        this.random = new Random(seed);
        this.countdown = next();
    }

    public Profile profile() {
        return profile;
    }

    public long seed() {
        return seed;
    }

    /**
     * Server stalls so far.
     */
    public int stalls() {
        return stalls;
    }

    public long stalledMillis() {
        return stalledMillis;
    }

    /**
     * Ticks to the next stall.
     */
    private int next() {
        return switch (profile) {
            case NONE -> Integer.MAX_VALUE;
            case SPIKES -> between(4 * TICKS_PER_SECOND, 8 * TICKS_PER_SECOND);
            case LOW_TPS -> 1;
            case FREEZES -> between(20 * TICKS_PER_SECOND, 40 * TICKS_PER_SECOND);
        };
    }

    private int between(int from, int to) {
        return from + random.nextInt(to - from + 1);
    }

    /**
     * How long this tick stalls, in ms (0 for none). Called once per server tick.
     */
    public long tick() {
        if (profile == Profile.NONE || --countdown > 0) {
            return 0L;
        }
        countdown = next();
        long millis = switch (profile) {
            case NONE -> 0L;
            case SPIKES -> between(250, 750);
            case LOW_TPS -> random.nextInt(LOW_TPS_HICCUP_ONE_IN) == 0 ? LOW_TPS_HICCUP_MS : LOW_TPS_TICK_MS;
            case FREEZES -> between(2000, 3000);
        };
        stalls++;
        stalledMillis += millis;
        return millis;
    }
}
