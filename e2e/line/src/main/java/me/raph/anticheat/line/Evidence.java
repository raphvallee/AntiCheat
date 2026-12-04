package me.raph.anticheat.line;

/**
 * What proves a segment really happened. Without it the verdict is {@code INVALID}, whatever the anticheat did: a
 * segment that did not exercise what it is for proves nothing.
 */
public enum Evidence {
    /**
     * Reaching the next pad in time is enough.
     */
    NONE,
    /**
     * Rose at least {@code amount} blocks above the start.
     */
    CLIMB,
    /**
     * Fell at least {@code amount} blocks below the start.
     */
    FALL,
    /**
     * Never fell more than {@code amount} blocks below the start (a jump that was made).
     */
    NO_FALL,
    /**
     * The server pushed the player (a velocity).
     */
    VELOCITY,
    /**
     * Pushed at least {@code amount} blocks sideways, off the lane's center line (a piston, a blast).
     */
    SHOVE,
    /**
     * The server teleported the player in the segment.
     */
    TELEPORT,
    /**
     * Started gliding.
     */
    GLIDE,
    /**
     * Rode a vehicle.
     */
    VEHICLE,
    /**
     * The canary check flagged.
     */
    CANARY
}
