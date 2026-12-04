package me.raph.anticheat.agent;

import me.raph.anticheat.line.Driver;
import me.raph.anticheat.line.Line;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.DisconnectedScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.multiplayer.JoinMultiplayerScreen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.resolver.ServerAddress;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Line's client agent (section 4.4): joins the Line server, plays every lane, and quits when the server sends it
 * away ("line finished") or stops.
 *
 * <p>The client starts with {@code --quickPlayMultiplayer}, usually before the server is up: until it has joined
 * once, it tries again every {@link #RETRY_MILLIS}, and gives up after {@code line.join-timeout-seconds} (a system
 * property, 600 by default). The address is the {@code line.server} system property.
 */
public final class LineAgent implements ClientModInitializer {

    private static final Logger LOGGER = LoggerFactory.getLogger("LineAgent");
    private static final long RETRY_MILLIS = 3_000L;
    /**
     * Ticks without a player, once joined, before the agent decides the session is over.
     */
    private static final int GONE_TICKS = 40;

    private final Driver driver = new Driver(Line.standard());
    private final String address = System.getProperty("line.server", "127.0.0.1:25567");
    private final long deadline = System.currentTimeMillis()
            + Long.getLong("line.join-timeout-seconds", 600L) * 1000L;
    private volatile boolean joined;
    private long nextRetry = System.currentTimeMillis() + RETRY_MILLIS;
    private int gone;
    private boolean quitting;

    @Override
    public void onInitializeClient() {
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> {
            if (!joined) {
                LOGGER.info("Joined the Line server at {}", address);
            }
            joined = true;
        });
        ClientTickEvents.START_CLIENT_TICK.register(this::tick);
        WatchMode.register();
    }

    private void tick(Minecraft minecraft) {
        if (quitting) {
            return;
        }
        Screen screen = minecraft.gui.screen();
        if (minecraft.player != null && minecraft.level != null) {
            gone = 0;
            if (screen instanceof PauseScreen) {
                // pauseOnLostFocus is off, but a pause screen can still open (the escape key): keep playing.
                minecraft.gui.setScreen(null);
                screen = null;
            }
            if (screen == null) {
                driver.tick(new Game(minecraft));
            }
            return;
        }
        if (joined) {
            if (screen instanceof DisconnectedScreen || ++gone >= GONE_TICKS) {
                LOGGER.info("Left the Line server, quitting");
                quit(minecraft);
            }
            return;
        }
        long now = System.currentTimeMillis();
        if (now > deadline) {
            LOGGER.error("Could not join the Line server at {} in time, quitting", address);
            quit(minecraft);
            return;
        }
        boolean idle = screen instanceof DisconnectedScreen || screen instanceof TitleScreen
                || screen instanceof JoinMultiplayerScreen;
        if (idle && now >= nextRetry) {
            nextRetry = now + RETRY_MILLIS;
            LOGGER.info("Connecting to the Line server at {}", address);
            ConnectScreen.startConnecting(new TitleScreen(), minecraft, ServerAddress.parseString(address),
                    new ServerData("Line", address, ServerData.Type.OTHER), true, null);
        }
    }

    private void quit(Minecraft minecraft) {
        quitting = true;
        minecraft.stop();
    }
}
