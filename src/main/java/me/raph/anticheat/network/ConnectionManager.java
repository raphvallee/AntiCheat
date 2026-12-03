package me.raph.anticheat.network;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.protocol.player.User;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Every {@link PlayerConnection}, by player UUID. Thread safe.
 *
 * <p>A connection belongs to one PacketEvents {@link User} (one network channel): a player reconnecting gets a new
 * one, and a late packet of the old channel can never land in the new connection.
 */
public final class ConnectionManager {

    private final Map<UUID, PlayerConnection> connections = new ConcurrentHashMap<>();

    private static @Nullable User userOf(Player player) {
        try {
            return PacketEvents.getAPI() == null ? null : PacketEvents.getAPI().getPlayerManager().getUser(player);
        } catch (RuntimeException | LinkageError e) {
            // No PacketEvents at all (unit tests): a connection without network, nothing is ever captured.
            return null;
        }
    }

    /**
     * The connection of {@code user}, created on first use. Netty thread. {@code null} while the UUID is unknown.
     */
    public @Nullable PlayerConnection get(User user) {
        UUID uuid = user.getUUID();
        if (uuid == null) {
            return null;
        }
        PlayerConnection connection = connections.get(uuid);
        if (connection != null && connection.user() == user) {
            return connection;
        }
        return connections.compute(uuid,
                (key, old) -> old != null && old.user() == user ? old : new PlayerConnection(user));
    }

    /**
     * The current connection of the player with this UUID, or {@code null}. Any thread. Never creates one: used by
     * integrations, which only hand inputs to players the framework already tracks.
     */
    public @Nullable PlayerConnection get(UUID uuid) {
        return connections.get(uuid);
    }

    /**
     * The connection of a player who just joined, created if no packet was captured for them yet (for example
     * after a plugin reload). Main thread.
     */
    public PlayerConnection attach(Player player) {
        PlayerConnection existing = connections.get(player.getUniqueId());
        User user = userOf(player);
        if (existing != null && (user == null || existing.user() == user)) {
            return existing;
        }
        PlayerConnection created = new PlayerConnection(user);
        connections.put(player.getUniqueId(), created);
        return created;
    }

    /**
     * Forgets the connection of {@code user}'s channel, if it is still the current one.
     */
    public void remove(User user) {
        UUID uuid = user.getUUID();
        if (uuid != null) {
            connections.computeIfPresent(uuid, (key, old) -> old.user() == user ? null : old);
        }
    }

    /**
     * Forgets {@code connection} if it is still the current one of {@code uuid}.
     */
    public void remove(UUID uuid, PlayerConnection connection) {
        connections.remove(uuid, connection);
    }

    public int size() {
        return connections.size();
    }

    public void clear() {
        connections.clear();
    }
}
