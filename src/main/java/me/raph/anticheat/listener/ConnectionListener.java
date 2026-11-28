package me.raph.anticheat.listener;

import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.violation.AlertManager;
import me.raph.anticheat.violation.PunishmentManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Creates player data on join and drops it on quit.
 */
public final class ConnectionListener implements Listener {

    private final PlayerDataManager dataManager;
    private final AlertManager alerts;
    private final PunishmentManager punishments;

    public ConnectionListener(PlayerDataManager dataManager, AlertManager alerts, PunishmentManager punishments) {
        this.dataManager = dataManager;
        this.alerts = alerts;
        this.punishments = punishments;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        dataManager.create(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        dataManager.remove(player);
        alerts.forget(player.getUniqueId());
        punishments.forget(player.getUniqueId());
        // A quitting staff member may still be the target of someone's debug session.
        for (PlayerData data : dataManager.all()) {
            data.stopDebug(player.getUniqueId());
        }
    }
}
