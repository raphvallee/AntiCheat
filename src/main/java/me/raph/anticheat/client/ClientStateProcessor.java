package me.raph.anticheat.client;

import com.github.retrooper.packetevents.protocol.potion.PotionType;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.update.VelocityUpdate;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.EquipmentSlot;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Applies packets to the client view ({@link ClientPlayer}, {@link ClientEntities}, {@link ClientWorld},
 * {@link ClientInventory}), in network order. The only class that changes them.
 *
 * <p>Server packets go through {@link me.raph.anticheat.latency.Compensated} values or
 * {@link TransactionTracker} tasks, so they take effect when the client confirms it received them. Client packets
 * take effect at once. Main thread only.
 */
public final class ClientStateProcessor {

    /**
     * Items the client keeps using while the use key is held (besides food).
     */
    private static final Set<Material> USABLE = EnumSet.of(Material.BOW, Material.CROSSBOW, Material.SHIELD,
            Material.TRIDENT, Material.SPYGLASS, Material.GOAT_HORN, Material.POTION, Material.MILK_BUCKET,
            Material.OMINOUS_BOTTLE, Material.BRUSH);

    private final TransactionTracker latency;
    private final ServerView server;
    private final ClientPlayer self;
    private final ClientEntities entities;
    private final ClientWorld world;
    private final ClientInventory inventory;
    private final Consumer<VelocityUpdate> velocityListener;

    public ClientStateProcessor(TransactionTracker latency, ServerView server, ClientPlayer self,
                                ClientEntities entities, ClientWorld world, ClientInventory inventory,
                                Consumer<VelocityUpdate> velocityListener) {
        this.latency = latency;
        this.server = server;
        this.self = self;
        this.entities = entities;
        this.world = world;
        this.inventory = inventory;
        this.velocityListener = velocityListener;
    }

    private static @Nullable GameMode gameMode(float value) {
        return switch ((int) value) {
            case 0 -> GameMode.SURVIVAL;
            case 1 -> GameMode.CREATIVE;
            case 2 -> GameMode.ADVENTURE;
            case 3 -> GameMode.SPECTATOR;
            default -> null;
        };
    }

    private static String effectKey(PotionType type) {
        return type.getName().toString();
    }

    private static @Nullable Pose pose(@Nullable String name) {
        if (name == null) {
            return null;
        }
        if (name.equals("CROUCHING")) {
            return Pose.SNEAKING;
        }
        try {
            return Pose.valueOf(name);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    /**
     * Seeds what packets sent before the anticheat saw the player cannot tell. Main thread, on join.
     */
    public void initialize(Probes.JoinState join) {
        self.setBrand(join.brand());
        inventory.seed(join.inventory());
    }

    // ---------------------------------------------------------------- keyframes

    /**
     * Server packets that rebuild this client view on a fresh one, for a keyframe (a replay that starts
     * mid-session, see {@code capture/Keyframes}): the tracked entities with their flags, pose and vehicles, the
     * attributes read so far (so the fresh view never asks the server for them later), cooldowns, the world border,
     * the camera, an open container and the velocities still on their way. What the join answer already holds (game
     * mode, abilities, health, effects, inventory, pose) is not repeated, and neither are chunks: no check reads the
     * client world yet.
     */
    public List<ServerPacket> snapshot() {
        List<ServerPacket> packets = new ArrayList<>();
        int selfId = self.entityId();
        Map<Integer, List<Integer>> riders = new TreeMap<>();
        for (TrackedEntity entity : entities.all()) {
            if (entity.isRemoving() || entity.id() == selfId) {
                continue;
            }
            packets.add(new ServerPacket.SpawnEntity(entity.id(), entity.uuid(), entity.packetType(),
                    entity.serverPosition()));
            if (entity.flags() != 0 || entity.pose() != Pose.STANDING) {
                packets.add(new ServerPacket.Metadata(entity.id(), entity.flags(),
                        ClientEntities.packetPose(entity.pose())));
            }
            if (entity.vehicleId() >= 0) {
                riders.computeIfAbsent(entity.vehicleId(), id -> new ArrayList<>()).add(entity.id());
            }
        }
        int vehicle = self.vehicleId().confirmed();
        if (vehicle >= 0) {
            riders.computeIfAbsent(vehicle, id -> new ArrayList<>()).add(selfId);
        }
        riders.forEach((id, list) -> packets.add(new ServerPacket.Passengers(id,
                list.stream().mapToInt(Integer::intValue).toArray())));
        Map<String, Double> attributes = self.attributeValues();
        if (!attributes.isEmpty()) {
            packets.add(new ServerPacket.Attributes(selfId, attributes));
        }
        self.cooldownsLeft().forEach((group, ticks) -> packets.add(new ServerPacket.SetCooldown(group, ticks)));
        ClientPlayer.WorldBorder border = self.worldBorder().confirmed();
        packets.add(new ServerPacket.WorldBorderCenter(border.centerX(), border.centerZ()));
        packets.add(new ServerPacket.WorldBorderSize(border.diameter()));
        int camera = self.cameraId().confirmed();
        if (camera >= 0) {
            packets.add(new ServerPacket.Camera(camera));
        }
        if (inventory.isContainerOpen()) {
            packets.add(new ServerPacket.OpenWindow(inventory.openWindow().confirmed(), inventory.openMenuType()));
        }
        for (ClientPlayer.PendingVelocity velocity : self.pendingVelocities()) {
            if (velocity.isExplosion()) {
                Vec3 at = self.position();
                packets.add(new ServerPacket.Explosion(at == null ? new Vec3(0.0, 0.0, 0.0) : at, velocity.velocity()));
            } else {
                packets.add(new ServerPacket.Velocity(selfId, velocity.velocity()));
            }
        }
        return packets;
    }

    // ---------------------------------------------------------------- client packets

    /**
     * Applies a client packet. Movement packets the server ignores (teleport pending) must not be passed.
     */
    public void applyClient(ClientPacket packet) {
        switch (packet) {
            case ClientPacket.Flying flying -> self.moved(flying.hasPosition() ? flying.position() : null,
                    flying.hasRotation(), flying.yaw(), flying.pitch(), flying.onGround(),
                    flying.horizontalCollision());
            case ClientPacket.TickEnd ignored -> {
                self.tick();
                entities.tick();
            }
            case ClientPacket.Input input -> self.setInput(input);
            case ClientPacket.EntityAction action -> entityAction(action);
            case ClientPacket.Abilities abilities -> self.setFlyingByClient(abilities.flying());
            case ClientPacket.Dig dig -> {
                if (dig.action() == ClientPacket.DigAction.RELEASE_USE_ITEM
                        || dig.action() == ClientPacket.DigAction.SWAP_HANDS) {
                    self.setUsingItem(null);
                }
            }
            case ClientPacket.UseItem use -> {
                // Item types need the server registries: answered by the server view, so a replay gets the same.
                if (server.answer(Answers.USABLE_ITEM, use.hand().name(),
                        () -> isUsable(inventory.typeInHand(use.hand())))) {
                    self.setUsingItem(use.hand());
                }
            }
            case ClientPacket.HeldSlot slot -> {
                inventory.clientHeldSlot(slot.slot());
                // Switching items stops using the main hand item.
                if (self.usingItem() == EquipmentSlot.HAND) {
                    self.setUsingItem(null);
                }
            }
            case ClientPacket.CloseWindow ignored -> inventory.clientCloseWindow();
            case ClientPacket.Settings settings -> self.setSettings(settings);
            default -> {
                // Nothing else changes the client view.
            }
        }
    }

    private static boolean isUsable(Material type) {
        return type.isEdible() || USABLE.contains(type);
    }

    private void entityAction(ClientPacket.EntityAction action) {
        switch (action.action()) {
            case START_SPRINTING -> self.setSprinting(true);
            case STOP_SPRINTING -> self.setSprinting(false);
            case START_SNEAKING -> self.setSneaking(true);
            case STOP_SNEAKING -> self.setSneaking(false);
            case START_GLIDING -> self.setGliding(true);
            default -> {
                // Bed and horse actions do not change the client view.
            }
        }
    }

    // ---------------------------------------------------------------- server packets

    /**
     * Applies a server packet (transactions are handled by the dispatcher).
     */
    public void applyServer(ServerPacket packet) {
        switch (packet) {
            case ServerPacket.JoinGame join -> {
                self.setEntityId(join.entityId());
                self.gameMode().set(join.gameMode());
                self.setViewDistance(join.viewDistance());
                world.dimension(join.minY(), join.height());
                entities.clear();
            }
            case ServerPacket.Respawn respawn -> {
                self.gameMode().set(respawn.gameMode());
                self.vehicleId().set(-1);
                self.respawned();
                world.dimension(respawn.minY(), respawn.height());
                entities.clear();
            }
            case ServerPacket.Abilities abilities -> self.serverAbilities(new ClientPlayer.Abilities(
                    abilities.invulnerable(), abilities.flying(), abilities.mayFly(), abilities.instantBuild(),
                    abilities.flySpeed(), abilities.walkSpeed()));
            case ServerPacket.GameEvent event -> {
                if (event.reason().equals("CHANGE_GAME_MODE")) {
                    GameMode mode = gameMode(event.value());
                    if (mode != null) {
                        self.gameMode().set(mode);
                    }
                }
            }
            case ServerPacket.Health health -> self.health().set(
                    new ClientPlayer.Health(health.health(), health.food(), health.saturation()));
            case ServerPacket.Velocity velocity -> {
                if (velocity.entityId() == self.entityId()) {
                    self.velocity(velocity.velocity(), false,
                            () -> velocityListener.accept(new VelocityUpdate(velocity.velocity(), false)));
                }
            }
            case ServerPacket.Explosion explosion -> {
                if (explosion.knockback() != null) {
                    self.velocity(explosion.knockback(), true,
                            () -> velocityListener.accept(new VelocityUpdate(explosion.knockback(), true)));
                }
            }
            case ServerPacket.SetCooldown cooldown -> self.cooldown(cooldown.group(), cooldown.ticks());
            case ServerPacket.HeldSlot slot -> inventory.serverHeldSlot(slot.slot());
            case ServerPacket.Camera camera ->
                    self.cameraId().set(camera.entityId() == self.entityId() ? -1 : camera.entityId());
            case ServerPacket.WorldBorderCenter center ->
                    self.worldBorder().update(border -> border.withCenter(center.x(), center.z()));
            case ServerPacket.WorldBorderSize size ->
                    self.worldBorder().update(border -> border.withDiameter(size.diameter()));
            case ServerPacket.ViewDistance distance -> self.setViewDistance(distance.chunks());
            case ServerPacket.SpawnEntity spawn -> {
                if (spawn.entityId() != self.entityId()) {
                    entities.spawn(spawn);
                }
            }
            case ServerPacket.RemoveEntities remove -> entities.remove(remove.entityIds());
            case ServerPacket.EntityMove move -> entities.move(move);
            case ServerPacket.EntityPosition position -> entities.position(position);
            case ServerPacket.Metadata metadata -> metadata(metadata);
            case ServerPacket.Attributes attributes -> {
                if (attributes.entityId() == self.entityId()) {
                    for (Map.Entry<String, Double> entry : attributes.values().entrySet()) {
                        self.attribute(entry.getKey()).set(entry.getValue());
                    }
                } else {
                    entities.attributes(attributes);
                }
            }
            case ServerPacket.Effect effect -> {
                if (effect.entityId() == self.entityId()) {
                    self.effect(effectKey(effect.type()))
                            .set(new ClientPlayer.ActiveEffect(effect.amplifier(), effect.durationTicks()));
                }
            }
            case ServerPacket.RemoveEffect effect -> {
                if (effect.entityId() == self.entityId()) {
                    self.effect(effectKey(effect.type())).set(ClientPlayer.ActiveEffect.NONE);
                }
            }
            case ServerPacket.Passengers passengers -> passengers(passengers);
            case ServerPacket.ChunkLoad chunk -> world.load(chunk);
            case ServerPacket.ChunkUnload chunk -> world.unload(chunk);
            case ServerPacket.BlockChange change -> world.change(java.util.List.of(change));
            case ServerPacket.MultiBlockChange changes -> world.change(changes.changes());
            case ServerPacket.OpenWindow open -> inventory.serverOpenWindow(open);
            case ServerPacket.CloseWindow ignored -> inventory.serverCloseWindow();
            case ServerPacket.WindowItems items -> inventory.windowItems(items);
            case ServerPacket.SetSlot slot -> inventory.setSlot(slot);
            case ServerPacket.SetPlayerSlot slot -> inventory.setPlayerSlot(slot);
            case ServerPacket.SetCursor cursor -> inventory.setCursor(cursor);
            default -> {
                // Transactions, teleports, keep alives and the rest do not change the client view here.
            }
        }
    }

    private void metadata(ServerPacket.Metadata metadata) {
        if (metadata.entityId() != self.entityId()) {
            entities.metadata(metadata);
            return;
        }
        if (metadata.flags() != null) {
            self.serverFlags(metadata.flags());
        }
        Pose pose = pose(metadata.pose());
        if (pose != null) {
            self.pose().set(pose);
        }
    }

    private void passengers(ServerPacket.Passengers packet) {
        boolean riding = false;
        for (int passenger : packet.passengers()) {
            if (passenger == self.entityId()) {
                riding = true;
                break;
            }
        }
        if (riding) {
            self.vehicleId().set(packet.vehicleId());
        } else if (self.vehicleId().latest() == packet.vehicleId()) {
            self.vehicleId().set(-1);
        }
        entities.passengers(packet);
    }

    /**
     * The client accepted a teleport and is now at {@code position}.
     */
    public void teleportConfirmed(me.raph.anticheat.update.Vec3 position) {
        self.teleported(position);
    }

    /**
     * Packets were lost: forget what can no longer be trusted. Entities and chunks are rebuilt as the server sends
     * them again; until then world reads fall back to the server world.
     */
    public void reset() {
        latency.flush();
        entities.reset();
        world.reset();
    }
}
