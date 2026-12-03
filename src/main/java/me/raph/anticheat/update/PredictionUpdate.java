package me.raph.anticheat.update;

import java.util.Set;

/**
 * One move checked by a movement simulation (prediction engine): what the client did, what the engine found the
 * closest possible movement to be, and the state it simulated with. Seen by every
 * {@link me.raph.anticheat.check.handler.PredictionHandler}.
 *
 * <p>The framework has no prediction engine of its own: these come from Grim's engine, read through the Grim bridge
 * only while the supported Grim release is installed ({@link me.raph.anticheat.data.PlayerData#hasPrediction()}).
 * Grim still flags and sets back by itself: these are for checks Grim does not have, never to flag what Grim's own
 * Simulation check already catches.
 *
 * <p>One update per movement packet Grim simulated. None for a tick without one, nor while Grim does not simulate
 * the player (dead, spectator, flying with abilities, a mob it cannot predict, Grim's exempt permission). Ordering
 * against the {@link MoveUpdate} of the same packet is not guaranteed: match them by {@link #to()} when needed.
 *
 * <p>Around its own setbacks Grim sends several updates for one move, and while a setback is pending it reports an
 * {@link #offset()} of 0 whatever the move ({@link #actual()} and {@link #predicted()} still differ). Grim handles
 * that move itself.
 *
 * @param source              plugin that ran the simulation, {@code "Grim"}
 * @param offset              distance in blocks between {@link #actual()} and {@link #predicted()}, after the
 *                            engine's uncertainty was taken off. 0 for a fully explained move
 * @param from                position before the move
 * @param to                  position the client moved to
 * @param actual              movement the client sent ({@code to - from})
 * @param predicted           closest movement the engine found possible
 * @param velocity            velocity the engine carries into the next tick
 * @param motion              every step {@link #predicted()} went through, see {@link MotionType}
 * @param onGround            on ground flag the client sent with this move
 * @param lastOnGround        on ground flag the client sent with the previous move
 * @param sprinting           sprinting while simulated
 * @param sneaking            sneaking while simulated
 * @param gliding             gliding with an elytra
 * @param swimming            swimming (sprint swimming pose)
 * @param inWater             touching water during the move
 * @param inLava              touching lava during the move
 * @param horizontalCollision collided horizontally
 * @param verticalCollision   collided vertically
 * @param vehicle             a vehicle move: positions and movement are the vehicle's, not the player's
 * @param nanoTime            {@link System#nanoTime()} when the simulation finished
 */
public record PredictionUpdate(String source, double offset, Vec3 from, Vec3 to, Vec3 actual, Vec3 predicted,
                               Vec3 velocity, Set<MotionType> motion, boolean onGround, boolean lastOnGround,
                               boolean sprinting, boolean sneaking, boolean gliding, boolean swimming,
                               boolean inWater, boolean inLava, boolean horizontalCollision,
                               boolean verticalCollision, boolean vehicle, long nanoTime) {

    public PredictionUpdate {
        motion = Set.copyOf(motion);
    }

    /**
     * Whether {@link #predicted()} went through {@code type}.
     */
    public boolean has(MotionType type) {
        return motion.contains(type);
    }
}
