package me.raph.anticheat.check.impl.movement;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.MovementHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.update.MoveUpdate;

import java.util.Locale;

/**
 * Horizontal speed while walking on the ground.
 *
 * <p>Only moves that start and end on the ground (server side) are checked, so jumps and falls are
 * ignored. The limit is the vanilla sprinting speed, raised for Speed effects and multiplied by generous
 * allowances for situations that legitimately go faster. The buffer means one fast move never flags,
 * only a run of them.
 */
@CheckInfo(name = "Speed", category = CheckCategory.MOVEMENT, description = "Moves faster than possible on the ground")
public final class SpeedA extends Check implements MovementHandler {

    /**
     * Vanilla sprinting speed on a normal block, in blocks per move (5.612 m/s). Walking is 0.2158; the
     * sprint value is always used because the sprint state comes from the client.
     */
    private static final double BASE_SPEED = 0.28634;
    /**
     * Each Speed level adds 20 % movement speed.
     */
    private static final double SPEED_PER_LEVEL = 0.2;

    /**
     * Momentum from a jump is still there during the first ground moves after landing.
     */
    private static final int LANDING_MOVES = 6;
    private static final double LANDING_ALLOWANCE = 1.45;
    /**
     * Ice keeps momentum for a long time and sprint jumping on it goes much faster.
     */
    private static final int ICE_MOVES = 40;
    private static final double ICE_ALLOWANCE = 2.6;
    /**
     * Soul Speed boots make soul sand and soul soil faster, up to about +60 %.
     */
    private static final int SOUL_SAND_MOVES = 20;
    private static final double SOUL_SAND_ALLOWANCE = 1.7;
    /**
     * Running up stairs and slabs is a series of tiny jumps, each with the jump boost.
     */
    private static final int STEP_MOVES = 10;
    private static final double STEP_ALLOWANCE = 1.5;
    /**
     * Jumping under a low ceiling ("head hitters") repeats the jump boost every few moves.
     */
    private static final int CEILING_MOVES = 10;
    private static final double CEILING_ALLOWANCE = 1.5;

    private static final double BUFFER_DECAY = 0.1;

    public SpeedA(PlayerData data) {
        super(data);
    }

    private static double limit(MoveUpdate update) {
        MoveUpdate.Environment env = update.environment();
        double limit = BASE_SPEED * (1.0 + SPEED_PER_LEVEL * env.speedLevel());
        if (update.groundTicks() <= LANDING_MOVES) {
            limit *= LANDING_ALLOWANCE;
        }
        if (env.ticksSinceIce() <= ICE_MOVES) {
            limit *= ICE_ALLOWANCE;
        }
        if (env.ticksSinceSoulSand() <= SOUL_SAND_MOVES) {
            limit *= SOUL_SAND_ALLOWANCE;
        }
        if (env.ticksSinceStep() <= STEP_MOVES) {
            limit *= STEP_ALLOWANCE;
        }
        if (env.ticksSinceCeiling() <= CEILING_MOVES) {
            limit *= CEILING_ALLOWANCE;
        }
        return limit;
    }

    @Override
    public void handleMove(MoveUpdate update) {
        if (isExempt() || !update.onGround() || !update.lastOnGround()) {
            return;
        }
        double limit = limit(update);
        double speed = update.deltaXZ();

        if (isDebugging()) {
            debug(String.format(Locale.ROOT, "speed=%.4f limit=%.4f groundTicks=%d buffer=%.2f",
                    speed, limit, update.groundTicks(), buffer()));
        }

        if (speed > limit) {
            if (increaseBuffer(1.0)) {
                flag(String.format(Locale.ROOT, "speed=%.6f limit=%.6f", speed, limit));
            }
        } else {
            decreaseBuffer(BUFFER_DECAY);
        }
    }
}
