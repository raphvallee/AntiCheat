package me.raph.anticheat.check.handler;

import me.raph.anticheat.update.VelocityUpdate;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to be told when the client certainly applied a velocity
 * (knockback, explosion). The base of anti knockback checks.
 */
public interface VelocityHandler {

    void handleVelocity(VelocityUpdate update);
}
