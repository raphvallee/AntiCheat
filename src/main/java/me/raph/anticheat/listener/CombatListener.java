package me.raph.anticheat.listener;

import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.data.tracker.CombatTracker;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.update.AttackUpdate;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.util.MathUtil;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent.DamageCause;
import org.bukkit.util.Vector;

/**
 * Turns melee attacks by players into {@link AttackUpdate}s.
 */
public final class CombatListener implements Listener {

    private final PlayerDataManager dataManager;

    public CombatListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
    }

    private static double lastMoveLength(MovementTracker movement) {
        return MathUtil.length(movement.deltaX(), movement.deltaY(), movement.deltaZ());
    }

    // TODO(decision): cancelled attacks (protected regions, PvP off) are still checked, because the
    // client did send the hit and a reach cheat is still a reach cheat.
    @EventHandler(priority = EventPriority.MONITOR)
    public void onAttack(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof Player attacker) || event.getCause() != DamageCause.ENTITY_ATTACK) {
            return;
        }
        PlayerData data = dataManager.get(attacker);
        if (data == null) {
            return;
        }
        Entity target = event.getEntity();

        CombatTracker combat = data.combat();
        combat.process(target.getUniqueId(), System.currentTimeMillis(), attacker.getServer().getCurrentTick());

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
                lastMoveLength(data.movement()),
                targetMovement(target)));
    }

    private double targetMovement(Entity target) {
        if (target instanceof Player player) {
            PlayerData targetData = dataManager.get(player);
            if (targetData != null) {
                return lastMoveLength(targetData.movement());
            }
        }
        // Horizontal only: a mob standing still still reports a small downward (gravity) velocity.
        Vector velocity = target.getVelocity();
        return MathUtil.hypot(velocity.getX(), velocity.getZ());
    }
}
