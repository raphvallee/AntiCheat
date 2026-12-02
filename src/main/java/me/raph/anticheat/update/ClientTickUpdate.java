package me.raph.anticheat.update;

/**
 * One client tick, closed by the client's tick end packet. Seen by every
 * {@link me.raph.anticheat.check.handler.ClientTickHandler}.
 *
 * <p>A vanilla client sends exactly one per tick (every 50 ms at normal game speed), unlike movement packets which
 * it skips while standing still. That makes it the reference for timer checks.
 *
 * @param clientTick       number of client ticks since join, this one included
 * @param nanoTime         {@link System#nanoTime()} when the packet arrived
 * @param deltaNanos       time since the previous tick end packet, -1 for the first one
 * @param movementPackets  movement packets received during this tick (0 or 1 for a vanilla client)
 * @param sentPosition     whether one of them carried a position
 * @param sentRotation     whether one of them carried a rotation
 */
public record ClientTickUpdate(
        long clientTick,
        long nanoTime,
        long deltaNanos,
        int movementPackets,
        boolean sentPosition,
        boolean sentRotation
) {

    public double deltaMillis() {
        return deltaNanos / 1_000_000.0;
    }
}
