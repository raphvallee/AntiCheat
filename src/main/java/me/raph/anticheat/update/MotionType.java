package me.raph.anticheat.update;

/**
 * The steps the movement a simulation settled on went through: a {@link PredictionUpdate} carries every step of
 * the chain, for example a jump that also took knockback carries both {@link #JUMP} and {@link #KNOCKBACK}.
 *
 * <p>Mirrors the vector types of Grim's prediction engine in the supported Grim release
 * ({@code integration/grim/GrimBuild}), under this plugin's own names so checks never depend on Grim. Grim's own
 * {@code isJump()}, {@code isKnockback()} and so on read the chain the same way.
 *
 * <p>Some types are steps of Grim's pipeline rather than effects, and appear on most moves even on flat ground
 * (observed on 2.3.74: {@link #INPUT_RESULT}, {@link #STUCK_MULTIPLIER}, {@link #CLIMBABLE}, {@link #BEST_VEL_PICKED}).
 * Read the effects: {@link #JUMP}, {@link #KNOCKBACK}, {@link #EXPLOSION}, {@link #TRIDENT}, {@link #SWIM_HOP},
 * {@link #ZERO_POINT_ZERO_THREE}, {@link #ATTACK_SLOW}, {@link #ENTITY_PUSHING} and the like.
 */
public enum MotionType {
    /** Plain movement from the player's input. */
    NORMAL,
    /** A swim hop out of water or lava. */
    SWIM_HOP,
    /** Grim's climbing step. A pipeline step present on most moves: not proof the player is on a ladder. */
    CLIMBABLE,
    /** Climbing, as the client applies it while colliding horizontally. */
    HACKY_CLIMBABLE,
    /** Knockback from an attack, confirmed applied. Grim also uses it for the velocity of its own setbacks. */
    KNOCKBACK,
    /** Knockback that may or may not be applied yet (its transaction is not answered). */
    FIRST_BREAD_KNOCKBACK,
    /** Explosion knockback, confirmed applied. */
    EXPLOSION,
    /** Explosion knockback that may or may not be applied yet. */
    FIRST_BREAD_EXPLOSION,
    /** A teleport. */
    TELEPORT,
    /** The client skipped sending ticks, which the engine accounted for. */
    SKIPPED_TICKS,
    /** The result of the player's input. A pipeline step present on most moves. */
    INPUT_RESULT,
    /** Grim's stuck speed step (cobweb, berry bush, powder snow). A pipeline step present on most moves. */
    STUCK_MULTIPLIER,
    /** Not simulated: spectator, or flying with abilities. */
    SPECTATOR,
    /** Not simulated: dead. */
    DEAD,
    /** A jump. */
    JUMP,
    /** Swimming at the surface. */
    SURFACE_SWIMMING,
    /** Swimming (sprint swimming). */
    SWIMMING_SPACE,
    /** The engine picked the best of several candidate velocities. A pipeline step present on most moves. */
    BEST_VEL_PICKED,
    /** Boosted by a firework while gliding. */
    FIREWORK,
    /** Extra tolerance the engine gave. */
    LENIENCE,
    /** A riptide trident launch from the ground. */
    TRIDENT_JUMP,
    /** A riptide trident launch. */
    TRIDENT,
    /** Bounced by slime or moved by a piston. */
    SLIME_PISTON_BOUNCE,
    /** A move under 0.03 blocks the client may not have sent (the "0.03" uncertainty). */
    ZERO_POINT_ZERO_THREE,
    /** Slowed by attacking while sprinting. */
    ATTACK_SLOW,
    /** Sneaking state may have flipped this tick. */
    FLIP_SNEAKING,
    /** Item use state may have flipped this tick. */
    FLIP_USE_ITEM,
    /** Pushed by another entity. */
    ENTITY_PUSHING
}
