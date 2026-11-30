package me.raph.anticheat.listener;

import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.update.MoveUpdate;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.vehicle.VehicleMoveEvent;

/**
 * Turns movement into {@link MoveUpdate}s: client move packets, handed over in order by
 * {@link PacketInputDispatcher}, and Bukkit vehicle moves (riders send no position).
 *
 * <p>Every move packet with a position becomes one update, so checks see each client tick. Bukkit's
 * {@code PlayerMoveEvent} merged moves shorter than about 0.06 blocks.
 */
public final class MovementListener implements Listener {

    private final PlayerDataManager dataManager;

    public MovementListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
    }

    /**
     * One client move, measured from the tracker's baseline. Main thread only; the caller makes sure the tracker
     * has a baseline and no teleport is pending.
     */
    void handleMove(PlayerData data, PacketInput.Move move) {
        data.exemptions().refresh(data.player());
        MoveUpdate update = data.movement().process(move.position(), move.onGround(), Bukkit.getCurrentTick());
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
