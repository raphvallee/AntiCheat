package me.raph.anticheat.listener;

import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.data.tracker.CombatTracker;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.client.TrackedEntity;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.update.AttackUpdate;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.util.MathUtil;
import org.bukkit.Bukkit;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.*;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;

import java.util.concurrent.TimeUnit;

/**
 * Turns attack packets, handed over in order by {@link PacketInputDispatcher}, into {@link AttackUpdate}s.
 *
 * <p>Sees every attack the client sends, including the ones the server drops before any Bukkit event because
 * the target is far out of range, which is exactly what a reach check needs. Attacks another plugin cancels
 * later (protected regions, PvP off) are still checked: the client did send the hit.
 */
public final class CombatListener {

    private static final double DEFAULT_REACH = 3.0;

    private final PlayerDataManager dataManager;

    public CombatListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
    }

    private static double recentMovement(Player player, PlayerData data, int tick) {
        MovementTracker movement = data.movement();
        return player.isInsideVehicle() ? movement.recentVehicleMoveLength(tick) : movement.recentMoveLength(tick);
    }

    private static double reach(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.ENTITY_INTERACTION_RANGE);
        return attribute == null ? DEFAULT_REACH : attribute.getValue();
    }

    /**
     * Same targets as vanilla accepts. An unknown id is an entity that only exists in packets (another plugin's
     * NPC or hologram), or one that is gone already.
     */
    private static boolean isAttackable(Player attacker, @Nullable Entity target) {
        return target != null
                && target.getEntityId() != attacker.getEntityId()
                && target.isValid()
                && target.getWorld().equals(attacker.getWorld())
                && !(target instanceof Item || target instanceof ExperienceOrb || target instanceof AbstractArrow);
    }

    /**
     * Where the client hit from: the last position it reported before this attack, since inputs are processed in
     * packet order. Falls back to the server position while there is no baseline.
     */
    private static Vec3 eye(Player attacker, MovementTracker movement) {
        Vec3 feet = movement.awaitingResync() ? Vec3.of(attacker.getLocation()) : movement.position();
        return new Vec3(feet.x(), feet.y() + attacker.getEyeHeight(), feet.z());
    }

    private static @Nullable Player playerPassenger(Entity vehicle) {
        for (Entity passenger : vehicle.getPassengers()) {
            if (passenger instanceof Player player) {
                return player;
            }
        }
        return null;
    }

    /**
     * Highest entity interaction range the client may have right now (an attribute change in flight counts).
     */
    private static double clientReach(PlayerData data) {
        double max = 0.0;
        for (double value : data.self().attribute(Attribute.ENTITY_INTERACTION_RANGE).possible()) {
            max = Math.max(max, value);
        }
        return max > 0.0 ? max : DEFAULT_REACH;
    }

    /**
     * Every place the attacker's client may have shown the target, or {@code null} if the client view does not know
     * the target.
     */
    private static @Nullable Box clientTargetBox(PlayerData data, int entityId) {
        TrackedEntity tracked = data.entities().get(entityId);
        return tracked == null ? null : data.entities().possibleBox(tracked);
    }

    /**
     * One attack packet. Main thread only.
     *
     * @param receivedNanos {@link System#nanoTime()} when the packet arrived
     */
    void handleAttack(PlayerData data, ClientPacket.Attack attack, long receivedNanos) {
        Player attacker = data.player();
        Entity target = SpigotConversionUtil.getEntityById(attacker.getWorld(), attack.entityId());
        if (!isAttackable(attacker, target)) {
            return;
        }
        int tick = Bukkit.getCurrentTick();

        CombatTracker combat = data.combat();
        // Epoch millis of the arrival, not of this batch: the delay between two attacks must survive batching.
        long receivedAt = System.currentTimeMillis() - TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - receivedNanos);
        combat.process(target.getUniqueId(), receivedAt, tick);

        Vec3 eye = eye(attacker, data.movement());
        Box box = Box.of(target.getBoundingBox());
        double distance = MathUtil.distanceToBox(eye.x(), eye.y(), eye.z(),
                box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());

        data.handleAttack(new AttackUpdate(
                eye,
                target.getUniqueId(),
                box,
                distance,
                combat.timeSinceLastAttack(),
                combat.attacksThisTick(),
                attacker.getPing(),
                recentMovement(attacker, data, tick),
                targetMovement(target, tick),
                Math.max(reach(attacker), clientReach(data)),
                clientTargetBox(data, attack.entityId())));
    }

    private double targetMovement(Entity target, int tick) {
        Player controller = target instanceof Player player ? player : playerPassenger(target);
        if (controller != null) {
            PlayerData controllerData = dataManager.get(controller);
            if (controllerData != null) {
                return recentMovement(controller, controllerData, tick);
            }
        }
        // Horizontal only: a mob standing still still reports a small downward (gravity) velocity.
        Vector velocity = target.getVelocity();
        return MathUtil.hypot(velocity.getX(), velocity.getZ());
    }
}
