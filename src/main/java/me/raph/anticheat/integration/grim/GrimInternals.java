package me.raph.anticheat.integration.grim;

import ac.grim.grimac.api.GrimUser;
import ac.grim.grimac.player.GrimPlayer;
import ac.grim.grimac.utils.data.VectorData;
import ac.grim.grimac.utils.math.Vector3dm;
import me.raph.anticheat.update.MotionType;
import me.raph.anticheat.update.PredictionUpdate;
import me.raph.anticheat.update.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.EnumSet;
import java.util.Set;

/**
 * Reads Grim's prediction engine state for the move it just simulated. The only class that names Grim's internal
 * types: written against the release in {@link GrimBuild}, and only loaded once that exact build was found.
 *
 * <p>Runs inside Grim's {@code CompletePredictionEvent}, on the player's Netty thread, while Grim handles the move:
 * every field read here belongs to that move and is copied out at once, Grim changes them on the next packet.
 * Never writes to Grim's state.
 */
final class GrimInternals {

    /**
     * {@link VectorData#lastVector} chains are a few links long. Bounds the walk should one ever loop.
     */
    private static final int MAX_CHAIN = 64;

    private GrimInternals() {
    }

    /**
     * The move Grim just simulated, or {@code null} if {@code user} is not one of Grim's players.
     */
    static @Nullable PredictionUpdate read(GrimUser user, double offset) {
        if (!(user instanceof GrimPlayer player)) {
            return null;
        }
        // In 2.3.74 the event fires after the simulation and before Grim moves x/y/z into lastX/Y/Z and onGround
        // into lastOnGround (MovementCheckRunner.check).
        Vec3 to = new Vec3(player.x, player.y, player.z);
        return new PredictionUpdate(GrimBridge.SOURCE, offset,
                new Vec3(player.lastX, player.lastY, player.lastZ), to,
                vec(player.actualMovement), vec(player.predictedVelocity.vector), vec(player.clientVelocity),
                motion(player.predictedVelocity),
                player.onGround, player.lastOnGround, player.isSprinting, player.isSneaking, player.isGliding,
                player.isSwimming, player.wasTouchingWater, player.wasTouchingLava, player.horizontalCollision,
                player.verticalCollision, player.inVehicle(), System.nanoTime());
    }

    private static Vec3 vec(Vector3dm vector) {
        return new Vec3(vector.getX(), vector.getY(), vector.getZ());
    }

    /**
     * Every type along the chain of vectors the prediction was built from.
     */
    static Set<MotionType> motion(VectorData data) {
        Set<MotionType> types = EnumSet.noneOf(MotionType.class);
        VectorData current = data;
        for (int i = 0; current != null && i < MAX_CHAIN; i++) {
            types.add(type(current.vectorType));
            current = current.lastVector;
        }
        return types;
    }

    /**
     * Exhaustive on purpose: compiling against a Grim release that adds a type fails here.
     */
    static MotionType type(VectorData.VectorType type) {
        return switch (type) {
            case Normal -> MotionType.NORMAL;
            case Swimhop -> MotionType.SWIM_HOP;
            case Climbable -> MotionType.CLIMBABLE;
            case HackyClimbable -> MotionType.HACKY_CLIMBABLE;
            case Knockback -> MotionType.KNOCKBACK;
            case FirstBreadKnockback -> MotionType.FIRST_BREAD_KNOCKBACK;
            case Explosion -> MotionType.EXPLOSION;
            case FirstBreadExplosion -> MotionType.FIRST_BREAD_EXPLOSION;
            case Teleport -> MotionType.TELEPORT;
            case SkippedTicks -> MotionType.SKIPPED_TICKS;
            case InputResult -> MotionType.INPUT_RESULT;
            case StuckMultiplier -> MotionType.STUCK_MULTIPLIER;
            case Spectator -> MotionType.SPECTATOR;
            case Dead -> MotionType.DEAD;
            case Jump -> MotionType.JUMP;
            case SurfaceSwimming -> MotionType.SURFACE_SWIMMING;
            case SwimmingSpace -> MotionType.SWIMMING_SPACE;
            case BestVelPicked -> MotionType.BEST_VEL_PICKED;
            case Firework -> MotionType.FIREWORK;
            case Lenience -> MotionType.LENIENCE;
            case TridentJump -> MotionType.TRIDENT_JUMP;
            case Trident -> MotionType.TRIDENT;
            case SlimePistonBounce -> MotionType.SLIME_PISTON_BOUNCE;
            case ZeroPointZeroThree -> MotionType.ZERO_POINT_ZERO_THREE;
            case AttackSlow -> MotionType.ATTACK_SLOW;
            case Flip_Sneaking -> MotionType.FLIP_SNEAKING;
            case Flip_Use_Item -> MotionType.FLIP_USE_ITEM;
            case EntityPushing -> MotionType.ENTITY_PUSHING;
        };
    }
}
