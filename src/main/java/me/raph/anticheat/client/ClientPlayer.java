package me.raph.anticheat.client;

import me.raph.anticheat.latency.Compensated;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.BukkitProbes;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.update.Vec3;
import org.bukkit.GameMode;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.Player;
import org.bukkit.entity.Pose;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.MainHand;
import org.bukkit.potion.PotionEffectType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * The player themselves, as their own client sees them: everything the server told the client (latency
 * compensated) and everything the client told the server (exact, the client is the source).
 *
 * <p>Server driven values are {@link Compensated}: use {@code confirmed()} for what the client has for sure,
 * {@code possible()} / {@code anyMatch} / {@code allMatch} around a change. Client driven values (input, sprinting,
 * rotation, position) are plain fields updated in packet order. Main thread only; checks only read it.
 */
public final class ClientPlayer {

    private static final double DEFAULT_WALK_SPEED = 0.1;

    private final TransactionTracker latency;
    private final Player player;
    private final ServerView server;
    private final Compensated<GameMode> gameMode;
    private final Compensated<Abilities> abilities;
    private final Compensated<Health> health;
    private final Compensated<Integer> vehicleId;
    private final Compensated<Integer> cameraId;
    private final Compensated<Byte> flags;
    private final Compensated<Pose> pose;
    private final Compensated<WorldBorder> worldBorder;
    /**
     * By effect key, for example {@code minecraft:speed}.
     */
    private final Map<String, Compensated<ActiveEffect>> effects = new HashMap<>();
    private final Map<String, Compensated<Double>> attributes = new HashMap<>();
    private final Map<String, Long> cooldownEnds = new HashMap<>();
    private final List<PendingVelocity> velocities = new ArrayList<>();

    private int entityId;
    private int viewDistance = -1;
    private ClientPacket.@Nullable Settings settings;
    private @Nullable String brand;
    private ClientPacket.Input input = new ClientPacket.Input(false, false, false, false, false, false, false);
    private boolean sprinting;
    private boolean sneaking;
    private boolean gliding;
    private boolean flyingByClient;
    private @Nullable EquipmentSlot usingItem;
    private long clientTicks;
    private int ticksSinceVelocity = Integer.MAX_VALUE;
    private @Nullable Vec3 lastVelocity;

    private @Nullable Vec3 position;
    private @Nullable Vec3 lastPosition;
    private float yaw;
    private float pitch;
    private float lastYaw;
    private float lastPitch;
    private boolean onGround;
    private boolean horizontalCollision;
    private boolean hasRotation;

    /**
     * @param player only read through {@code server}
     * @param server where attributes not sent yet come from
     * @param join   the player when their data was created
     */
    public ClientPlayer(TransactionTracker latency, Player player, ServerView server, Probes.JoinState join) {
        this.latency = latency;
        this.player = player;
        this.server = server;
        this.entityId = join.entityId();
        GameMode mode = join.gameMode();
        this.gameMode = latency.compensated(mode == null ? GameMode.SURVIVAL : mode);
        this.abilities = latency.compensated(new Abilities(false, join.flying(), join.allowFlight(),
                mode == GameMode.CREATIVE, join.flySpeed(), join.walkSpeed()));
        this.flyingByClient = join.flying();
        this.health = latency.compensated(new Health(join.health(), join.food(), join.saturation()));
        this.vehicleId = latency.compensated(-1);
        this.cameraId = latency.compensated(-1);
        this.flags = latency.compensated((byte) 0);
        Pose current = join.pose();
        this.pose = latency.compensated(current == null ? Pose.STANDING : current);
        this.worldBorder = latency.compensated(new WorldBorder(0.0, 0.0, 5.9999968E7));
        this.sneaking = join.sneaking();
        this.sprinting = join.sprinting();
        this.gliding = join.gliding();
        for (Probes.Effect effect : join.effects()) {
            effect(effect.key()).setNow(new ActiveEffect(effect.amplifier(), effect.durationTicks()));
        }
    }

    // ---------------------------------------------------------------- server driven

    public int entityId() {
        return entityId;
    }

    public Compensated<GameMode> gameMode() {
        return gameMode;
    }

    /**
     * Abilities the server granted (flight allowed, creative, speeds). Whether the player actually flies is
     * {@link #isFlying()}, since the client toggles that itself.
     */
    public Compensated<Abilities> abilities() {
        return abilities;
    }

    public Compensated<Health> health() {
        return health;
    }

    /**
     * Entity id of the vehicle the client thinks it rides, -1 when none.
     */
    public Compensated<Integer> vehicleId() {
        return vehicleId;
    }

    /**
     * Entity the client views the world from (spectator camera), -1 for themselves.
     */
    public Compensated<Integer> cameraId() {
        return cameraId;
    }

    /**
     * Shared flags of the player as last sent by the server (0x02 sneaking, 0x08 sprinting, 0x10 swimming,
     * 0x80 gliding).
     */
    public Compensated<Byte> flags() {
        return flags;
    }

    public Compensated<Pose> pose() {
        return pose;
    }

    public Compensated<WorldBorder> worldBorder() {
        return worldBorder;
    }

    /**
     * A potion effect as the client sees it; {@link ActiveEffect#NONE} when the client does not have it.
     */
    public Compensated<ActiveEffect> effect(PotionEffectType type) {
        return effect(type.getKey().toString());
    }

    /**
     * Same as {@link #effect(PotionEffectType)} by key, for example {@code "minecraft:speed"}.
     */
    public Compensated<ActiveEffect> effect(String key) {
        return effects.computeIfAbsent(key, ignored -> latency.compensated(ActiveEffect.NONE));
    }

    /**
     * Confirmed level of an effect (amplifier + 1), 0 when absent.
     */
    public int effectLevel(PotionEffectType type) {
        Compensated<ActiveEffect> effect = effects.get(type.getKey().toString());
        return effect == null ? 0 : effect.confirmed().level();
    }

    /**
     * Highest level the client may have for this effect right now, 0 when absent.
     */
    public int maxPossibleEffectLevel(PotionEffectType type) {
        Compensated<ActiveEffect> effect = effects.get(type.getKey().toString());
        if (effect == null) {
            return 0;
        }
        int max = 0;
        for (ActiveEffect value : effect.possible()) {
            max = Math.max(max, value.level());
        }
        return max;
    }

    /**
     * An attribute (base value plus modifiers) as the client sees it. Starts from the server value the first time
     * it is read, then follows the attribute packets.
     */
    public Compensated<Double> attribute(Attribute attribute) {
        return attribute(attribute.getKey().toString());
    }

    /**
     * Same as {@link #attribute(Attribute)} by key, for example {@code "minecraft:movement_speed"}.
     */
    public Compensated<Double> attribute(String key) {
        Compensated<Double> value = attributes.get(key);
        if (value == null) {
            value = latency.compensated(serverAttribute(key));
            attributes.put(key, value);
        }
        return value;
    }

    private double serverAttribute(String key) {
        return server.answer(Answers.ATTRIBUTE, key, () -> BukkitProbes.attribute(player, key));
    }

    /**
     * Every attribute read so far, with the value the client has for sure: a keyframe sends them again so a replay
     * that starts there does not ask the server for them later.
     */
    public Map<String, Double> attributeValues() {
        Map<String, Double> values = new TreeMap<>();
        attributes.forEach((key, value) -> values.put(key, value.confirmed()));
        return values;
    }

    /**
     * Client ticks left of each cooldown group still running.
     */
    public Map<String, Integer> cooldownsLeft() {
        Map<String, Integer> left = new TreeMap<>();
        cooldownEnds.forEach((group, end) -> {
            if (end > clientTicks) {
                left.put(group, (int) Math.min(Integer.MAX_VALUE, end - clientTicks));
            }
        });
        return left;
    }

    /**
     * Whether an item cooldown group (for example {@code "minecraft:ender_pearl"}) is still cooling down, counted
     * in client ticks.
     */
    public boolean hasCooldown(String group) {
        Long end = cooldownEnds.get(group);
        return end != null && clientTicks < end;
    }

    /**
     * Velocities (knockback, explosions) the server sent and the client has not certainly applied yet.
     */
    public List<PendingVelocity> pendingVelocities() {
        return Collections.unmodifiableList(velocities);
    }

    /**
     * The last velocity the client certainly applied, or {@code null}.
     */
    public @Nullable Vec3 lastVelocity() {
        return lastVelocity;
    }

    /**
     * Client ticks since the client certainly applied the last velocity.
     */
    public int ticksSinceVelocity() {
        return ticksSinceVelocity;
    }

    public int viewDistance() {
        return viewDistance;
    }

    // ---------------------------------------------------------------- client driven

    /**
     * Client settings (locale, view distance, chat mode, main hand), {@code null} until sent.
     */
    public ClientPacket.@Nullable Settings settings() {
        return settings;
    }

    public MainHand mainHand() {
        return settings == null ? MainHand.RIGHT : settings.mainHand();
    }

    /**
     * Client brand (for example {@code "vanilla"}, {@code "fabric"}), {@code null} if it sent none.
     */
    public @Nullable String brand() {
        return brand;
    }

    /**
     * Movement keys of the last client tick.
     */
    public ClientPacket.Input input() {
        return input;
    }

    public boolean isSprinting() {
        return sprinting;
    }

    public boolean isSneaking() {
        return sneaking;
    }

    /**
     * Whether the client started gliding and the server has not stopped it since.
     */
    public boolean isGliding() {
        return gliding;
    }

    /**
     * Whether the client is flying (it toggles flight itself; the server can also force it).
     */
    public boolean isFlying() {
        return flyingByClient;
    }

    /**
     * Hand of the item being used (eating, blocking, drawing a bow), {@code null} when none.
     */
    public @Nullable EquipmentSlot usingItem() {
        return usingItem;
    }

    public boolean isUsingItem() {
        return usingItem != null;
    }

    /**
     * Client ticks counted from the tick end packets.
     */
    public long clientTicks() {
        return clientTicks;
    }

    /**
     * Last position the client reported, {@code null} before the first one.
     */
    public @Nullable Vec3 position() {
        return position;
    }

    public @Nullable Vec3 lastPosition() {
        return lastPosition;
    }

    public float yaw() {
        return yaw;
    }

    public float pitch() {
        return pitch;
    }

    public float lastYaw() {
        return lastYaw;
    }

    public float lastPitch() {
        return lastPitch;
    }

    /**
     * Whether the client has reported a rotation yet.
     */
    public boolean hasRotation() {
        return hasRotation;
    }

    /**
     * Ground state the client claimed in its last movement packet. Never trust it alone.
     */
    public boolean clientOnGround() {
        return onGround;
    }

    public boolean horizontalCollision() {
        return horizontalCollision;
    }

    /**
     * Eye heights the client may use right now (standing, sneaking, swimming or gliding), for reach style checks.
     */
    public double[] possibleEyeHeights() {
        if (gliding || pose.anyMatch(p -> p == Pose.SWIMMING || p == Pose.FALL_FLYING || p == Pose.SPIN_ATTACK)) {
            return new double[]{0.4, 1.27, 1.62};
        }
        return new double[]{1.27, 1.62};
    }

    // ---------------------------------------------------------------- updates (ClientStateProcessor)

    void setEntityId(int entityId) {
        this.entityId = entityId;
    }

    void setViewDistance(int viewDistance) {
        this.viewDistance = viewDistance;
    }

    void setSettings(ClientPacket.Settings settings) {
        this.settings = settings;
        this.viewDistance = settings.viewDistance();
    }

    void setBrand(@Nullable String brand) {
        this.brand = brand;
    }

    void setInput(ClientPacket.Input input) {
        this.input = input;
        this.sneaking = input.shift();
    }

    void setSprinting(boolean sprinting) {
        this.sprinting = sprinting;
    }

    void setSneaking(boolean sneaking) {
        this.sneaking = sneaking;
    }

    void setGliding(boolean gliding) {
        this.gliding = gliding;
    }

    void setFlyingByClient(boolean flying) {
        this.flyingByClient = flying;
    }

    void setUsingItem(@Nullable EquipmentSlot hand) {
        this.usingItem = hand;
    }

    void serverAbilities(Abilities value) {
        abilities.set(value);
        latency.afterConfirmed(() -> flyingByClient = value.flying());
    }

    void serverFlags(byte value) {
        flags.set(value);
        latency.afterConfirmed(() -> {
            // The server stopping the glide (landing, elytra broke) is authoritative once received.
            if ((value & 0x80) == 0) {
                gliding = false;
            }
        });
    }

    void cooldown(String group, int ticks) {
        latency.afterConfirmed(() -> {
            if (ticks <= 0) {
                cooldownEnds.remove(group);
            } else {
                cooldownEnds.put(group, clientTicks + ticks);
            }
        });
    }

    void velocity(Vec3 velocity, boolean explosion, Runnable onApplied) {
        PendingVelocity pending = new PendingVelocity(velocity, explosion);
        velocities.add(pending);
        latency.whenPossiblyReceived(() -> pending.possible = true);
        latency.afterConfirmed(() -> {
            velocities.remove(pending);
            lastVelocity = velocity;
            ticksSinceVelocity = 0;
            onApplied.run();
        });
    }

    void respawned() {
        latency.afterConfirmed(() -> {
            effects.values().forEach(effect -> effect.setNow(ActiveEffect.NONE));
            gliding = false;
            usingItem = null;
            sprinting = false;
        });
    }

    void tick() {
        clientTicks++;
        if (ticksSinceVelocity != Integer.MAX_VALUE) {
            ticksSinceVelocity++;
        }
    }

    void moved(@Nullable Vec3 newPosition, boolean hasRotation, float newYaw, float newPitch, boolean ground,
               boolean collision) {
        if (newPosition != null) {
            lastPosition = position;
            position = newPosition;
        }
        if (hasRotation) {
            lastYaw = this.hasRotation ? yaw : newYaw;
            lastPitch = this.hasRotation ? pitch : newPitch;
            yaw = newYaw;
            pitch = newPitch;
            this.hasRotation = true;
        }
        onGround = ground;
        horizontalCollision = collision;
    }

    void teleported(Vec3 newPosition) {
        lastPosition = newPosition;
        position = newPosition;
    }

    // ---------------------------------------------------------------- value types

    /**
     * Abilities sent by the server. Speeds are the protocol values (fly speed 0.05 and walk speed 0.1 by default).
     */
    public record Abilities(boolean invulnerable, boolean flying, boolean mayFly, boolean instantBuild,
                            float flySpeed, float walkSpeed) {

        public static final Abilities DEFAULT = new Abilities(false, false, false, false, 0.05f,
                (float) DEFAULT_WALK_SPEED);
    }

    public record Health(float health, int food, float saturation) {

        /**
         * Vanilla stops sprinting at 6 food or less (unless the player may fly).
         */
        public boolean canSprint() {
            return food > 6;
        }

        public boolean isDead() {
            return health <= 0f;
        }
    }

    /**
     * @param amplifier     0 for level 1, -1 when absent
     * @param durationTicks duration when the server sent it, -1 for infinite
     */
    public record ActiveEffect(int amplifier, int durationTicks) {

        public static final ActiveEffect NONE = new ActiveEffect(-1, 0);

        public boolean isActive() {
            return amplifier >= 0;
        }

        /**
         * Amplifier + 1, 0 when absent.
         */
        public int level() {
            return amplifier + 1;
        }
    }

    public record WorldBorder(double centerX, double centerZ, double diameter) {

        public WorldBorder withCenter(double x, double z) {
            return new WorldBorder(x, z, diameter);
        }

        public WorldBorder withDiameter(double newDiameter) {
            return new WorldBorder(centerX, centerZ, newDiameter);
        }
    }

    /**
     * A velocity on its way to the client.
     */
    public static final class PendingVelocity {
        private final Vec3 velocity;
        private final boolean explosion;
        private boolean possible;

        PendingVelocity(Vec3 velocity, boolean explosion) {
            this.velocity = velocity;
            this.explosion = explosion;
        }

        public Vec3 velocity() {
            return velocity;
        }

        /**
         * Whether it comes from an explosion (added to the current motion) rather than set as the motion.
         */
        public boolean isExplosion() {
            return explosion;
        }

        /**
         * Whether the client may already have applied it.
         */
        public boolean isPossible() {
            return possible;
        }
    }
}
