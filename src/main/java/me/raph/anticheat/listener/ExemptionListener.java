package me.raph.anticheat.listener;

import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.player.PlayerVelocityEvent;

/**
 * Sets timed exemptions for events that move the player without them asking for it.
 */
public final class ExemptionListener implements Listener {

    private static final long TELEPORT_MS = 1000L;
    private static final long VELOCITY_MS = 1500L;
    private static final long GAMEMODE_MS = 1000L;
    private static final long WORLD_CHANGE_MS = 1000L;

    private final PlayerDataManager dataManager;

    public ExemptionListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        exempt(event.getPlayer(), ExemptType.TELEPORT, TELEPORT_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        exempt(event.getPlayer(), ExemptType.TELEPORT, TELEPORT_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent event) {
        exempt(event.getPlayer(), ExemptType.VELOCITY, VELOCITY_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        exempt(event.getPlayer(), ExemptType.GAMEMODE, GAMEMODE_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        exempt(event.getPlayer(), ExemptType.WORLD_CHANGE, WORLD_CHANGE_MS);
    }

    private void exempt(Player player, ExemptType type, long millis) {
        PlayerData data = dataManager.get(player);
        if (data != null) {
            data.exemptions().exempt(type, millis);
        }
    }
}
