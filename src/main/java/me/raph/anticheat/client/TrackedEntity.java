package me.raph.anticheat.client;

import me.raph.anticheat.latency.Compensated;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.Vec3;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Pose;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * One entity as the client sees it, built from the server's spawn, move and metadata packets.
 *
 * <p>Positions are latency compensated ({@link #position()}), and the client does not jump an entity to its new
 * position either: it slides it there over a few ticks (interpolation). {@link #possibleBox()} covers both, so a
 * reach or hitbox check that tests against it never flags a legit hit.
 */
public final class TrackedEntity {

    /**
     * Default size when the server entity cannot be found (an entity that only exists in packets). Generous, so
     * checks stay lenient on entities whose real size is unknown.
     */
    static final double UNKNOWN_WIDTH = 1.0;
    static final double UNKNOWN_HEIGHT = 2.0;

    private final int id;
    private final @Nullable UUID uuid;
    private final EntityType type;
    private final com.github.retrooper.packetevents.protocol.entity.type.EntityType packetType;
    private final Compensated<Vec3> position;
    private final int interpolationTicks;

    private Vec3 serverPosition;
    private double width = UNKNOWN_WIDTH;
    private double height = UNKNOWN_HEIGHT;
    private boolean knownSize;
    private byte flags;
    private Pose pose = Pose.STANDING;
    private int vehicleId = -1;
    private @Nullable Box interpolatingFrom;
    private int interpolationLeft;
    private boolean removing;

    TrackedEntity(int id, @Nullable UUID uuid, EntityType type,
                  com.github.retrooper.packetevents.protocol.entity.type.EntityType packetType,
                  Compensated<Vec3> position) {
        this.id = id;
        this.uuid = uuid;
        this.type = type;
        this.packetType = packetType;
        this.position = position;
        this.serverPosition = position.latest();
        this.interpolationTicks = type.isAlive() ? 3 : 10;
    }

    void resize(Probes.@Nullable EntitySize size) {
        if (size != null) {
            width = size.width();
            height = size.height();
            knownSize = true;
        }
    }

    void moveTo(Vec3 target) {
        serverPosition = target;
        position.set(target);
    }

    /**
     * The client may now have the newest position: it starts sliding from wherever it showed the entity.
     */
    void startInterpolation() {
        Box from = possibleOwnBox();
        interpolatingFrom = interpolatingFrom == null ? from : interpolatingFrom.union(from);
        interpolationLeft = interpolationTicks + 1;
    }

    /**
     * @return whether the entity is still interpolating
     */
    boolean tickInterpolation() {
        if (interpolationLeft > 0 && --interpolationLeft == 0) {
            interpolatingFrom = null;
        }
        return interpolationLeft > 0;
    }

    private Box possibleOwnBox() {
        Box box = null;
        for (Vec3 candidate : position.possible()) {
            Box at = Box.around(candidate, width, height);
            box = box == null ? at : box.union(at);
        }
        return box;
    }

    /**
     * Every point where the client may show this entity's hitbox right now: all latency compensated positions
     * and the interpolation path towards them. Not expanded: add the margin your check needs.
     */
    public Box possibleBox() {
        Box box = possibleOwnBox();
        if (interpolatingFrom != null) {
            box = box.union(interpolatingFrom);
        }
        return box;
    }

    /**
     * Hitbox at the position the client has for sure (no interpolation).
     */
    public Box confirmedBox() {
        return Box.around(position.confirmed(), width, height);
    }

    /**
     * Latency compensated position (feet).
     */
    public Compensated<Vec3> position() {
        return position;
    }

    /**
     * Every position the client may have as the target of this entity.
     */
    public List<Vec3> possiblePositions() {
        return position.possible();
    }

    /**
     * Last position the server sent, before compensation.
     */
    public Vec3 serverPosition() {
        return serverPosition;
    }

    public boolean isInterpolating() {
        return interpolatingFrom != null;
    }

    public int id() {
        return id;
    }

    public @Nullable UUID uuid() {
        return uuid;
    }

    public EntityType type() {
        return type;
    }

    /**
     * The type as the spawn packet named it, to spawn it again in a keyframe.
     */
    public com.github.retrooper.packetevents.protocol.entity.type.EntityType packetType() {
        return packetType;
    }

    public boolean isPlayer() {
        return type == EntityType.PLAYER;
    }

    public double width() {
        return width;
    }

    public double height() {
        return height;
    }

    /**
     * Whether {@link #width()} and {@link #height()} come from the real entity. When {@code false} they are a
     * generous default (the entity only exists in packets, for example another plugin's NPC).
     */
    public boolean hasKnownSize() {
        return knownSize;
    }

    /**
     * Shared entity flags (on fire, sneaking, sprinting, swimming, invisible, glowing, gliding), as last confirmed.
     */
    public byte flags() {
        return flags;
    }

    void setFlags(byte flags) {
        this.flags = flags;
    }

    public boolean isSneaking() {
        return (flags & 0x02) != 0;
    }

    public boolean isSprinting() {
        return (flags & 0x08) != 0;
    }

    public boolean isGliding() {
        return (flags & 0x80) != 0;
    }

    public Pose pose() {
        return pose;
    }

    void setPose(Pose pose) {
        this.pose = pose;
    }

    /**
     * Entity id of the vehicle this entity rides, -1 when none.
     */
    public int vehicleId() {
        return vehicleId;
    }

    void setVehicleId(int vehicleId) {
        this.vehicleId = vehicleId;
    }

    /**
     * Whether the server removed it and the client may already have too.
     */
    public boolean isRemoving() {
        return removing;
    }

    void markRemoving() {
        removing = true;
    }

    @Override
    public String toString() {
        return "TrackedEntity[" + id + " " + type + " at " + position + "]";
    }
}
