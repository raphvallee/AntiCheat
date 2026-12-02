package me.raph.anticheat.data.tracker;

import me.raph.anticheat.update.ClientTickUpdate;

/**
 * Counts what happens during each client tick (between two tick end packets) and builds the
 * {@link ClientTickUpdate}. Main thread only.
 */
public final class ClientTickTracker {

    private long ticks;
    private long lastNanos = -1L;
    private int movementPackets;
    private boolean sentPosition;
    private boolean sentRotation;

    /**
     * A movement packet arrived during the current client tick.
     */
    public void onFlying(boolean hasPosition, boolean hasRotation) {
        movementPackets++;
        sentPosition |= hasPosition;
        sentRotation |= hasRotation;
    }

    /**
     * The client ended its tick. Starts counting the next one.
     */
    public ClientTickUpdate onTickEnd(long nanoTime) {
        ticks++;
        ClientTickUpdate update = new ClientTickUpdate(ticks, nanoTime, lastNanos < 0L ? -1L : nanoTime - lastNanos,
                movementPackets, sentPosition, sentRotation);
        lastNanos = nanoTime;
        movementPackets = 0;
        sentPosition = false;
        sentRotation = false;
        return update;
    }

    /**
     * Client ticks since join.
     */
    public long ticks() {
        return ticks;
    }

    /**
     * Movement packets received since the last tick end.
     */
    public int movementPacketsThisTick() {
        return movementPackets;
    }
}
