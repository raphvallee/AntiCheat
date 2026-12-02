package me.raph.anticheat.network;

import me.raph.anticheat.update.BlockPos;
import me.raph.anticheat.update.Vec3;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.MainHand;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * A packet the client sent, as a plain record. Checks receive these through
 * {@link me.raph.anticheat.check.handler.ClientPacketHandler}; use a {@code switch} or {@code instanceof} pattern to
 * pick the ones you need:
 *
 * <pre>{@code
 * public void handleClientPacket(ClientPacket packet, long receivedNanos) {
 *     if (packet instanceof ClientPacket.Flying flying && flying.hasRotation() && Math.abs(flying.pitch()) > 90f) {
 *         flag("pitch=" + flying.pitch());
 *     }
 * }
 * }</pre>
 *
 * <p>Values are copied as the client sent them, without any validation: they may be NaN, out of range or
 * impossible. That is the point, checks are there to find out.
 */
public sealed interface ClientPacket extends PacketInput {

    enum EntityActionType {
        START_SNEAKING, STOP_SNEAKING, LEAVE_BED, START_SPRINTING, STOP_SPRINTING, START_HORSE_JUMP, STOP_HORSE_JUMP,
        OPEN_VEHICLE_INVENTORY, START_GLIDING, UNKNOWN
    }

    enum InteractType {
        /**
         * Right click on an entity.
         */
        INTERACT,
        /**
         * Right click on an entity at a precise point of its hitbox, sent together with {@link #INTERACT}.
         */
        INTERACT_AT
    }

    enum DigAction {
        START, CHANGE_DIRECTION, CANCEL, FINISH, DROP_STACK, DROP_ITEM, RELEASE_USE_ITEM, SWAP_HANDS, STAB, UNKNOWN
    }

    enum ClickType {
        PICKUP, QUICK_MOVE, SWAP, CLONE, THROW, QUICK_CRAFT, PICKUP_ALL, UNKNOWN
    }

    enum ChatMode {
        FULL, SYSTEM, HIDDEN
    }

    enum StatusAction {
        RESPAWN, REQUEST_STATS, OTHER
    }

    // ---------------------------------------------------------------- movement and ticks

    /**
     * Any of the four movement packets. {@code hasPosition} and {@code hasRotation} tell which fields are real;
     * a status only packet carries neither.
     *
     * @param onGround            ground state claimed by the client. Never trust it alone
     * @param horizontalCollision horizontal collision claimed by the client
     */
    record Flying(double x, double y, double z, float yaw, float pitch, boolean hasPosition, boolean hasRotation,
                  boolean onGround, boolean horizontalCollision) implements ClientPacket {

        public Vec3 position() {
            return new Vec3(x, y, z);
        }
    }

    /**
     * Sent by the client at the end of every client tick (50 ms at normal speed), whatever else happened.
     */
    record TickEnd() implements ClientPacket {
    }

    /**
     * Movement keys held during this client tick.
     */
    record Input(boolean forward, boolean backward, boolean left, boolean right, boolean jump, boolean shift,
                 boolean sprint) implements ClientPacket {
    }

    record EntityAction(int entityId, EntityActionType action, int jumpBoost) implements ClientPacket {
    }

    /**
     * Client accepted a teleport.
     *
     * @param position where the client ended up, {@code null} when the protocol does not say (before 26.3)
     */
    record TeleportConfirm(int teleportId, @Nullable Vec3 position) implements ClientPacket {
    }

    /**
     * Movement of the vehicle the client controls.
     */
    record VehicleMove(Vec3 position, float yaw, float pitch, boolean onGround) implements ClientPacket {
    }

    record SteerBoat(boolean leftPaddle, boolean rightPaddle) implements ClientPacket {
    }

    record Abilities(boolean flying) implements ClientPacket {
    }

    record PlayerLoaded() implements ClientPacket {
    }

    // ---------------------------------------------------------------- combat and interaction

    /**
     * Melee attack on an entity.
     */
    record Attack(int entityId) implements ClientPacket {
    }

    /**
     * Right click on an entity.
     *
     * @param target point of the hitbox that was clicked, relative to the entity position; only for
     *               {@link InteractType#INTERACT_AT}
     */
    record Interact(int entityId, InteractType type, EquipmentSlot hand, @Nullable Vec3 target, boolean sneaking)
            implements ClientPacket {
    }

    /**
     * Arm swing animation.
     */
    record Swing(EquipmentSlot hand) implements ClientPacket {
    }

    /**
     * Digging, dropping items, releasing a used item and swapping hands all share this packet.
     *
     * @param face   clicked face, {@code null} when the id is not a valid face
     * @param faceId raw face id as sent
     */
    record Dig(DigAction action, BlockPos position, @Nullable BlockFace face, int faceId, int sequence)
            implements ClientPacket {
    }

    /**
     * Right click on a block.
     *
     * @param cursorX where on the block face the client clicked, from 0 to 1 when valid
     */
    record PlaceBlock(EquipmentSlot hand, BlockPos position, @Nullable BlockFace face, int faceId, float cursorX,
                      float cursorY, float cursorZ, boolean insideBlock, boolean worldBorderHit, int sequence)
            implements ClientPacket {
    }

    /**
     * Right click with an item in the air.
     */
    record UseItem(EquipmentSlot hand, int sequence, float yaw, float pitch) implements ClientPacket {
    }

    record PickBlock(BlockPos position, boolean includeData) implements ClientPacket {
    }

    record PickEntity(int entityId, boolean includeData) implements ClientPacket {
    }

    record Spectate(UUID target) implements ClientPacket {
    }

    // ---------------------------------------------------------------- inventory

    record HeldSlot(int slot) implements ClientPacket {
    }

    /**
     * @param changedSlots how many slots the client claims this click changed
     */
    record ClickWindow(int windowId, int stateId, int slot, int button, ClickType type, int changedSlots)
            implements ClientPacket {
    }

    record CloseWindow(int windowId) implements ClientPacket {
    }

    record CreativeSlot(int slot) implements ClientPacket {
    }

    record SelectBundleItem(int slot, int selectedIndex) implements ClientPacket {
    }

    /**
     * @param longestPage length of the longest page, in characters
     */
    record EditBook(int slot, int pages, int longestPage, @Nullable String title) implements ClientPacket {
    }

    record NameItem(String name) implements ClientPacket {
    }

    // ---------------------------------------------------------------- network and chat

    /**
     * Answer to a ping. The framework's own transactions are answered with negative ids, see
     * {@link me.raph.anticheat.latency.TransactionTracker}.
     */
    record Pong(int id) implements ClientPacket {
    }

    record KeepAlive(long id) implements ClientPacket {
    }

    record Chat(String message) implements ClientPacket {
    }

    /**
     * A command, without the leading slash.
     */
    record Command(String command) implements ClientPacket {
    }

    record TabComplete(int transactionId, String text) implements ClientPacket {
    }

    record PluginMessage(String channel, int length) implements ClientPacket {
    }

    record Settings(String locale, int viewDistance, ChatMode chatMode, boolean chatColors, MainHand mainHand)
            implements ClientPacket {
    }

    record ClientStatus(StatusAction action) implements ClientPacket {
    }

    record ChunkBatchAck(float desiredChunksPerTick) implements ClientPacket {
    }

    record ResourcePackStatus(UUID packId, String result) implements ClientPacket {
    }

    /**
     * Every other play packet, by PacketEvents type name. Lets checks count packets they do not decode.
     */
    record Other(String type) implements ClientPacket {
    }
}
