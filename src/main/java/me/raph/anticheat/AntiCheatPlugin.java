package me.raph.anticheat;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.settings.PacketEventsSettings;
import io.github.retrooper.packetevents.factory.spigot.SpigotPacketEventsBuilder;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.api.OutcomeEvent;
import me.raph.anticheat.capture.CaptureApi;
import me.raph.anticheat.capture.CaptureManager;
import me.raph.anticheat.capture.ConsentListener;
import me.raph.anticheat.capture.Keyframes;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.command.AntiCheatCommand;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.gui.GuiManager;
import me.raph.anticheat.integration.grim.GrimIntegration;
import me.raph.anticheat.integration.grim.GrimStatus;
import me.raph.anticheat.listener.*;
import me.raph.anticheat.network.ConnectionManager;
import me.raph.anticheat.profile.Profiler;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.util.MainThread;
import me.raph.anticheat.violation.AlertManager;
import me.raph.anticheat.violation.PunishmentManager;
import me.raph.anticheat.violation.ViolationHandler;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * Plugin entry point. Only builds and wires the managers, no logic lives here.
 */
public final class AntiCheatPlugin extends JavaPlugin {

    private PlayerDataManager dataManager;
    private ViolationHandler violationHandler;
    private @Nullable GrimIntegration grim;
    private GuiManager gui;
    private @Nullable CaptureManager capture;
    private final List<PacketListenerCommon> packetListeners = new ArrayList<>();

    @Override
    public void onLoad() {
        // PacketEvents is bundled (relocated, see build.gradle.kts): this plugin owns its own instance, apart from
        // any other plugin's copy, so it never depends on the version a server has installed.
        PacketEvents.setAPI(SpigotPacketEventsBuilder.build(this, new PacketEventsSettings().checkForUpdates(false)));
        PacketEvents.getAPI().load();
    }

    @Override
    public void onEnable() {
        boolean reloaded = ServerReload.detect();
        PacketEvents.getAPI().init();
        CheckRegistry registry = CheckRegistry.defaults();
        ConfigManager config = new ConfigManager(this, registry.ids());
        AlertManager alerts = new AlertManager(this, config::get);
        PunishmentManager punishments = new PunishmentManager(this, config::get,
                uuid -> dataManager != null && dataManager.isDebugViewer(uuid),
                uuid -> dataManager != null && dataManager.isBypassing(uuid));
        violationHandler = new ViolationHandler(this, config::get, alerts, punishments);
        ConnectionManager connections = new ConnectionManager();
        Profiler profiler = new Profiler();
        dataManager = new PlayerDataManager(this, config::get, violationHandler::handle, registry, connections);
        dataManager.setProfiler(profiler);
        // Before any player data is created, so recovery of crashed traces runs before new recordings start.
        CaptureManager capture = new CaptureManager(this, config::get, config::yaml, dataManager, alerts,
                getDataFolder().toPath().resolve("traces"));
        this.capture = capture;
        capture.start();
        dataManager.setJoinHook(capture);
        dataManager.setOutcomeListener((data, outcome) -> getServer().getPluginManager().callEvent(
                new OutcomeEvent(data.player(), outcome, data.server().sink() != null)));
        getServer().getServicesManager().register(AntiCheatApi.class, new CaptureApi(capture, profiler), this,
                ServicePriority.Normal);

        MovementListener movement = new MovementListener(dataManager);
        PacketInputDispatcher packetInputs = new PacketInputDispatcher(dataManager, movement,
                new CombatListener(dataManager), config::get, getSLF4JLogger(), profiler);
        capture.setKeyframes(new Keyframes(dataManager, packetInputs));
        alerts.setButtons(capture::falsePositiveButton);
        punishments.setBeforePunish(capture::punished);

        PluginManager plugins = getServer().getPluginManager();
        plugins.registerEvents(new ConnectionListener(dataManager, alerts, punishments), this);
        plugins.registerEvents(movement, this);
        plugins.registerEvents(new ExemptionListener(dataManager), this);
        plugins.registerEvents(new TransactionListener(dataManager), this);
        plugins.registerEvents(new ConsentListener(capture, config::get, getSLF4JLogger()), this);
        plugins.registerEvents(new TagReloadListener(), this);
        packetListeners.add(PacketEvents.getAPI().getEventManager().registerListener(
                new PacketLimiterListener(this, connections, config::get, player -> {
                    PlayerData data = dataManager.get(player);
                    if (data != null) {
                        data.outcome(new Outcome(Outcome.Kind.KICK, "", 0.0, "packet limit",
                                System.currentTimeMillis()));
                    }
                }), PacketListenerPriority.LOWEST));
        packetListeners.add(PacketEvents.getAPI().getEventManager().registerListener(
                new PacketCaptureListener(connections, config::get, profiler), PacketListenerPriority.MONITOR));

        // Optional: GrimAC is a soft dependency, so it is enabled by now when installed. Without the supported
        // release, no Grim class is ever loaded.
        GrimIntegration grim = GrimIntegration.start(this, connections, config::get, reloaded,
                (player, check, vl, verbose) -> MainThread.run(this,
                        () -> capture.witness(player, "Grim", check, vl, verbose)));
        this.grim = grim;
        dataManager.setPredictionAvailable(grim.isRunning());

        gui = new GuiManager(this, dataManager, alerts, config, registry, capture);
        plugins.registerEvents(new MenuListener(gui), this);

        AntiCheatCommand command = new AntiCheatCommand(this, dataManager, alerts, config, gui, grim::status,
                capture);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> event.registrar().register(command.build(), "AntiCheat management command"));

        // Players already online after a reload.
        for (Player player : getServer().getOnlinePlayers()) {
            PlayerData data = dataManager.create(player);
            if (grim.status().state() == GrimStatus.State.LIMITED) {
                // Grim no longer simulates them until they rejoin: let checks use their own logic.
                data.setPredictionAvailable(false);
            }
        }
        if (grim.status().causedByReload()) {
            warnReload(grim.status());
        }

        getServer().getScheduler().runTaskTimer(this, () -> {
            // Packets first, so exemptions and tick checks see this tick's moves and attacks.
            long begin = profiler.begin();
            packetInputs.tick();
            long drained = profiler.end(Profiler.DRAIN, begin);
            dataManager.tick();
            profiler.serverTick(begin, profiler.end(Profiler.TICK, drained), dataManager.size());
        }, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, () -> {
            dataManager.secondTick();
            gui.tick();
        }, 20L, 20L);
    }

    /**
     * A reload limited or turned off the Grim bridge: say it loudly, in the console and to staff, until a restart.
     */
    private void warnReload(GrimStatus status) {
        String what = status.state() == GrimStatus.State.OFF ? "OFF" : "LIMITED";
        getSLF4JLogger().warn("************************************************************************");
        getSLF4JLogger().warn("* SERVER RELOAD DETECTED: the Grim integration is {} until a restart.", what);
        getSLF4JLogger().warn("* {}", status.detail());
        getSLF4JLogger().warn("* Do not use /reload with Grim: restart the server instead.");
        getSLF4JLogger().warn("************************************************************************");
        GrimReloadWarning warning = new GrimReloadWarning(status);
        getServer().getPluginManager().registerEvents(warning, this);
        warning.warnOnline(getServer());
    }

    @Override
    public void onDisable() {
        getServer().getServicesManager().unregisterAll(this);
        // Stop capturing before the data goes away.
        for (PacketListenerCommon listener : packetListeners) {
            PacketEvents.getAPI().getEventManager().unregisterListener(listener);
        }
        packetListeners.clear();
        if (grim != null) {
            grim.stop();
            grim = null;
        }
        if (gui != null) {
            gui.closeAll();
        }
        if (violationHandler != null) {
            violationHandler.shutdown();
        }
        if (dataManager != null) {
            // Ends every recording, each with the keep rule.
            dataManager.clear();
        }
        if (capture != null) {
            capture.close();
            capture = null;
        }
        // Our own instance: removes its injection from every player's channel.
        PacketEvents.getAPI().terminate();
    }
}
