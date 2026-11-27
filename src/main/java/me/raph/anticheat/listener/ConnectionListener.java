package me.raph.anticheat.listener;

import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.violation.AlertManager;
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

    private static final long JOIN_EXEMPT_MS = 3000L;

    private final PlayerDataManager dataManager;
    private final AlertManager alerts;

    public ConnectionListener(PlayerDataManager dataManager, AlertManager alerts) {
        this.dataManager = dataManager;
        this.alerts = alerts;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent event) {
        PlayerData data = dataManager.create(event.getPlayer());
        data.exemptions().exempt(ExemptType.JOIN, JOIN_EXEMPT_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        dataManager.remove(player);
        alerts.forget(player.getUniqueId());
        // A quitting staff member may still be the target of someone's debug session.
        for (PlayerData data : dataManager.all()) {
            data.stopDebugFor(player);
        }
    }
}
