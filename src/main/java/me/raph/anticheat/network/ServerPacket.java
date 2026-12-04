package me.raph.anticheat.network;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.potion.PotionType;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import me.raph.anticheat.update.BlockPos;
import me.raph.anticheat.update.Vec3;
import org.bukkit.GameMode;
import org.jspecify.annotations.Nullable;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * A packet the server sent to the player, as a plain record.
 *
 * <p>The framework already applies these to the client view ({@link me.raph.anticheat.client}) with latency
 * compensation, so most checks never need them. They are still dispatched to
 * {@link me.raph.anticheat.check.handler.ServerPacketHandler} for checks that want to react to what the server
 * just sent (for example "the server set the rotation, the client must not ignore it").
 *
 * <p>Only the packets the framework uses are decoded; every other one arrives as {@link Other}. A few records carry
 * PacketEvents types (entity type, potion type, item stack, chunk sections) where copying them into plugin types
 * would cost a lot for little gain.
 */
public sealed interface ServerPacket extends PacketInput {

    // ---------------------------------------------------------------- latency

    /**
     * A transaction (ping) sent by the framework. The client answers with a {@link ClientPacket.Pong} of the same id
     * once it processed every packet sent before it.
     */
    record Transaction(int id) implements ServerPacket {
    }

    record KeepAlive(long id) implements ServerPacket {
    }

    // ---------------------------------------------------------------- the player

    /**
     * The player logged in to the world.
     *
     * @param minY   lowest block Y of the dimension
     * @param height height of the dimension in blocks
     */
    record JoinGame(int entityId, GameMode gameMode, int minY, int height, int viewDistance) implements ServerPacket {
    }

    /**
     * Respawn or dimension change. Clears the client world and every entity.
     */
    record Respawn(GameMode gameMode, int minY, int height) implements ServerPacket {
    }

    /**
     * Teleport (also sent on join, respawn and setbacks). The server ignores every move until the client confirms.
     *
     * @param relativeMask PacketEvents {@code RelativeFlag} mask: which values are relative to the current ones
     */
    record Teleport(int teleportId, Vec3 position, float yaw, float pitch, int relativeMask) implements ServerPacket {
    }

    /**
     * Server forced the player's rotation without moving them.
     */
    record Rotation(float yaw, boolean relativeYaw, float pitch, boolean relativePitch) implements ServerPacket {
    }

    record Abilities(boolean invulnerable, boolean flying, boolean mayFly, boolean instantBuild, float flySpeed,
                     float walkSpeed) implements ServerPacket {
    }

    /**
     * Game event, such as a game mode change. {@code reason} is the PacketEvents {@code Reason} name.
     */
    record GameEvent(String reason, float value) implements ServerPacket {
    }

    record Health(float health, int food, float saturation) implements ServerPacket {
    }

    /**
     * Velocity of an entity. For the player themselves this is knockback (or any push by a plugin).
     */
    record Velocity(int entityId, Vec3 velocity) implements ServerPacket {
    }

    /**
     * @param knockback velocity added to the player, {@code null} when the explosion does not push them
     */
    record Explosion(Vec3 center, @Nullable Vec3 knockback) implements ServerPacket {
    }

    record SetCooldown(String group, int ticks) implements ServerPacket {
    }

    record HeldSlot(int slot) implements ServerPacket {
    }

    record Camera(int entityId) implements ServerPacket {
    }

    record VehicleMove(Vec3 position, float yaw, float pitch) implements ServerPacket {
    }

    record WorldBorderCenter(double x, double z) implements ServerPacket {
    }

    record WorldBorderSize(double diameter) implements ServerPacket {
    }

    record ViewDistance(int chunks) implements ServerPacket {
    }

    // ---------------------------------------------------------------- entities

    record SpawnEntity(int entityId, @Nullable UUID uuid, EntityType type, Vec3 position) implements ServerPacket {
    }

    record RemoveEntities(int[] entityIds) implements ServerPacket {
    }

    /**
     * Relative entity movement.
     */
    record EntityMove(int entityId, double dx, double dy, double dz, boolean onGround) implements ServerPacket {
    }

    /**
     * Absolute entity position (teleport or position sync).
     *
     * @param relativeMask PacketEvents {@code RelativeFlag} mask; 0 when every coordinate is absolute
     */
    record EntityPosition(int entityId, Vec3 position, boolean onGround, int relativeMask) implements ServerPacket {
    }

    /**
     * Shared flags (index 0) and pose (index 6) of an entity's metadata; {@code null} when not in this packet.
     *
     * @param pose PacketEvents {@code EntityPose} name
     */
    record Metadata(int entityId, @Nullable Byte flags, @Nullable String pose) implements ServerPacket {
    }

    /**
     * Final attribute values (base plus modifiers) by attribute key, for example
     * {@code minecraft:entity_interaction_range}. Sorted by key: the pipeline asks the server about each attribute
     * in this order, so it must be the same live and in a replay ({@code Map.copyOf} iterates in an order that
     * changes with every JVM).
     */
    record Attributes(int entityId, Map<String, Double> values) implements ServerPacket {

        public Attributes {
            values = Collections.unmodifiableSortedMap(new TreeMap<>(values));
        }
    }

    record Effect(int entityId, PotionType type, int amplifier, int durationTicks) implements ServerPacket {
    }

    record RemoveEffect(int entityId, PotionType type) implements ServerPacket {
    }

    record Passengers(int vehicleId, int[] passengers) implements ServerPacket {
    }

    record EntityStatus(int entityId, int status) implements ServerPacket {
    }

    // ---------------------------------------------------------------- world

    /**
     * A full chunk column. {@code sections} is empty when the client view is disabled in the config.
     */
    record ChunkLoad(int chunkX, int chunkZ, int minY, BaseChunk[] sections) implements ServerPacket {
    }

    record ChunkUnload(int chunkX, int chunkZ) implements ServerPacket {
    }

    record BlockChange(BlockPos position, int stateId) implements ServerPacket {
    }

    record MultiBlockChange(List<BlockChange> changes) implements ServerPacket {
    }

    /**
     * Server processed the client's block actions up to this sequence number.
     */
    record BlockChangeAck(int sequence) implements ServerPacket {
    }

    // ---------------------------------------------------------------- inventory

    /**
     * @param menuType registry id of the menu type, -1 for a horse inventory
     */
    record OpenWindow(int windowId, int menuType) implements ServerPacket {
    }

    record CloseWindow(int windowId) implements ServerPacket {
    }

    record WindowItems(int windowId, int stateId, List<ItemStack> items, @Nullable ItemStack carried)
            implements ServerPacket {
    }

    record SetSlot(int windowId, int stateId, int slot, ItemStack item) implements ServerPacket {
    }

    /**
     * Slot of the player's own inventory, whatever window is open.
     */
    record SetPlayerSlot(int slot, ItemStack item) implements ServerPacket {
    }

    record SetCursor(ItemStack item) implements ServerPacket {
    }

    /**
     * Every other play packet, by PacketEvents type name.
     */
    record Other(String type) implements ServerPacket {
    }
}
