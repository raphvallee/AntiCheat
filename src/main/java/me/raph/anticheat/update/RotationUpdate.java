package me.raph.anticheat.update;

/**
 * One rotation change reported by the client, as seen by every
 * {@link me.raph.anticheat.check.handler.RotationHandler}.
 *
 * <p>Yaw is not wrapped: the client sends it unbounded, so a full turn shows as a delta of 360, which is itself
 * something aim checks look at.
 *
 * @param yaw                new yaw
 * @param pitch              new pitch
 * @param deltaYaw           yaw change since the previous rotation
 * @param deltaPitch         pitch change since the previous rotation
 * @param lastDeltaYaw       yaw change of the previous rotation
 * @param lastDeltaPitch     pitch change of the previous rotation
 * @param sensitivityDivisor estimated smallest pitch step of the player's mouse (the "GCD"), 0 until enough
 *                           rotations were seen. Every legit pitch change is close to a multiple of it
 * @param afterTeleport      whether this is the first rotation after a teleport (deltas are then meaningless)
 */
public record RotationUpdate(
        float yaw,
        float pitch,
        float deltaYaw,
        float deltaPitch,
        float lastDeltaYaw,
        float lastDeltaPitch,
        double sensitivityDivisor,
        boolean afterTeleport
) {

    public float absDeltaYaw() {
        return Math.abs(deltaYaw);
    }

    public float absDeltaPitch() {
        return Math.abs(deltaPitch);
    }

    /**
     * Yaw change wrapped to -180..180, the actual turn the player made.
     */
    public float wrappedDeltaYaw() {
        float wrapped = deltaYaw % 360f;
        if (wrapped >= 180f) {
            wrapped -= 360f;
        } else if (wrapped < -180f) {
            wrapped += 360f;
        }
        return wrapped;
    }
}
