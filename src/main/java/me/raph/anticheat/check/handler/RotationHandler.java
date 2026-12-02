package me.raph.anticheat.check.handler;

import me.raph.anticheat.update.RotationUpdate;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to receive every rotation change, with deltas and the
 * estimated mouse sensitivity. The base of aim checks.
 */
public interface RotationHandler {

    void handleRotation(RotationUpdate update);
}
