package me.raph.anticheat.check.handler;

import me.raph.anticheat.update.PredictionUpdate;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to receive the result of a movement simulation for every
 * movement tick: how far the movement the client sent is from any movement the simulation found possible.
 *
 * <p>Only called while a prediction engine is installed (Grim, through the optional bridge). Read
 * {@code data().hasPrediction()} to fall back to delta based logic when there is none.
 */
public interface PredictionHandler {

    void handlePrediction(PredictionUpdate update);
}
