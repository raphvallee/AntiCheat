package me.raph.anticheat.data.tracker;

import me.raph.anticheat.update.MoveUpdate;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.util.LocationUtil;
import me.raph.anticheat.util.MathUtil;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Shared movement state of one player. Updated exactly once per move by the movement listener,
 * then turned into an immutable {@link MoveUpdate} for the checks.
 *
 * <p>Main thread only: {@link #process(Location, Location)} reads the world and the player's effects.
 */
public final class MovementTracker {

    /**
     * Value of a {@code ticksSince*} counter that never happened (or long ago).
     */
    public static final int NEVER = 10_000;

    private final Player player;

    private Vec3 lastPosition;
    private Vec3 position;

    private double deltaX;
    private double deltaY;
    private double deltaZ;
    private double deltaXZ;
    private double lastDeltaXZ;
    private double lastDeltaY;

    // Start "on ground" so the first move after joining does not look like a long fall.
    private boolean onGround = true;
    private boolean lastOnGround = true;
    private boolean clientOnGround = true;

    private int airTicks;
    private int groundTicks;

    private int ticksSinceLevitation = NEVER;
    private int ticksSinceSlowFalling = NEVER;
    private int ticksSinceIce = NEVER;
    private int ticksSinceSoulSand = NEVER;
    private int ticksSinceStep = NEVER;
    private int ticksSinceLiquid = NEVER;
    private int ticksSinceClimbable = NEVER;
    private int ticksSinceWeb = NEVER;
    private int ticksSinceBounce = NEVER;
    private int ticksSinceCeiling = NEVER;

    public MovementTracker(Player player) {
        this.player = player;
    }

    private static int since(int previous, boolean now) {
        return now ? 0 : Math.min(previous + 1, NEVER);
    }

    /**
     * Updates the state with one move and returns the snapshot for the checks.
     *
     * @param from position before the move
     * @param to   position after the move
     */
    @SuppressWarnings("deprecation") // Player#isOnGround is client controlled; kept on purpose as clientOnGround only.
    public MoveUpdate process(Location from, Location to) {
        World world = to.getWorld();
        double width = player.getWidth();
        double height = player.getHeight();

        lastPosition = Vec3.of(from);
        position = Vec3.of(to);

        lastDeltaXZ = deltaXZ;
        lastDeltaY = deltaY;
        deltaX = to.getX() - from.getX();
        deltaY = to.getY() - from.getY();
        deltaZ = to.getZ() - from.getZ();
        deltaXZ = MathUtil.hypot(deltaX, deltaZ);

        lastOnGround = onGround;
        onGround = LocationUtil.isOnGround(world, to, width);
        clientOnGround = player.isOnGround();
        if (onGround) {
            groundTicks++;
            airTicks = 0;
        } else {
            airTicks++;
            groundTicks = 0;
        }

        LocationUtil.Surroundings around = LocationUtil.scan(world, to, width, height);
        boolean liquid = around.liquid() || player.isInWater() || player.isInLava() || player.isInBubbleColumn();
        boolean climbable = around.climbable() || player.isClimbing();
        boolean web = around.web() || player.isInPowderedSnow();

        ticksSinceLevitation = since(ticksSinceLevitation, player.hasPotionEffect(PotionEffectType.LEVITATION));
        ticksSinceSlowFalling = since(ticksSinceSlowFalling, player.hasPotionEffect(PotionEffectType.SLOW_FALLING));
        ticksSinceIce = since(ticksSinceIce, around.ice());
        ticksSinceSoulSand = since(ticksSinceSoulSand, around.soulSand());
        ticksSinceStep = since(ticksSinceStep, around.step());
        ticksSinceLiquid = since(ticksSinceLiquid, liquid);
        ticksSinceClimbable = since(ticksSinceClimbable, climbable);
        ticksSinceWeb = since(ticksSinceWeb, web);
        ticksSinceBounce = since(ticksSinceBounce, around.bounce());
        ticksSinceCeiling = since(ticksSinceCeiling, LocationUtil.isHeadBlocked(world, to, width, height));

        MoveUpdate.Environment environment = new MoveUpdate.Environment(
                level(PotionEffectType.SPEED),
                level(PotionEffectType.JUMP_BOOST),
                ticksSinceLevitation,
                ticksSinceSlowFalling,
                ticksSinceIce,
                ticksSinceSoulSand,
                ticksSinceStep,
                ticksSinceLiquid,
                ticksSinceClimbable,
                ticksSinceWeb,
                ticksSinceBounce,
                ticksSinceCeiling);

        return new MoveUpdate(lastPosition, position,
                deltaX, deltaY, deltaZ, deltaXZ, lastDeltaXZ, lastDeltaY,
                onGround, lastOnGround, clientOnGround,
                airTicks, groundTicks, environment);
    }

    private int level(PotionEffectType type) {
        PotionEffect effect = player.getPotionEffect(type);
        return effect == null ? 0 : effect.getAmplifier() + 1;
    }

    public Vec3 lastPosition() {
        return lastPosition;
    }

    public Vec3 position() {
        return position;
    }

    public double deltaX() {
        return deltaX;
    }

    public double deltaY() {
        return deltaY;
    }

    public double deltaZ() {
        return deltaZ;
    }

    public double deltaXZ() {
        return deltaXZ;
    }

    public double lastDeltaXZ() {
        return lastDeltaXZ;
    }

    public double lastDeltaY() {
        return lastDeltaY;
    }

    public boolean onGround() {
        return onGround;
    }

    public boolean lastOnGround() {
        return lastOnGround;
    }

    public boolean clientOnGround() {
        return clientOnGround;
    }

    public int airTicks() {
        return airTicks;
    }

    public int groundTicks() {
        return groundTicks;
    }
}
