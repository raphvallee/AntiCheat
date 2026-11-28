package me.raph.anticheat.listener;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.data.tracker.CombatTracker;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.update.AttackUpdate;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.util.MathUtil;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.util.Vector;
import org.jspecify.annotations.Nullable;

/**
 * Turns melee attacks by players into {@link AttackUpdate}s.
 */
public final class CombatListener implements Listener {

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

    // TODO(decision): cancelled attacks (protected regions, PvP off) are still checked, because the
    // client did send the hit and a reach cheat is still a reach cheat.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAttack(PrePlayerAttackEntityEvent event) {
        if (!event.willAttack()) {
            return;
        }
        Player attacker = event.getPlayer();
        PlayerData data = dataManager.get(attacker);
        if (data == null) {
            return;
        }
        Entity target = event.getAttacked();
        int tick = attacker.getServer().getCurrentTick();

        CombatTracker combat = data.combat();
        combat.process(target.getUniqueId(), System.currentTimeMillis(), tick);

        Location eye = attacker.getEyeLocation();
        Box box = Box.of(target.getBoundingBox());
        double distance = MathUtil.distanceToBox(eye.getX(), eye.getY(), eye.getZ(),
                box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());

        data.handleAttack(new AttackUpdate(
                Vec3.of(eye),
                target.getUniqueId(),
                box,
                distance,
                combat.timeSinceLastAttack(),
                combat.attacksThisTick(),
                attacker.getPing(),
                recentMovement(attacker, data, tick),
                targetMovement(target, tick),
                reach(attacker)));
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

    private static @Nullable Player playerPassenger(Entity vehicle) {
        for (Entity passenger : vehicle.getPassengers()) {
            if (passenger instanceof Player player) {
                return player;
            }
        }
        return null;
    }
}
