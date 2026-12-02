package me.raph.anticheat.update;

/**
 * The client just applied a velocity the server sent (knockback or explosion), as confirmed by a transaction.
 * Seen by every {@link me.raph.anticheat.check.handler.VelocityHandler}. The next movement of the client must
 * reflect it, which is what anti knockback checks verify.
 *
 * @param velocity  the velocity, in blocks per tick
 * @param explosion whether it comes from an explosion (added to the current motion) rather than set as the motion
 */
public record VelocityUpdate(Vec3 velocity, boolean explosion) {
}
