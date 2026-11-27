package me.raph.anticheat.check.handler;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to be called once per server tick.
 * Useful for timers and for detecting things that did <em>not</em> happen (missing packets, etc.).
 */
public interface TickHandler {

    /**
     * Called once per server tick for this player, on the main thread.
     */
    void handleTick();
}
