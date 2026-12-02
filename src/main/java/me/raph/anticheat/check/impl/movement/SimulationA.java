package me.raph.anticheat.check.impl.movement;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.PredictionHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.update.PredictionUpdate;

import java.util.Locale;

/**
 * Movement the prediction engine could not explain, from Grim's simulation offsets (only runs with the Grim bridge).
 *
 * <p>Same idea as Grim's own Simulation check: every movement tick off by more than {@link #THRESHOLD} adds its
 * offset to an advantage, capped at {@link #MAX_ADVANTAGE_CEILING}; every clean tick decays it a little. The
 * check flags once the player gained {@link #MAX_ADVANTAGE} block of advantage in total, or on a single tick off by
 * {@link #IMMEDIATE_OFFSET}. A legit client with rare rounding errors never gets there, a speed or fly cheat does
 * within seconds.
 *
 * <p>Sets back only when Grim no longer does ({@code framework.grim.cancel-grim-predictions} or
 * {@code cancel-grim-flags} on, see {@link me.raph.anticheat.config.GrimConfig#pluginOwnsSetbacks()}): two plugins
 * setting back the same move fight each other, and with neither setting back the cheater keeps the distance.
 *
 * <p>Reference for {@link PredictionHandler}. Experimental: alerts only, never punishes.
 */
@CheckInfo(name = "Simulation", type = "A", category = CheckCategory.MOVEMENT, experimental = true,
        description = "Movement the prediction engine could not explain")
public final class SimulationA extends Check implements PredictionHandler {

    /**
     * Offset under which a tick counts as clean, in blocks. Grim's default.
     */
    static final double THRESHOLD = 0.001;
    /**
     * Advantage, in blocks, at which the check flags.
     */
    static final double MAX_ADVANTAGE = 1.0;
    /**
     * Highest advantage kept, so a burst of cheating does not take minutes of clean ticks to forget.
     */
    static final double MAX_ADVANTAGE_CEILING = 4.0;
    /**
     * A single tick off by this much flags at once.
     */
    static final double IMMEDIATE_OFFSET = 0.1;
    /**
     * Advantage kept after each clean tick.
     */
    static final double DECAY = 0.999;

    private double advantage;

    public SimulationA(PlayerData data) {
        super(data);
    }

    @Override
    public void handlePrediction(PredictionUpdate update) {
        double offset = update.offset();
        if (offset < THRESHOLD || isExempt()) {
            advantage *= DECAY;
            return;
        }
        advantage = Math.min(MAX_ADVANTAGE_CEILING, advantage + offset);
        if (isDebugging()) {
            debug(String.format(Locale.ROOT, "offset=%.5f advantage=%.4f", offset, advantage));
        }
        if (advantage < MAX_ADVANTAGE && offset < IMMEDIATE_OFFSET) {
            return;
        }
        flag(String.format(Locale.ROOT, "offset=%.5f advantage=%.3f", offset, advantage));
        if (data().config().framework().grim().pluginOwnsSetbacks()) {
            setback(String.format(Locale.ROOT, "offset %.4f", offset));
        }
    }

    /**
     * Accumulated advantage, in blocks.
     */
    double advantage() {
        return advantage;
    }
}
