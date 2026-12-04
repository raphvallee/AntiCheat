package me.raph.anticheat.client;

import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.BukkitProbes;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.Vec3;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Every entity the client knows about, with latency compensated positions. Built only from packets, so it also
 * holds entities that exist only on the client (NPCs and holograms of other plugins).
 *
 * <p>Main thread only. Updated by {@link ClientStateProcessor}; checks only read it.
 */
public final class ClientEntities {

    private static final int RELATIVE_X = 1;
    private static final int RELATIVE_Y = 1 << 1;
    private static final int RELATIVE_Z = 1 << 2;

    /**
     * Bukkit entity types by key, for example {@code minecraft:zombie}. Built from the enum alone, so it works
     * without a server (replays).
     */
    private static final Map<String, EntityType> TYPES = typesByKey();

    private final TransactionTracker latency;
    private final ServerView server;
    private final Player player;
    private final Map<Integer, TrackedEntity> entities = new HashMap<>();
    private final Set<TrackedEntity> interpolating = new HashSet<>();

    /**
     * @param server where entity sizes come from
     * @param player only read through {@code server}
     */
    public ClientEntities(TransactionTracker latency, ServerView server, Player player) {
        this.latency = latency;
        this.server = server;
        this.player = player;
    }

    private static Map<String, EntityType> typesByKey() {
        Map<String, EntityType> types = new HashMap<>();
        for (EntityType type : EntityType.values()) {
            if (type != EntityType.UNKNOWN) {
                types.put(type.getKey().toString(), type);
            }
        }
        return Map.copyOf(types);
    }

    static EntityType bukkitType(com.github.retrooper.packetevents.protocol.entity.type.EntityType type) {
        EntityType converted = TYPES.get(type.getName().toString());
        return converted == null ? EntityType.UNKNOWN : converted;
    }

    /**
     * The pose name a metadata packet uses for {@code pose}, the reverse of {@link #bukkitPose(String)}.
     */
    static String packetPose(Pose pose) {
        return pose == Pose.SNEAKING ? "CROUCHING" : pose.name();
    }

    private static @Nullable Pose bukkitPose(String name) {
        return switch (name) {
            case "CROUCHING" -> Pose.SNEAKING;
            default -> {
                try {
                    yield Pose.valueOf(name);
                } catch (IllegalArgumentException e) {
                    yield null;
                }
            }
        };
    }

    // ---------------------------------------------------------------- queries

    /**
     * The entity with this network id, or {@code null} if the client does not know it.
     */
    public @Nullable TrackedEntity get(int entityId) {
        return entities.get(entityId);
    }

    public Collection<TrackedEntity> all() {
        return Collections.unmodifiableCollection(entities.values());
    }

    public int size() {
        return entities.size();
    }

    /**
     * Every point where the client may show this entity's hitbox, also following the vehicle it rides.
     */
    public Box possibleBox(TrackedEntity entity) {
        Box box = entity.possibleBox();
        TrackedEntity vehicle = entity.vehicleId() == -1 ? null : entities.get(entity.vehicleId());
        if (vehicle != null) {
            // Riders are placed on top of their vehicle by the client, whatever their own position says.
            Box seat = vehicle.possibleBox();
            double half = entity.width() / 2.0;
            box = box.union(new Box(seat.minX() - half, seat.minY(), seat.minZ() - half,
                    seat.maxX() + half, seat.maxY() + entity.height(), seat.maxZ() + half));
        }
        return box;
    }

    /**
     * Entities whose possible hitbox is within {@code range} of {@code point}.
     */
    public List<TrackedEntity> near(Vec3 point, double range) {
        List<TrackedEntity> result = new ArrayList<>();
        for (TrackedEntity entity : entities.values()) {
            if (possibleBox(entity).distanceTo(point) <= range) {
                result.add(entity);
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- updates

    void spawn(ServerPacket.SpawnEntity packet) {
        TrackedEntity entity = new TrackedEntity(packet.entityId(), packet.uuid(), bukkitType(packet.type()),
                packet.type(), latency.compensated(packet.position()));
        entity.resize(lookup(packet.entityId()));
        // Before the client has it, nothing can target it: tracking it at once is harmless.
        entities.put(packet.entityId(), entity);
    }

    void remove(int[] ids) {
        List<TrackedEntity> removed = new ArrayList<>(ids.length);
        for (int id : ids) {
            TrackedEntity entity = entities.get(id);
            if (entity != null) {
                removed.add(entity);
            }
        }
        if (removed.isEmpty()) {
            return;
        }
        latency.whenPossiblyReceived(() -> removed.forEach(TrackedEntity::markRemoving));
        latency.afterConfirmed(() -> {
            for (TrackedEntity entity : removed) {
                entities.remove(entity.id(), entity);
                interpolating.remove(entity);
            }
        });
    }

    void move(ServerPacket.EntityMove packet) {
        TrackedEntity entity = entities.get(packet.entityId());
        if (entity != null) {
            Vec3 from = entity.serverPosition();
            moveTo(entity, from.add(packet.dx(), packet.dy(), packet.dz()));
        }
    }

    void position(ServerPacket.EntityPosition packet) {
        TrackedEntity entity = entities.get(packet.entityId());
        if (entity == null) {
            return;
        }
        Vec3 from = entity.serverPosition();
        Vec3 to = packet.position();
        int mask = packet.relativeMask();
        if (mask != 0) {
            to = new Vec3((mask & RELATIVE_X) != 0 ? from.x() + to.x() : to.x(),
                    (mask & RELATIVE_Y) != 0 ? from.y() + to.y() : to.y(),
                    (mask & RELATIVE_Z) != 0 ? from.z() + to.z() : to.z());
        }
        moveTo(entity, to);
    }

    private void moveTo(TrackedEntity entity, Vec3 to) {
        entity.moveTo(to);
        latency.whenPossiblyReceived(() -> {
            if (entities.get(entity.id()) == entity) {
                entity.startInterpolation();
                interpolating.add(entity);
            }
        });
    }

    void metadata(ServerPacket.Metadata packet) {
        TrackedEntity entity = entities.get(packet.entityId());
        if (entity == null) {
            return;
        }
        Byte flags = packet.flags();
        Pose pose = packet.pose() == null ? null : bukkitPose(packet.pose());
        latency.afterConfirmed(() -> {
            if (flags != null) {
                entity.setFlags(flags);
            }
            if (pose != null) {
                entity.setPose(pose);
            }
        });
        if (pose != null) {
            // The size follows the pose (a sneaking player is shorter). Read once the server applied it.
            entity.resize(lookup(entity.id()));
        }
    }

    void attributes(ServerPacket.Attributes packet) {
        TrackedEntity entity = entities.get(packet.entityId());
        if (entity != null && packet.values().containsKey("minecraft:scale")) {
            entity.resize(lookup(entity.id()));
        }
    }

    void passengers(ServerPacket.Passengers packet) {
        int vehicleId = packet.vehicleId();
        int[] riders = packet.passengers();
        latency.afterConfirmed(() -> {
            for (TrackedEntity entity : entities.values()) {
                if (entity.vehicleId() == vehicleId) {
                    entity.setVehicleId(-1);
                }
            }
            for (int rider : riders) {
                TrackedEntity entity = entities.get(rider);
                if (entity != null) {
                    entity.setVehicleId(vehicleId);
                }
            }
        });
    }

    /**
     * New dimension or respawn: the client drops every entity.
     */
    void clear() {
        latency.afterConfirmed(() -> {
            entities.clear();
            interpolating.clear();
        });
    }

    /**
     * One client tick passed: entities slide one step further towards their target.
     */
    void tick() {
        if (!interpolating.isEmpty()) {
            interpolating.removeIf(entity -> !entity.tickInterpolation());
        }
    }

    /**
     * Forgets everything at once, for example after packets were lost.
     */
    void reset() {
        entities.clear();
        interpolating.clear();
    }

    private Probes.@Nullable EntitySize lookup(int entityId) {
        return server.answer(Answers.ENTITY_SIZE, Integer.toString(entityId),
                () -> BukkitProbes.entitySize(player, entityId));
    }
}
