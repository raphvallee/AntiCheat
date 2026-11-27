package me.raph.anticheat.check.impl.movement;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.MovementHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.update.MoveUpdate;

import java.util.Locale;

/**
 * Vertical movement in the air that does not follow gravity.
 *
 * <p>After more than {@value #MIN_AIR_TICKS} moves in the air, vanilla vertical speed follows
 * {@code nextDeltaY = (lastDeltaY - 0.08) * 0.98} exactly. This check flags when the actual move is far
 * from that prediction, or when the player keeps hovering or rising without slowing down. Anything that
 * changes vertical physics (liquids, ladders, cobwebs, effects, slime, ceilings) is skipped, and the
 * buffer needs several bad moves in a row.
 */
@CheckInfo(name = "Fly", category = CheckCategory.MOVEMENT, description = "Moves in the air against gravity")
public final class FlyA extends Check implements MovementHandler {

    private static final int MIN_AIR_TICKS = 10;
    private static final double GRAVITY = 0.08;
    private static final double DRAG = 0.98;
    /**
     * Vanilla zeroes tiny motion.
     */
    private static final double MIN_MOTION = 0.003;
    private static final double GRAVITY_TOLERANCE = 0.05;

    /**
     * Moves in a row hovering or rising without slowing down before it counts as a failure.
     */
    private static final int HOVER_MOVES = 5;
    /**
     * A legit rise slows by about 0.08 per move; slowing by less than this counts as hovering.
     */
    private static final double HOVER_DECELERATION = 0.04;

    /**
     * Moves after leaving a liquid, climbable or cobweb, or after Slow Falling, before checking again.
     */
    private static final int BLOCK_GRACE = 10;
    /**
     * Levitation leaves upward motion behind for a while.
     */
    private static final int LEVITATION_GRACE = 20;
    /**
     * Hitting a ceiling cuts the vertical motion.
     */
    private static final int CEILING_GRACE = 2;

    private static final double BUFFER_DECAY = 0.25;

    private int hoverMoves;

    public FlyA(PlayerData data) {
        super(data);
    }

    /**
     * Anything around the player that legitimately changes vertical movement.
     */
    private static boolean hasOtherPhysics(MoveUpdate update) {
        MoveUpdate.Environment env = update.environment();
        return env.ticksSinceLiquid() <= BLOCK_GRACE
                || env.ticksSinceClimbable() <= BLOCK_GRACE
                || env.ticksSinceWeb() <= BLOCK_GRACE
                || env.ticksSinceSlowFalling() <= BLOCK_GRACE
                || env.ticksSinceLevitation() <= LEVITATION_GRACE
                || env.ticksSinceCeiling() <= CEILING_GRACE
                // Bounced off a slime block or bed at the start of this air time.
                || env.ticksSinceBounce() <= update.airTicks() + 1;
    }

    @Override
    public void handleMove(MoveUpdate update) {
        if (isExempt() || update.onGround() || update.airTicks() <= MIN_AIR_TICKS || hasOtherPhysics(update)) {
            hoverMoves = 0;
            decreaseBuffer(BUFFER_DECAY);
            return;
        }

        double predicted = (update.lastDeltaY() - GRAVITY) * DRAG;
        if (Math.abs(predicted) < MIN_MOTION) {
            predicted = 0.0;
        }
        double offset = update.deltaY() - predicted;
        boolean gravityFail = Math.abs(offset) > GRAVITY_TOLERANCE;

        boolean hovering = update.deltaY() >= 0.0 && update.deltaY() > update.lastDeltaY() - HOVER_DECELERATION;
        hoverMoves = hovering ? hoverMoves + 1 : 0;
        boolean hoverFail = hoverMoves >= HOVER_MOVES;

        if (isDebugging()) {
            debug(String.format(Locale.ROOT, "dy=%.4f predicted=%.4f offset=%.4f air=%d hover=%d buffer=%.2f",
                    update.deltaY(), predicted, offset, update.airTicks(), hoverMoves, buffer()));
        }

        if (gravityFail || hoverFail) {
            if (increaseBuffer(1.0)) {
                flag(String.format(Locale.ROOT, "dy=%.3f predicted=%.3f air=%d hover=%d",
                        update.deltaY(), predicted, update.airTicks(), hoverMoves));
            }
        } else {
            decreaseBuffer(BUFFER_DECAY);
        }
    }
}
