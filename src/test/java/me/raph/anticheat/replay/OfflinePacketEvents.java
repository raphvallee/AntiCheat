package me.raph.anticheat.replay;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.PacketEventsAPI;
import com.github.retrooper.packetevents.injector.ChannelInjector;
import com.github.retrooper.packetevents.manager.player.PlayerManager;
import com.github.retrooper.packetevents.manager.protocol.ProtocolManager;
import com.github.retrooper.packetevents.manager.server.ServerManager;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.netty.NettyManager;
import io.github.retrooper.packetevents.impl.netty.NettyManagerImpl;

/**
 * A PacketEvents instance without a server, for the replay tools and tests: enough for the registries (item, entity
 * and potion types, block states, item components) and chunk sections that traces decode into. Anything touching a
 * connection fails.
 */
public final class OfflinePacketEvents extends PacketEventsAPI<Object> {

    /**
     * The server version traces are decoded for.
     */
    public static final ServerVersion VERSION = ServerVersion.V_26_3;

    private static boolean installed;

    private final NettyManager netty = new NettyManagerImpl();

    private OfflinePacketEvents() {
    }

    /**
     * Installs the offline instance unless one is already there. Idempotent.
     */
    public static synchronized void install() {
        if (installed || PacketEvents.getAPI() != null) {
            installed = true;
            return;
        }
        PacketEvents.setAPI(new OfflinePacketEvents());
        installed = true;
    }

    @Override
    public boolean isLoaded() {
        return true;
    }

    @Override
    public void init() {
    }

    @Override
    public boolean isInitialized() {
        return true;
    }

    @Override
    public boolean isTerminated() {
        return false;
    }

    @Override
    public Object getPlugin() {
        return this;
    }

    @Override
    public ServerManager getServerManager() {
        return () -> VERSION;
    }

    @Override
    public ProtocolManager getProtocolManager() {
        throw new UnsupportedOperationException("No connections offline");
    }

    @Override
    public PlayerManager getPlayerManager() {
        throw new UnsupportedOperationException("No players offline");
    }

    @Override
    public NettyManager getNettyManager() {
        return netty;
    }

    @Override
    public ChannelInjector getInjector() {
        throw new UnsupportedOperationException("No injector offline");
    }
}
