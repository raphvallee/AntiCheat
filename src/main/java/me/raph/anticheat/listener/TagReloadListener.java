package me.raph.anticheat.listener;

import io.papermc.paper.event.server.ServerResourcesReloadedEvent;
import me.raph.anticheat.util.BlockKinds;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Forgets the cached block kinds when the server reloads its resources, since a datapack can change which blocks a
 * tag holds.
 */
public final class TagReloadListener implements Listener {

    @EventHandler(priority = EventPriority.MONITOR)
    public void onResourcesReloaded(ServerResourcesReloadedEvent event) {
        BlockKinds.clear();
    }
}
