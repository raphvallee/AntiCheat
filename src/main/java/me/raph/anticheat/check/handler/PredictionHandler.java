package me.raph.anticheat.check.handler;

import me.raph.anticheat.update.PredictionUpdate;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to receive every move a movement simulation checked: what
 * the client sent, the closest movement the simulation found possible, and the state it simulated with.
 *
 * <p>Only called while the supported Grim release is installed (the Grim bridge). Read
 * {@code data().hasPrediction()} to fall back to delta based logic when there is none. Build checks Grim does not
 * have: never flag what Grim's own Simulation check already catches.
 */
public interface PredictionHandler {

    void handlePrediction(PredictionUpdate update);
}
