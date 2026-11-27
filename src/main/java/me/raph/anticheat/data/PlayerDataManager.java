package me.raph.anticheat.data;

import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.violation.Violation;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.util.Collection;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Owns the {@link PlayerData} of every online player.
 */
public final class PlayerDataManager {

    private final Map<UUID, PlayerData> players = new ConcurrentHashMap<>();
    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final Consumer<Violation> violationSink;
    private final CheckRegistry registry;

    private int secondsSinceDecay;

    public PlayerDataManager(Plugin plugin, Supplier<PluginConfig> config,
                             Consumer<Violation> violationSink, CheckRegistry registry) {
        this.plugin = plugin;
        this.config = config;
        this.violationSink = violationSink;
        this.registry = registry;
    }

    /**
     * Creates (or replaces) the data of {@code player}. Main thread only.
     */
    public PlayerData create(Player player) {
        PlayerData data = new PlayerData(player, plugin, config, violationSink, registry);
        data.refreshPermissions();
        data.exemptions().refresh(player);
        players.put(player.getUniqueId(), data);
        // TODO(decision): logged at info so leaks are easy to spot while testing; lower to debug once stable.
        plugin.getSLF4JLogger().info("Created data for {} ({} tracked)", player.getName(), players.size());
        return data;
    }

    /**
     * Drops the data of {@code player}.
     */
    public void remove(Player player) {
        players.remove(player.getUniqueId());
        plugin.getSLF4JLogger().info("Removed data for {} ({} tracked)", player.getName(), players.size());
    }

    public @Nullable PlayerData get(Player player) {
        return players.get(player.getUniqueId());
    }

    public @Nullable PlayerData get(UUID uuid) {
        return players.get(uuid);
    }

    public Collection<PlayerData> all() {
        return Collections.unmodifiableCollection(players.values());
    }

    /**
     * Whether the player with this UUID is running {@code /ac debug} on anyone, themselves included.
     * Such players are never punished, see {@link me.raph.anticheat.violation.PunishmentManager}.
     */
    public boolean isDebugViewer(UUID viewerId) {
        for (PlayerData data : players.values()) {
            if (data.hasDebugViewer(viewerId)) {
                return true;
            }
        }
        return false;
    }

    public int size() {
        return players.size();
    }

    public void clear() {
        players.clear();
    }

    /**
     * Called every tick: refreshes live exemptions, then dispatches the tick to the checks. Main thread only.
     */
    public void tick() {
        for (PlayerData data : players.values()) {
            data.exemptions().refresh(data.player());
            data.handleTick();
        }
    }

    /**
     * Called every second: refreshes cached permissions and runs VL decay at the configured interval. Main thread only.
     */
    public void secondTick() {
        PluginConfig current = config.get();
        boolean decay = ++secondsSinceDecay >= current.decayIntervalSeconds();
        if (decay) {
            secondsSinceDecay = 0;
        }
        for (PlayerData data : players.values()) {
            data.refreshPermissions();
            if (decay) {
                data.decay(current.decayAmount());
            }
        }
    }
}
