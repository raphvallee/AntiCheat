package me.raph.anticheat.line;

/**
 * One step of a segment program. Triggered by position (the player's x relative to the segment start), never by
 * time, so it does the same thing at any frame rate or ping; a few clicks that need the previous one to land (placing
 * then boarding a boat) wait a number of ticks instead.
 *
 * @param dx    fires once the player's x reaches the segment start plus this, ignored when {@code ticks >= 0}
 * @param ticks fires this many client ticks after the segment started, or -1
 * @param kind  what to do
 * @param key   the key, ignored by {@link Kind#CANARY}
 */
public record Action(double dx, int ticks, Kind kind, Key key) {

    public enum Kind {
        /**
         * Press and keep pressed.
         */
        HOLD,
        RELEASE,
        /**
         * Press for one client tick.
         */
        TAP,
        /**
         * Press for one client tick, on the last tick before the player reaches {@code dx} (judged from its speed
         * over the last tick): a jump off an edge at the last moment, as a long jump needs.
         */
        EDGE,
        /**
         * The canary path: the agent sends a rotation no vanilla client can send (pitch 95), which
         * {@code BadPacketsA} must flag.
         */
        CANARY
    }

    public static Action hold(double dx, Key key) {
        return new Action(dx, -1, Kind.HOLD, key);
    }

    public static Action release(double dx, Key key) {
        return new Action(dx, -1, Kind.RELEASE, key);
    }

    public static Action tap(double dx, Key key) {
        return new Action(dx, -1, Kind.TAP, key);
    }

    /**
     * Taps on the last tick before reaching {@code dx}.
     */
    public static Action edge(double dx, Key key) {
        return new Action(dx, -1, Kind.EDGE, key);
    }

    public static Action holdAfter(int ticks, Key key) {
        return new Action(0.0, ticks, Kind.HOLD, key);
    }

    public static Action tapAfter(int ticks, Key key) {
        return new Action(0.0, ticks, Kind.TAP, key);
    }

    public static Action canary(double dx) {
        return new Action(dx, -1, Kind.CANARY, Key.FORWARD);
    }

    /**
     * Whether it fires by tick count rather than by position.
     */
    public boolean timed() {
        return ticks >= 0;
    }
}
