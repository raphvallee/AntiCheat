package me.raph.anticheat.listener;

import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import me.raph.anticheat.client.TrackedEntity;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.data.tracker.CombatTracker;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.update.AttackUpdate;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.util.MathUtil;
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
 *
 * <p>The server side of the attack (target, hitbox, ping) is one {@link Probes.AttackProbe} read through the
 * player's {@link me.raph.anticheat.server.ServerView}, so a recording replays it.
 */
public final class CombatListener {

    private static final double DEFAULT_REACH = 3.0;
    private static final String REACH_KEY = "minecraft:entity_interaction_range";

    private final PlayerDataManager dataManager;

    public CombatListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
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

    private static @Nullable Player playerPassenger(Entity vehicle) {
        for (Entity passenger : vehicle.getPassengers()) {
            if (passenger instanceof Player player) {
                return player;
            }
        }
        return null;
    }

    private static double recentMovement(boolean insideVehicle, MovementTracker movement, int tick) {
        return insideVehicle ? movement.recentVehicleMoveLength(tick) : movement.recentMoveLength(tick);
    }

    /**
     * Highest entity interaction range the client may have right now (an attribute change in flight counts).
     */
    private static double clientReach(PlayerData data) {
        double max = 0.0;
        for (double value : data.self().attribute(REACH_KEY).possible()) {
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
        int tick = data.server().tick();
        Probes.AttackProbe probe = data.server().answer(Answers.ATTACK, Integer.toString(attack.entityId()),
                () -> probe(attacker, attack.entityId(), tick));
        if (probe == null) {
            return;
        }

        CombatTracker combat = data.combat();
        // Epoch millis of the arrival, not of this batch: the delay between two attacks must survive batching.
        long receivedAt = data.server().millis()
                - TimeUnit.NANOSECONDS.toMillis(data.server().nanos() - receivedNanos);
        combat.process(probe.target(), receivedAt, tick);

        // Where the client hit from: the last position it reported before this attack, since inputs are processed
        // in packet order. Falls back to the server position while there is no baseline.
        MovementTracker movement = data.movement();
        Vec3 feet = movement.awaitingResync() ? probe.serverFeet() : movement.position();
        Vec3 eye = new Vec3(feet.x(), feet.y() + probe.eyeHeight(), feet.z());
        Box box = probe.box();
        double distance = MathUtil.distanceToBox(eye.x(), eye.y(), eye.z(),
                box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());

        data.handleAttack(new AttackUpdate(
                eye,
                probe.target(),
                box,
                distance,
                combat.timeSinceLastAttack(),
                combat.attacksThisTick(),
                probe.ping(),
                recentMovement(probe.insideVehicle(), movement, tick),
                probe.targetMovement(),
                Math.max(probe.reach(), clientReach(data)),
                clientTargetBox(data, attack.entityId())));
    }

    /**
     * The server side of an attack, {@code null} when vanilla would ignore it. Live only.
     */
    private Probes.@Nullable AttackProbe probe(Player attacker, int entityId, int tick) {
        Entity target = SpigotConversionUtil.getEntityById(attacker.getWorld(), entityId);
        if (!isAttackable(attacker, target)) {
            return null;
        }
        return new Probes.AttackProbe(target.getUniqueId(), Box.of(target.getBoundingBox()),
                Vec3.of(attacker.getLocation()), attacker.getEyeHeight(), attacker.getPing(), reach(attacker),
                attacker.isInsideVehicle(), targetMovement(target, tick));
    }

    private double targetMovement(Entity target, int tick) {
        Player controller = target instanceof Player player ? player : playerPassenger(target);
        if (controller != null) {
            PlayerData controllerData = dataManager.get(controller);
            if (controllerData != null) {
                return recentMovement(controller.isInsideVehicle(), controllerData.movement(), tick);
            }
        }
        // Horizontal only: a mob standing still still reports a small downward (gravity) velocity.
        Vector velocity = target.getVelocity();
        return MathUtil.hypot(velocity.getX(), velocity.getZ());
    }
}
