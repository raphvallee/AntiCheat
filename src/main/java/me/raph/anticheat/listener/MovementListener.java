package me.raph.anticheat.listener;

import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.update.MoveUpdate;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.vehicle.VehicleMoveEvent;

/**
 * Turns Bukkit move events into {@link MoveUpdate}s.
 *
 * <p>Note: Paper only fires {@link PlayerMoveEvent} once the player moved more than about 0.06 blocks
 * (or turned more than 10 degrees) since the last event, so very slow moves are merged together.
 * A packet based listener (phase 7) removes that limitation without changing any check.
 */
public final class MovementListener implements Listener {

    private final PlayerDataManager dataManager;

    public MovementListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onMove(PlayerMoveEvent event) {
        // TODO(decision): rotation only events carry no movement, so they are not passed to checks.
        if (!event.hasChangedPosition()) {
            return;
        }
        Player player = event.getPlayer();
        PlayerData data = dataManager.get(player);
        if (data == null) {
            return;
        }
        data.exemptions().refresh(player);
        MoveUpdate update = data.movement().process(event.getFrom(), event.getTo(), Bukkit.getCurrentTick());
        data.handleMove(update);
        data.exemptions().consumeMove();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onVehicleMove(VehicleMoveEvent event) {
        Location from = event.getFrom();
        Location to = event.getTo();
        if (from.getWorld() != to.getWorld()) {
            return;
        }
        double length = from.distance(to);
        int tick = Bukkit.getCurrentTick();
        for (Entity passenger : event.getVehicle().getPassengers()) {
            if (passenger instanceof Player player) {
                PlayerData data = dataManager.get(player);
                if (data != null) {
                    data.movement().processVehicleMove(length, tick);
                }
            }
        }
    }
}
