package me.raph.anticheat.listener;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.event.UserDisconnectEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import com.github.retrooper.packetevents.protocol.entity.data.EntityData;
import com.github.retrooper.packetevents.protocol.entity.pose.EntityPose;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.type.ItemType;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.HumanoidArm;
import com.github.retrooper.packetevents.protocol.player.InteractionHand;
import com.github.retrooper.packetevents.protocol.world.Location;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.resources.ResourceLocation;
import com.github.retrooper.packetevents.util.Vector3d;
import com.github.retrooper.packetevents.util.Vector3f;
import com.github.retrooper.packetevents.util.Vector3i;
import com.github.retrooper.packetevents.wrapper.common.client.WrapperCommonClientSettings;
import com.github.retrooper.packetevents.wrapper.play.client.*;
import com.github.retrooper.packetevents.wrapper.play.server.*;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.ConnectionManager;
import me.raph.anticheat.network.PlayerConnection;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.profile.Profiler;
import me.raph.anticheat.update.BlockPos;
import me.raph.anticheat.update.Vec3;
import org.bukkit.GameMode;
import org.bukkit.block.BlockFace;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.MainHand;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Network thread half of the packet pipeline: copies every play packet, in both directions, into the player's
 * {@link me.raph.anticheat.network.PacketInbox}. {@link PacketInputDispatcher} processes them on the main thread.
 *
 * <p>Runs on the player's Netty thread for every packet, so it stays cheap: it decodes only the packets the
 * framework uses, copies their values into a {@link ClientPacket} or {@link ServerPacket} record (a wrapper is tied
 * to the packet buffer and must not leave this class), and records every other packet by type name.
 *
 * <p>It also sends a transaction right after the server packets that change what the client may do (velocity,
 * abilities, game mode, teleports, effects, attributes), so the main thread learns quickly when the client applied
 * them.
 *
 * <p>Registered at {@code MONITOR}: it only reads, and skips packets another plugin cancelled, because they never
 * crossed the network.
 */
public final class PacketCaptureListener implements PacketListener {

    private static final int POSE_INDEX = 6;

    private final ConnectionManager connections;
    private final Supplier<PluginConfig> config;
    private final Profiler profiler;

    public PacketCaptureListener(ConnectionManager connections, Supplier<PluginConfig> config, Profiler profiler) {
        this.connections = connections;
        this.config = config;
        this.profiler = profiler;
    }

    private static EquipmentSlot hand(InteractionHand hand) {
        return hand == InteractionHand.OFF_HAND ? EquipmentSlot.OFF_HAND : EquipmentSlot.HAND;
    }

    private static @Nullable BlockFace face(int faceId) {
        return switch (faceId) {
            case 0 -> BlockFace.DOWN;
            case 1 -> BlockFace.UP;
            case 2 -> BlockFace.NORTH;
            case 3 -> BlockFace.SOUTH;
            case 4 -> BlockFace.WEST;
            case 5 -> BlockFace.EAST;
            default -> null;
        };
    }

    private static Vec3 vec(Vector3d vector) {
        return new Vec3(vector.getX(), vector.getY(), vector.getZ());
    }

    private static Vec3 vec(Vector3f vector) {
        return new Vec3(vector.getX(), vector.getY(), vector.getZ());
    }

    private static BlockPos pos(Vector3i vector) {
        return new BlockPos(vector.getX(), vector.getY(), vector.getZ());
    }

    private static GameMode gameMode(com.github.retrooper.packetevents.protocol.player.GameMode mode) {
        try {
            return GameMode.valueOf(mode.name());
        } catch (IllegalArgumentException e) {
            return GameMode.SURVIVAL;
        }
    }

    private static <E extends Enum<E>> E map(Enum<?> value, Class<E> target, E fallback) {
        try {
            return Enum.valueOf(target, value.name());
        } catch (IllegalArgumentException e) {
            return fallback;
        }
    }

    // ---------------------------------------------------------------- client packets

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled() || event.getConnectionState() != ConnectionState.PLAY) {
            return;
        }
        PlayerConnection connection = connections.get(event.getUser());
        if (connection == null) {
            return;
        }
        long now = System.nanoTime();
        long begin = profiler.begin();
        ClientPacket packet = decodeClient(event);
        if (packet != null) {
            connection.inbox().offer(packet, now);
        }
        profiler.end(Profiler.CAPTURE_CLIENT, begin);
    }

    private @Nullable ClientPacket decodeClient(PacketReceiveEvent event) {
        PacketTypeCommon common = event.getPacketType();
        if (WrapperPlayClientPlayerFlying.isFlying(common)) {
            WrapperPlayClientPlayerFlying flying = new WrapperPlayClientPlayerFlying(event);
            Location location = flying.getLocation();
            return new ClientPacket.Flying(location.getX(), location.getY(), location.getZ(), location.getYaw(),
                    location.getPitch(), flying.hasPositionChanged(), flying.hasRotationChanged(), flying.isOnGround(),
                    flying.isHorizontalCollision());
        }
        if (!(common instanceof PacketType.Play.Client type)) {
            return null;
        }
        return switch (type) {
            case CLIENT_TICK_END -> new ClientPacket.TickEnd();
            case PLAYER_INPUT -> {
                WrapperPlayClientPlayerInput input = new WrapperPlayClientPlayerInput(event);
                yield new ClientPacket.Input(input.isForward(), input.isBackward(), input.isLeft(), input.isRight(),
                        input.isJump(), input.isShift(), input.isSprint());
            }
            case ENTITY_ACTION -> {
                WrapperPlayClientEntityAction action = new WrapperPlayClientEntityAction(event);
                yield new ClientPacket.EntityAction(action.getEntityId(), entityAction(action.getAction()),
                        action.getJumpBoost());
            }
            case TELEPORT_CONFIRM -> {
                WrapperPlayClientTeleportConfirm confirm = new WrapperPlayClientTeleportConfirm(event);
                // Since 26.3 the confirm carries the position the client ended up at.
                Vec3 position = event.getServerVersion().isNewerThanOrEquals(ServerVersion.V_26_3)
                        ? new Vec3(confirm.getX(), confirm.getY(), confirm.getZ())
                        : null;
                yield new ClientPacket.TeleportConfirm(confirm.getTeleportId(), position);
            }
            case VEHICLE_MOVE -> {
                WrapperPlayClientVehicleMove move = new WrapperPlayClientVehicleMove(event);
                yield new ClientPacket.VehicleMove(vec(move.getPosition()), move.getYaw(), move.getPitch(),
                        move.isOnGround());
            }
            case STEER_BOAT -> {
                WrapperPlayClientSteerBoat steer = new WrapperPlayClientSteerBoat(event);
                yield new ClientPacket.SteerBoat(steer.isLeftPaddleTurning(), steer.isRightPaddleTurning());
            }
            case PLAYER_ABILITIES -> new ClientPacket.Abilities(new WrapperPlayClientPlayerAbilities(event).isFlying());
            case PLAYER_LOADED -> new ClientPacket.PlayerLoaded();
            case ATTACK -> new ClientPacket.Attack(new WrapperPlayClientAttack(event).getEntityId());
            case INTERACT_ENTITY -> interact(new WrapperPlayClientInteractEntity(event));
            case ANIMATION -> new ClientPacket.Swing(hand(new WrapperPlayClientAnimation(event).getHand()));
            case PLAYER_DIGGING -> {
                WrapperPlayClientPlayerDigging dig = new WrapperPlayClientPlayerDigging(event);
                yield new ClientPacket.Dig(digAction(dig.getAction()), pos(dig.getBlockPosition()),
                        face(dig.getBlockFaceId()), dig.getBlockFaceId(), dig.getSequence());
            }
            case PLAYER_BLOCK_PLACEMENT -> {
                WrapperPlayClientPlayerBlockPlacement place = new WrapperPlayClientPlayerBlockPlacement(event);
                Vector3f cursor = place.getCursorPosition();
                yield new ClientPacket.PlaceBlock(hand(place.getHand()), pos(place.getBlockPosition()),
                        face(place.getFaceId()), place.getFaceId(), cursor.getX(), cursor.getY(), cursor.getZ(),
                        place.getInsideBlock().orElse(false), place.getWorldBorderHit().orElse(false),
                        place.getSequence());
            }
            case USE_ITEM -> {
                WrapperPlayClientUseItem use = new WrapperPlayClientUseItem(event);
                yield new ClientPacket.UseItem(hand(use.getHand()), use.getSequence(), use.getYaw(), use.getPitch());
            }
            case PICK_ITEM_FROM_BLOCK -> {
                WrapperPlayClientPickItemFromBlock pick = new WrapperPlayClientPickItemFromBlock(event);
                yield new ClientPacket.PickBlock(pos(pick.getBlockPos()), pick.isIncludeData());
            }
            case PICK_ITEM_FROM_ENTITY -> {
                WrapperPlayClientPickItemFromEntity pick = new WrapperPlayClientPickItemFromEntity(event);
                yield new ClientPacket.PickEntity(pick.getEntityId(), pick.isIncludeData());
            }
            case SPECTATE -> new ClientPacket.Spectate(new WrapperPlayClientSpectate(event).getTargetUUID());
            case HELD_ITEM_CHANGE -> new ClientPacket.HeldSlot(new WrapperPlayClientHeldItemChange(event).getSlot());
            case CLICK_WINDOW -> clickWindow(new WrapperPlayClientClickWindow(event));
            case CLOSE_WINDOW -> new ClientPacket.CloseWindow(new WrapperPlayClientCloseWindow(event).getWindowId());
            case CREATIVE_INVENTORY_ACTION ->
                    new ClientPacket.CreativeSlot(new WrapperPlayClientCreativeInventoryAction(event).getSlot());
            case SELECT_BUNDLE_ITEM -> {
                WrapperPlayClientSelectBundleItem select = new WrapperPlayClientSelectBundleItem(event);
                yield new ClientPacket.SelectBundleItem(select.getSlotId(), select.getSelectedItemIndex());
            }
            case EDIT_BOOK -> editBook(new WrapperPlayClientEditBook(event));
            case NAME_ITEM -> new ClientPacket.NameItem(new WrapperPlayClientNameItem(event).getItemName());
            case PONG -> new ClientPacket.Pong(new WrapperPlayClientPong(event).getId());
            case KEEP_ALIVE -> new ClientPacket.KeepAlive(new WrapperPlayClientKeepAlive(event).getId());
            case CHAT_MESSAGE -> new ClientPacket.Chat(new WrapperPlayClientChatMessage(event).getMessage());
            case CHAT_COMMAND -> new ClientPacket.Command(new WrapperPlayClientChatCommand(event).getCommand());
            case CHAT_COMMAND_UNSIGNED ->
                    new ClientPacket.Command(new WrapperPlayClientChatCommandUnsigned(event).getCommand());
            case TAB_COMPLETE -> {
                WrapperPlayClientTabComplete tab = new WrapperPlayClientTabComplete(event);
                yield new ClientPacket.TabComplete(tab.getTransactionId().orElse(-1), tab.getText());
            }
            case PLUGIN_MESSAGE -> {
                WrapperPlayClientPluginMessage message = new WrapperPlayClientPluginMessage(event);
                byte[] data = message.getData();
                yield new ClientPacket.PluginMessage(message.getChannelName(), data == null ? 0 : data.length);
            }
            case CLIENT_SETTINGS -> settings(new WrapperPlayClientSettings(event));
            case CLIENT_STATUS -> {
                WrapperPlayClientClientStatus status = new WrapperPlayClientClientStatus(event);
                yield new ClientPacket.ClientStatus(switch (status.getAction()) {
                    case PERFORM_RESPAWN -> ClientPacket.StatusAction.RESPAWN;
                    case REQUEST_STATS -> ClientPacket.StatusAction.REQUEST_STATS;
                    default -> ClientPacket.StatusAction.OTHER;
                });
            }
            case CHUNK_BATCH_ACK ->
                    new ClientPacket.ChunkBatchAck(new WrapperPlayClientChunkBatchAck(event).getDesiredChunksPerTick());
            case RESOURCE_PACK_STATUS -> {
                WrapperPlayClientResourcePackStatus status = new WrapperPlayClientResourcePackStatus(event);
                UUID id = status.getPackId();
                yield new ClientPacket.ResourcePackStatus(id == null ? new UUID(0L, 0L) : id,
                        String.valueOf(status.getResult()));
            }
            default -> new ClientPacket.Other(type.name());
        };
    }

    private static ClientPacket.EntityActionType entityAction(WrapperPlayClientEntityAction.Action action) {
        return switch (action) {
            case START_SNEAKING -> ClientPacket.EntityActionType.START_SNEAKING;
            case STOP_SNEAKING -> ClientPacket.EntityActionType.STOP_SNEAKING;
            case LEAVE_BED -> ClientPacket.EntityActionType.LEAVE_BED;
            case START_SPRINTING -> ClientPacket.EntityActionType.START_SPRINTING;
            case STOP_SPRINTING -> ClientPacket.EntityActionType.STOP_SPRINTING;
            case START_JUMPING_WITH_HORSE -> ClientPacket.EntityActionType.START_HORSE_JUMP;
            case STOP_JUMPING_WITH_HORSE -> ClientPacket.EntityActionType.STOP_HORSE_JUMP;
            case OPEN_HORSE_INVENTORY -> ClientPacket.EntityActionType.OPEN_VEHICLE_INVENTORY;
            case START_FLYING_WITH_ELYTRA -> ClientPacket.EntityActionType.START_GLIDING;
            default -> ClientPacket.EntityActionType.UNKNOWN;
        };
    }

    private static ClientPacket.DigAction digAction(
            com.github.retrooper.packetevents.protocol.player.DiggingAction action) {
        return switch (action) {
            case START_DIGGING -> ClientPacket.DigAction.START;
            case CHANGE_DESTROY_DIRECTION -> ClientPacket.DigAction.CHANGE_DIRECTION;
            case CANCELLED_DIGGING -> ClientPacket.DigAction.CANCEL;
            case FINISHED_DIGGING -> ClientPacket.DigAction.FINISH;
            case DROP_ITEM_STACK -> ClientPacket.DigAction.DROP_STACK;
            case DROP_ITEM -> ClientPacket.DigAction.DROP_ITEM;
            case RELEASE_USE_ITEM -> ClientPacket.DigAction.RELEASE_USE_ITEM;
            case SWAP_ITEM_WITH_OFFHAND -> ClientPacket.DigAction.SWAP_HANDS;
            case STAB -> ClientPacket.DigAction.STAB;
        };
    }

    private static ClientPacket interact(WrapperPlayClientInteractEntity interact) {
        // Before the attack packet existed, attacks were an interact action (clients translated by ViaVersion).
        if (interact.getAction() == WrapperPlayClientInteractEntity.InteractAction.ATTACK) {
            return new ClientPacket.Attack(interact.getEntityId());
        }
        ClientPacket.InteractType type = interact.getAction() == WrapperPlayClientInteractEntity.InteractAction.INTERACT_AT
                ? ClientPacket.InteractType.INTERACT_AT
                : ClientPacket.InteractType.INTERACT;
        Vector3d location = type == ClientPacket.InteractType.INTERACT_AT ? interact.getLocation() : null;
        Vec3 target = location == null ? null : vec(location);
        return new ClientPacket.Interact(interact.getEntityId(), type, hand(interact.getHand()), target,
                interact.isSneaking().orElse(false));
    }

    private static ClientPacket clickWindow(WrapperPlayClientClickWindow click) {
        int changed;
        Map<Integer, ?> hashed = click.getHashedSlots();
        if (hashed != null) {
            changed = hashed.size();
        } else {
            changed = click.getSlots().map(Map::size).orElse(0);
        }
        ClientPacket.ClickType type = map(click.getWindowClickType(), ClientPacket.ClickType.class,
                ClientPacket.ClickType.UNKNOWN);
        return new ClientPacket.ClickWindow(click.getWindowId(), click.getStateId().orElse(-1), click.getSlot(),
                click.getButton(), type, changed);
    }

    private static ClientPacket editBook(WrapperPlayClientEditBook book) {
        List<String> pages = book.getPages();
        int longest = 0;
        if (pages != null) {
            for (String page : pages) {
                longest = Math.max(longest, page == null ? 0 : page.length());
            }
        }
        return new ClientPacket.EditBook(book.getSlot(), pages == null ? 0 : pages.size(), longest, book.getTitle());
    }

    private static ClientPacket settings(WrapperPlayClientSettings settings) {
        WrapperCommonClientSettings.ChatVisibility visibility = settings.getChatVisibility();
        ClientPacket.ChatMode mode = visibility == null ? ClientPacket.ChatMode.FULL
                : map(visibility, ClientPacket.ChatMode.class, ClientPacket.ChatMode.FULL);
        MainHand hand = settings.getMainHand() == HumanoidArm.LEFT ? MainHand.LEFT : MainHand.RIGHT;
        String locale = settings.getLocale();
        return new ClientPacket.Settings(locale == null ? "" : locale, settings.getViewDistance(), mode,
                settings.isChatColors(), hand);
    }

    // ---------------------------------------------------------------- server packets

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.isCancelled() || event.getConnectionState() != ConnectionState.PLAY) {
            return;
        }
        PlayerConnection connection = connections.get(event.getUser());
        if (connection == null) {
            return;
        }
        long now = System.nanoTime();
        long begin = profiler.begin();
        List<ServerPacket> packets = decodeServer(event, connection);
        boolean transaction = false;
        for (ServerPacket packet : packets) {
            connection.inbox().offer(packet, now);
            transaction |= needsTransaction(packet, connection.entityId());
        }
        profiler.end(Profiler.CAPTURE_SERVER, begin);
        if (transaction) {
            // Right after this packet, so the client's answer tells exactly when it applied it.
            event.getTasksAfterSend().add(connection::sendTransaction);
        }
    }

    /**
     * Server packets that change what the client may do: confirmed by their own transaction instead of waiting for
     * the end of the tick.
     */
    private static boolean needsTransaction(ServerPacket packet, int self) {
        return switch (packet) {
            case ServerPacket.Teleport ignored -> true;
            case ServerPacket.Rotation ignored -> true;
            case ServerPacket.Abilities ignored -> true;
            case ServerPacket.GameEvent ignored -> true;
            case ServerPacket.Respawn ignored -> true;
            case ServerPacket.Health ignored -> true;
            case ServerPacket.HeldSlot ignored -> true;
            case ServerPacket.OpenWindow ignored -> true;
            case ServerPacket.CloseWindow ignored -> true;
            case ServerPacket.Passengers ignored -> true;
            case ServerPacket.Explosion explosion -> explosion.knockback() != null;
            case ServerPacket.Velocity velocity -> velocity.entityId() == self;
            case ServerPacket.Effect effect -> effect.entityId() == self;
            case ServerPacket.RemoveEffect effect -> effect.entityId() == self;
            case ServerPacket.Attributes attributes -> attributes.entityId() == self;
            case ServerPacket.Metadata metadata -> metadata.entityId() == self;
            default -> false;
        };
    }

    private List<ServerPacket> decodeServer(PacketSendEvent event, PlayerConnection connection) {
        if (!(event.getPacketType() instanceof PacketType.Play.Server type)) {
            return List.of();
        }
        return switch (type) {
            case PING -> List.of(ping(connection, new WrapperPlayServerPing(event).getId()));
            case KEEP_ALIVE -> List.of(new ServerPacket.KeepAlive(new WrapperPlayServerKeepAlive(event).getId()));
            case JOIN_GAME -> {
                WrapperPlayServerJoinGame join = new WrapperPlayServerJoinGame(event);
                connection.setEntityId(join.getEntityId());
                yield List.of(new ServerPacket.JoinGame(join.getEntityId(), gameMode(join.getGameMode()),
                        join.getDimensionType().getMinY(), join.getDimensionType().getHeight(),
                        join.getViewDistance()));
            }
            case RESPAWN -> {
                WrapperPlayServerRespawn respawn = new WrapperPlayServerRespawn(event);
                yield List.of(new ServerPacket.Respawn(gameMode(respawn.getGameMode()),
                        respawn.getDimensionType().getMinY(), respawn.getDimensionType().getHeight()));
            }
            case PLAYER_POSITION_AND_LOOK -> {
                WrapperPlayServerPlayerPositionAndLook position = new WrapperPlayServerPlayerPositionAndLook(event);
                yield List.of(new ServerPacket.Teleport(position.getTeleportId(),
                        new Vec3(position.getX(), position.getY(), position.getZ()), position.getYaw(),
                        position.getPitch(), position.getRelativeFlags().getFullMask()));
            }
            case PLAYER_ROTATION -> {
                WrapperPlayServerPlayerRotation rotation = new WrapperPlayServerPlayerRotation(event);
                yield List.of(new ServerPacket.Rotation(rotation.getYaw(), rotation.isRelativeYaw(),
                        rotation.getPitch(), rotation.isRelativePitch()));
            }
            case PLAYER_ABILITIES -> {
                WrapperPlayServerPlayerAbilities abilities = new WrapperPlayServerPlayerAbilities(event);
                yield List.of(new ServerPacket.Abilities(abilities.isInGodMode(), abilities.isFlying(),
                        abilities.isFlightAllowed(), abilities.isInCreativeMode(), abilities.getFlySpeed(),
                        abilities.getFOVModifier()));
            }
            case CHANGE_GAME_STATE -> {
                WrapperPlayServerChangeGameState state = new WrapperPlayServerChangeGameState(event);
                yield List.of(new ServerPacket.GameEvent(String.valueOf(state.getReason()), state.getValue()));
            }
            case UPDATE_HEALTH -> {
                WrapperPlayServerUpdateHealth health = new WrapperPlayServerUpdateHealth(event);
                yield List.of(new ServerPacket.Health(health.getHealth(), health.getFood(),
                        health.getFoodSaturation()));
            }
            case ENTITY_VELOCITY -> {
                WrapperPlayServerEntityVelocity velocity = new WrapperPlayServerEntityVelocity(event);
                yield List.of(new ServerPacket.Velocity(velocity.getEntityId(), vec(velocity.getVelocity())));
            }
            case EXPLOSION -> {
                WrapperPlayServerExplosion explosion = new WrapperPlayServerExplosion(event);
                Vector3d motion = explosion.getKnockback();
                Vec3 knockback = motion == null ? null : vec(motion);
                yield List.of(new ServerPacket.Explosion(vec(explosion.getPosition()), knockback));
            }
            case SET_COOLDOWN -> {
                WrapperPlayServerSetCooldown cooldown = new WrapperPlayServerSetCooldown(event);
                yield List.of(new ServerPacket.SetCooldown(cooldownGroup(cooldown), cooldown.getCooldownTicks()));
            }
            case HELD_ITEM_CHANGE -> List.of(new ServerPacket.HeldSlot(new WrapperPlayServerHeldItemChange(event).getSlot()));
            case CAMERA -> List.of(new ServerPacket.Camera(new WrapperPlayServerCamera(event).getCameraId()));
            case VEHICLE_MOVE -> {
                WrapperPlayServerVehicleMove move = new WrapperPlayServerVehicleMove(event);
                yield List.of(new ServerPacket.VehicleMove(vec(move.getPosition()), move.getYaw(), move.getPitch()));
            }
            case INITIALIZE_WORLD_BORDER -> {
                WrapperPlayServerInitializeWorldBorder border = new WrapperPlayServerInitializeWorldBorder(event);
                yield List.of(new ServerPacket.WorldBorderCenter(border.getX(), border.getZ()),
                        new ServerPacket.WorldBorderSize(border.getNewDiameter()));
            }
            case WORLD_BORDER_CENTER -> {
                WrapperPlayServerWorldBorderCenter center = new WrapperPlayServerWorldBorderCenter(event);
                yield List.of(new ServerPacket.WorldBorderCenter(center.getX(), center.getZ()));
            }
            case WORLD_BORDER_SIZE ->
                    List.of(new ServerPacket.WorldBorderSize(new WrapperPlayServerWorldBorderSize(event).getDiameter()));
            case WORLD_BORDER_LERP_SIZE ->
                    List.of(new ServerPacket.WorldBorderSize(new WrapperPlayWorldBorderLerpSize(event).getNewDiameter()));
            case UPDATE_VIEW_DISTANCE ->
                    List.of(new ServerPacket.ViewDistance(new WrapperPlayServerUpdateViewDistance(event).getViewDistance()));
            case SPAWN_ENTITY -> {
                WrapperPlayServerSpawnEntity spawn = new WrapperPlayServerSpawnEntity(event);
                yield List.of(new ServerPacket.SpawnEntity(spawn.getEntityId(), spawn.getUUID().orElse(null),
                        spawn.getEntityType(), vec(spawn.getPosition())));
            }
            case SPAWN_LIVING_ENTITY -> {
                WrapperPlayServerSpawnLivingEntity spawn = new WrapperPlayServerSpawnLivingEntity(event);
                yield List.of(new ServerPacket.SpawnEntity(spawn.getEntityId(), spawn.getEntityUUID(),
                        spawn.getEntityType(), vec(spawn.getPosition())));
            }
            case SPAWN_PLAYER -> {
                WrapperPlayServerSpawnPlayer spawn = new WrapperPlayServerSpawnPlayer(event);
                yield List.of(new ServerPacket.SpawnEntity(spawn.getEntityId(), spawn.getUUID(), EntityTypes.PLAYER,
                        vec(spawn.getPosition())));
            }
            case SPAWN_EXPERIENCE_ORB -> {
                WrapperPlayServerSpawnExperienceOrb orb = new WrapperPlayServerSpawnExperienceOrb(event);
                yield List.of(new ServerPacket.SpawnEntity(orb.getEntityId(), null, EntityTypes.EXPERIENCE_ORB,
                        new Vec3(orb.getX(), orb.getY(), orb.getZ())));
            }
            case SPAWN_PAINTING -> {
                WrapperPlayServerSpawnPainting painting = new WrapperPlayServerSpawnPainting(event);
                Vector3i block = painting.getPosition();
                yield List.of(new ServerPacket.SpawnEntity(painting.getEntityId(), painting.getUUID(),
                        EntityTypes.PAINTING, new Vec3(block.getX() + 0.5, block.getY(), block.getZ() + 0.5)));
            }
            case DESTROY_ENTITIES ->
                    List.of(new ServerPacket.RemoveEntities(new WrapperPlayServerDestroyEntities(event).getEntityIds()));
            case ENTITY_RELATIVE_MOVE -> {
                WrapperPlayServerEntityRelativeMove move = new WrapperPlayServerEntityRelativeMove(event);
                yield List.of(new ServerPacket.EntityMove(move.getEntityId(), move.getDeltaX(), move.getDeltaY(),
                        move.getDeltaZ(), move.isOnGround()));
            }
            case ENTITY_RELATIVE_MOVE_AND_ROTATION -> {
                WrapperPlayServerEntityRelativeMoveAndRotation move =
                        new WrapperPlayServerEntityRelativeMoveAndRotation(event);
                yield List.of(new ServerPacket.EntityMove(move.getEntityId(), move.getDeltaX(), move.getDeltaY(),
                        move.getDeltaZ(), move.isOnGround()));
            }
            case ENTITY_TELEPORT -> {
                WrapperPlayServerEntityTeleport teleport = new WrapperPlayServerEntityTeleport(event);
                yield List.of(new ServerPacket.EntityPosition(teleport.getEntityId(), vec(teleport.getPosition()),
                        teleport.isOnGround(), teleport.getRelativeFlags().getFullMask()));
            }
            case ENTITY_POSITION_SYNC -> {
                WrapperPlayServerEntityPositionSync sync = new WrapperPlayServerEntityPositionSync(event);
                yield List.of(new ServerPacket.EntityPosition(sync.getId(), vec(sync.getValues().getPosition()),
                        sync.isOnGround(), 0));
            }
            case ENTITY_METADATA -> metadata(new WrapperPlayServerEntityMetadata(event));
            case UPDATE_ATTRIBUTES -> attributes(new WrapperPlayServerUpdateAttributes(event));
            case ENTITY_EFFECT -> {
                WrapperPlayServerEntityEffect effect = new WrapperPlayServerEntityEffect(event);
                yield List.of(new ServerPacket.Effect(effect.getEntityId(), effect.getPotionType(),
                        effect.getEffectAmplifier(), effect.getEffectDurationTicks()));
            }
            case REMOVE_ENTITY_EFFECT -> {
                WrapperPlayServerRemoveEntityEffect effect = new WrapperPlayServerRemoveEntityEffect(event);
                yield List.of(new ServerPacket.RemoveEffect(effect.getEntityId(), effect.getPotionType()));
            }
            case SET_PASSENGERS -> {
                WrapperPlayServerSetPassengers passengers = new WrapperPlayServerSetPassengers(event);
                yield List.of(new ServerPacket.Passengers(passengers.getEntityId(), passengers.getPassengers()));
            }
            case ENTITY_STATUS -> {
                WrapperPlayServerEntityStatus status = new WrapperPlayServerEntityStatus(event);
                yield List.of(new ServerPacket.EntityStatus(status.getEntityId(), status.getStatus()));
            }
            case CHUNK_DATA -> chunk(event);
            case UNLOAD_CHUNK -> {
                WrapperPlayServerUnloadChunk unload = new WrapperPlayServerUnloadChunk(event);
                yield List.of(new ServerPacket.ChunkUnload(unload.getChunkX(), unload.getChunkZ()));
            }
            case BLOCK_CHANGE -> {
                WrapperPlayServerBlockChange change = new WrapperPlayServerBlockChange(event);
                yield List.of(new ServerPacket.BlockChange(pos(change.getBlockPosition()), change.getBlockId()));
            }
            case MULTI_BLOCK_CHANGE -> {
                WrapperPlayServerMultiBlockChange.EncodedBlock[] blocks =
                        new WrapperPlayServerMultiBlockChange(event).getBlocks();
                List<ServerPacket.BlockChange> changes = new ArrayList<>(blocks.length);
                for (WrapperPlayServerMultiBlockChange.EncodedBlock block : blocks) {
                    changes.add(new ServerPacket.BlockChange(new BlockPos(block.getX(), block.getY(), block.getZ()),
                            block.getBlockId()));
                }
                yield List.of(new ServerPacket.MultiBlockChange(changes));
            }
            case ACKNOWLEDGE_BLOCK_CHANGES ->
                    List.of(new ServerPacket.BlockChangeAck(new WrapperPlayServerAcknowledgeBlockChanges(event).getSequence()));
            case OPEN_WINDOW -> {
                WrapperPlayServerOpenWindow open = new WrapperPlayServerOpenWindow(event);
                yield List.of(new ServerPacket.OpenWindow(open.getContainerId(), open.getType()));
            }
            case OPEN_HORSE_WINDOW ->
                    List.of(new ServerPacket.OpenWindow(new WrapperPlayServerOpenHorseWindow(event).getWindowId(), -1));
            case CLOSE_WINDOW ->
                    List.of(new ServerPacket.CloseWindow(new WrapperPlayServerCloseWindow(event).getWindowId()));
            case WINDOW_ITEMS -> {
                WrapperPlayServerWindowItems items = new WrapperPlayServerWindowItems(event);
                yield List.of(new ServerPacket.WindowItems(items.getWindowId(), items.getStateId(),
                        java.util.Collections.unmodifiableList(new ArrayList<>(items.getItems())),
                        items.getCarriedItem().orElse(null)));
            }
            case SET_SLOT -> {
                WrapperPlayServerSetSlot slot = new WrapperPlayServerSetSlot(event);
                yield List.of(new ServerPacket.SetSlot(slot.getWindowId(), slot.getStateId(), slot.getSlot(),
                        slot.getItem()));
            }
            case SET_PLAYER_INVENTORY -> {
                WrapperPlayServerSetPlayerInventory slot = new WrapperPlayServerSetPlayerInventory(event);
                yield List.of(new ServerPacket.SetPlayerSlot(slot.getSlot(), slot.getStack()));
            }
            case SET_CURSOR_ITEM -> List.of(new ServerPacket.SetCursor(new WrapperPlayServerSetCursorItem(event).getStack()));
            default -> List.of(new ServerPacket.Other(type.name()));
        };
    }

    /**
     * Only the pings this connection sent are transactions. Another plugin's ping (Grim sends its own, and cancels
     * their answers) is just another packet: tracking it would wait forever for an answer that never comes.
     */
    static ServerPacket ping(PlayerConnection connection, int id) {
        return connection.claimSent(id) ? new ServerPacket.Transaction(id)
                : new ServerPacket.Other(PacketType.Play.Server.PING.name());
    }

    private static String cooldownGroup(WrapperPlayServerSetCooldown cooldown) {
        ResourceLocation group = cooldown.getCooldownGroup();
        if (group != null) {
            return group.toString();
        }
        ItemType item = cooldown.getItem();
        return item == null ? "" : item.getName().toString();
    }

    private static List<ServerPacket> metadata(WrapperPlayServerEntityMetadata metadata) {
        Byte flags = null;
        String pose = null;
        for (EntityData<?> data : metadata.getEntityMetadata()) {
            Object value = data.getValue();
            if (data.getIndex() == 0 && value instanceof Byte b) {
                flags = b;
            } else if (data.getIndex() == POSE_INDEX && value instanceof EntityPose entityPose) {
                pose = entityPose.name();
            }
        }
        if (flags == null && pose == null) {
            return List.of(new ServerPacket.Other(PacketType.Play.Server.ENTITY_METADATA.name()));
        }
        return List.of(new ServerPacket.Metadata(metadata.getEntityId(), flags, pose));
    }

    private static List<ServerPacket> attributes(WrapperPlayServerUpdateAttributes attributes) {
        Map<String, Double> values = new HashMap<>();
        for (WrapperPlayServerUpdateAttributes.Property property : attributes.getProperties()) {
            values.put(property.getAttribute().getName().toString(), property.calcValue());
        }
        return List.of(new ServerPacket.Attributes(attributes.getEntityId(), Map.copyOf(values)));
    }

    private List<ServerPacket> chunk(PacketSendEvent event) {
        if (!config.get().framework().clientWorld()) {
            return List.of(new ServerPacket.Other(PacketType.Play.Server.CHUNK_DATA.name()));
        }
        Column column = new WrapperPlayServerChunkData(event).getColumn();
        BaseChunk[] sections = column.getChunks();
        return List.of(new ServerPacket.ChunkLoad(column.getX(), column.getZ(), event.getUser().getMinWorldHeight(),
                sections == null ? new BaseChunk[0] : sections));
    }

    // ---------------------------------------------------------------- connections

    @Override
    public void onUserDisconnect(UserDisconnectEvent event) {
        connections.remove(event.getUser());
    }
}
