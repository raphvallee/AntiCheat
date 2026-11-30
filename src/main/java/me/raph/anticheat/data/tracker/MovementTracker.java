package me.raph.anticheat.data.tracker;

import me.raph.anticheat.update.MoveUpdate;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.util.LocationUtil;
import me.raph.anticheat.util.MathUtil;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Shared movement state of one player. Updated exactly once per move by the movement listener,
 * then turned into an immutable {@link MoveUpdate} for the checks.
 *
 * <p>Main thread only: {@link #process(Vec3, boolean, int)} reads the world and the player's effects. Moves come
 * from client packets, which only carry the new position, so the tracker keeps the previous one as the baseline.
 * Until it has one (after joining, a teleport, a vehicle ride or lost packets) it is {@linkplain #awaitingResync()
 * awaiting a resync}, and the next position only becomes the new baseline.
 */
public final class MovementTracker {

    /**
     * Value of a {@code ticksSince*} counter that never happened (or long ago).
     */
    public static final int NEVER = 10_000;

    public static final double DEFAULT_MOVEMENT_SPEED = 0.1;

    private static final int RECENT_MOVE_TICKS = 2;

    private final Player player;

    // Null until the first resync.
    private Vec3 lastPosition;
    private Vec3 position;
    private boolean awaitingResync = true;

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

    private int lastMoveTick = Integer.MIN_VALUE / 2;
    private double vehicleMoveLength;
    private int lastVehicleMoveTick = Integer.MIN_VALUE / 2;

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
     * Updates the state with one move from the baseline to {@code to} and returns the snapshot for the checks.
     *
     * @param to             position claimed by the client
     * @param clientOnGround ground state claimed by the client
     * @param serverTick     current server tick number
     * @throws IllegalStateException if {@link #awaitingResync()}: there is no baseline to measure the move from
     */
    @SuppressWarnings("deprecation") // Entity#isInBubbleColumn, kept as a backup of the block scan.
    public MoveUpdate process(Vec3 to, boolean clientOnGround, int serverTick) {
        if (awaitingResync) {
            throw new IllegalStateException("No baseline position, resync first");
        }
        lastMoveTick = serverTick;
        World world = player.getWorld();
        double width = player.getWidth();
        double height = player.getHeight();
        Location at = new Location(world, to.x(), to.y(), to.z());

        lastPosition = position;
        position = to;

        lastDeltaXZ = deltaXZ;
        lastDeltaY = deltaY;
        deltaX = to.x() - lastPosition.x();
        deltaY = to.y() - lastPosition.y();
        deltaZ = to.z() - lastPosition.z();
        deltaXZ = MathUtil.hypot(deltaX, deltaZ);

        lastOnGround = onGround;
        onGround = LocationUtil.isOnGround(world, at, width);
        this.clientOnGround = clientOnGround;
        if (onGround) {
            groundTicks++;
            airTicks = 0;
        } else {
            airTicks++;
            groundTicks = 0;
        }

        LocationUtil.Surroundings around = LocationUtil.scan(world, at, width, height);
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
        ticksSinceCeiling = since(ticksSinceCeiling, LocationUtil.isHeadBlocked(world, at, width, height));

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
                ticksSinceCeiling,
                movementSpeed());

        return new MoveUpdate(lastPosition, position,
                deltaX, deltaY, deltaZ, deltaXZ, lastDeltaXZ, lastDeltaY,
                onGround, lastOnGround, clientOnGround,
                airTicks, groundTicks, environment);
    }

    /**
     * Makes {@code position} the new baseline without producing a move, for when the previous position says
     * nothing about the next one. Deltas restart at zero and the player counts as freshly on the ground, as after
     * joining, so the first moves from here are judged leniently.
     */
    public void resync(Vec3 position) {
        this.lastPosition = position;
        this.position = position;
        deltaX = 0.0;
        deltaY = 0.0;
        deltaZ = 0.0;
        deltaXZ = 0.0;
        lastDeltaXZ = 0.0;
        lastDeltaY = 0.0;
        onGround = true;
        lastOnGround = true;
        airTicks = 0;
        groundTicks = 0;
        awaitingResync = false;
    }

    /**
     * Drops the baseline: the next position the client sends becomes the new one, unchecked.
     */
    public void requestResync() {
        awaitingResync = true;
    }

    /**
     * Whether there is no baseline, so the next position cannot be {@linkplain #process processed} as a move.
     */
    public boolean awaitingResync() {
        return awaitingResync;
    }

    public void processVehicleMove(double length, int serverTick) {
        vehicleMoveLength = length;
        lastVehicleMoveTick = serverTick;
    }

    public double recentMoveLength(int serverTick) {
        return serverTick - lastMoveTick <= RECENT_MOVE_TICKS ? MathUtil.length(deltaX, deltaY, deltaZ) : 0.0;
    }

    public double recentVehicleMoveLength(int serverTick) {
        return serverTick - lastVehicleMoveTick <= RECENT_MOVE_TICKS ? vehicleMoveLength : 0.0;
    }

    public int ticksSinceMove(int serverTick) {
        return Math.max(0, serverTick - lastMoveTick);
    }

    private double movementSpeed() {
        AttributeInstance attribute = player.getAttribute(Attribute.MOVEMENT_SPEED);
        return attribute == null ? DEFAULT_MOVEMENT_SPEED : attribute.getValue();
    }

    private int level(PotionEffectType type) {
        PotionEffect effect = player.getPotionEffect(type);
        return effect == null ? 0 : effect.getAmplifier() + 1;
    }

    /**
     * Position before the last move, {@code null} before the first resync.
     */
    public Vec3 lastPosition() {
        return lastPosition;
    }

    /**
     * Last position the client reported (or the last resync), {@code null} before the first resync.
     */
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
