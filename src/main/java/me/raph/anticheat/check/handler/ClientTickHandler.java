package me.raph.anticheat.check.handler;

import me.raph.anticheat.update.ClientTickUpdate;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to be called at the end of every client tick (the client's
 * tick end packet). The base of timer checks and of anything counted per client tick.
 */
public interface ClientTickHandler {

    void handleClientTick(ClientTickUpdate update);
}
