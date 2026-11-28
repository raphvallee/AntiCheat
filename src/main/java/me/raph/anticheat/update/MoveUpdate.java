package me.raph.anticheat.update;

/**
 * One player movement, as seen by every {@link me.raph.anticheat.check.handler.MovementHandler}.
 *
 * <p>Built once per move by the {@link me.raph.anticheat.data.tracker.MovementTracker}. Everything a
 * movement check needs is in here, so checks never touch Bukkit. If a check needs more input,
 * add it here (and fill it in the tracker) rather than reading Bukkit state from the check.
 *
 * @param from           position before the move
 * @param to             position after the move
 * @param deltaX         {@code to.x - from.x}
 * @param deltaY         {@code to.y - from.y}
 * @param deltaZ         {@code to.z - from.z}
 * @param deltaXZ        horizontal distance of this move
 * @param lastDeltaXZ    horizontal distance of the previous move
 * @param lastDeltaY     vertical distance of the previous move
 * @param onGround       server side ground state at {@code to} (block and hard entity collision under the feet)
 * @param lastOnGround   server side ground state of the previous move
 * @param clientOnGround ground state claimed by the client. Never trust it alone
 * @param airTicks       consecutive moves with {@code onGround == false}, including this one
 * @param groundTicks    consecutive moves with {@code onGround == true}, including this one
 * @param environment    effects and surrounding blocks
 */
public record MoveUpdate(
        Vec3 from,
        Vec3 to,
        double deltaX,
        double deltaY,
        double deltaZ,
        double deltaXZ,
        double lastDeltaXZ,
        double lastDeltaY,
        boolean onGround,
        boolean lastOnGround,
        boolean clientOnGround,
        int airTicks,
        int groundTicks,
        Environment environment
) {

    /**
     * Effects and nearby blocks. The {@code ticksSince*} values count moves since the player was last
     * touching or standing on that kind of block (0 means "right now"), so checks can keep a grace period
     * after leaving it.
     *
     * @param speedLevel            Speed effect level (amplifier + 1), 0 when absent
     * @param jumpBoostLevel        Jump Boost effect level (amplifier + 1), 0 when absent
     * @param ticksSinceLevitation  moves since the Levitation effect was last active
     * @param ticksSinceSlowFalling moves since the Slow Falling effect was last active
     * @param ticksSinceIce         moves since standing on any ice
     * @param ticksSinceSoulSand    moves since standing on soul sand or soul soil
     * @param ticksSinceStep        moves since being next to or on stairs or slabs
     * @param ticksSinceLiquid      moves since touching water, lava or a bubble column
     * @param ticksSinceClimbable   moves since touching a ladder, vine, scaffolding or other climbable block
     * @param ticksSinceWeb         moves since touching cobweb, powder snow, sweet berry bush or honey block
     * @param ticksSinceBounce      moves since being right above a slime block or a bed
     * @param ticksSinceCeiling     moves since the head touched a block above
     */
    public record Environment(
            int speedLevel,
            int jumpBoostLevel,
            int ticksSinceLevitation,
            int ticksSinceSlowFalling,
            int ticksSinceIce,
            int ticksSinceSoulSand,
            int ticksSinceStep,
            int ticksSinceLiquid,
            int ticksSinceClimbable,
            int ticksSinceWeb,
            int ticksSinceBounce,
            int ticksSinceCeiling,
            double movementSpeed
    ) {
    }
}
