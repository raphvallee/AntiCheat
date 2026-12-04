package me.raph.anticheat.listener;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.protocol.ConnectionState;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.network.ConnectionManager;
import me.raph.anticheat.network.PlayerConnection;
import me.raph.anticheat.util.MainThread;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Crash protection: a client sending more packets per second than {@code framework.packet-limit} allows has the
 * extra packets cancelled (the server never processes them) and is kicked.
 *
 * <p>Registered at {@code LOWEST} so it runs before every other listener, the anticheat's capture included. Runs on
 * the player's Netty thread; the kick is scheduled on the main thread.
 */
public final class PacketLimiterListener implements PacketListener {

    private final Plugin plugin;
    private final ConnectionManager connections;
    private final Supplier<PluginConfig> config;
    private final Consumer<Player> beforeKick;

    /**
     * @param beforeKick called on the main thread just before a player is kicked (a recording notes the kick)
     */
    public PacketLimiterListener(Plugin plugin, ConnectionManager connections, Supplier<PluginConfig> config,
                                 Consumer<Player> beforeKick) {
        this.plugin = plugin;
        this.connections = connections;
        this.config = config;
        this.beforeKick = beforeKick;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.getConnectionState() != ConnectionState.PLAY) {
            return;
        }
        int limit = config.get().framework().maxPacketsPerSecond();
        if (limit <= 0) {
            return;
        }
        PlayerConnection connection = connections.get(event.getUser());
        if (connection == null) {
            return;
        }
        if (connection.isLimitExceeded()) {
            event.setCancelled(true);
            return;
        }
        int count = connection.countPacket(System.nanoTime());
        if (count <= limit) {
            return;
        }
        event.setCancelled(true);
        if (connection.markLimitExceeded()) {
            UUID uuid = event.getUser().getUUID();
            String name = event.getUser().getName();
            String message = config.get().framework().packetLimitKickMessage();
            plugin.getSLF4JLogger().warn("Kicking {}: more than {} packets in one second", name, limit);
            MainThread.run(plugin, () -> {
                Player player = uuid == null ? null : plugin.getServer().getPlayer(uuid);
                if (player != null) {
                    beforeKick.accept(player);
                    player.kick(Component.text(message));
                }
            });
        }
    }
}
