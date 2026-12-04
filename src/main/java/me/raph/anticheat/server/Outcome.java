package me.raph.anticheat.server;

import java.util.Locale;

/**
 * What the anticheat held against a player at one point: the live outcome a recording keeps, and what a replay
 * must reproduce.
 *
 * @param kind    what happened
 * @param checkId the check involved, empty when none
 * @param value   VL for a flag, buffer for a near miss, 0 otherwise
 * @param detail  debug text, setback reason, kick reason or error
 * @param millis  when, epoch millis (the frozen step time)
 */
public record Outcome(Kind kind, String checkId, double value, String detail, long millis) {

    public enum Kind {
        /**
         * A check flagged: the VL went up.
         */
        FLAG(true),
        /**
         * A check would have flagged, but the player was exempt.
         */
        SUPPRESSED(false),
        /**
         * A check's buffer reached {@link #NEAR_MISS_RATIO} of its max without flagging.
         */
        NEAR_MISS(true),
        /**
         * The player was teleported back.
         */
        SETBACK(true),
        /**
         * A check threw and was turned off for this player.
         */
        CHECK_FAILURE(true),
        /**
         * The anticheat kicked the player (punishment, transaction timeout, packet limit).
         */
        KICK(true);

        private final boolean trigger;

        Kind(boolean trigger) {
            this.trigger = trigger;
        }

        /**
         * Whether this outcome makes a recording worth keeping. Near misses only count with
         * {@code capture.keep-on: flags-and-near-misses}.
         */
        public boolean isTrigger() {
            return trigger;
        }
    }

    /**
     * Share of a check's max buffer from which a buffer counts as a near miss.
     */
    public static final double NEAR_MISS_RATIO = 0.75;

    /**
     * Kind and check, to count outcomes in a header: {@code FLAG SpeedA}, {@code SETBACK}.
     */
    public String summaryKey() {
        return checkId.isEmpty() ? kind.name() : kind.name() + " " + checkId;
    }

    /**
     * The part a replay must reproduce: everything but the time and debug text, which may legitimately differ in
     * formatting.
     */
    public String signature() {
        return switch (kind) {
            case FLAG -> String.format(Locale.ROOT, "FLAG %s vl=%.2f", checkId, value);
            case NEAR_MISS -> String.format(Locale.ROOT, "NEAR_MISS %s", checkId);
            case SUPPRESSED -> "SUPPRESSED " + checkId;
            case SETBACK -> "SETBACK " + detail;
            case CHECK_FAILURE -> "CHECK_FAILURE " + checkId;
            case KICK -> "KICK";
        };
    }
}
