package me.raph.anticheat;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.command.AntiCheatCommand;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.listener.CombatListener;
import me.raph.anticheat.listener.ConnectionListener;
import me.raph.anticheat.listener.ExemptionListener;
import me.raph.anticheat.listener.MovementListener;
import me.raph.anticheat.listener.PacketCaptureListener;
import me.raph.anticheat.listener.PacketInputDispatcher;
import me.raph.anticheat.violation.AlertManager;
import me.raph.anticheat.violation.PunishmentManager;
import me.raph.anticheat.violation.ViolationHandler;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

/**
 * Plugin entry point. Only builds and wires the managers, no logic lives here.
 */
public final class AntiCheatPlugin extends JavaPlugin {

    private PlayerDataManager dataManager;
    private ViolationHandler violationHandler;
    private @Nullable PacketListenerCommon packetListener;

    @Override
    public void onEnable() {
        CheckRegistry registry = CheckRegistry.defaults();
        ConfigManager config = new ConfigManager(this, registry.ids());
        AlertManager alerts = new AlertManager(this, config::get);
        PunishmentManager punishments = new PunishmentManager(this, config::get,
                uuid -> dataManager != null && dataManager.isDebugViewer(uuid));
        violationHandler = new ViolationHandler(this, config::get, alerts, punishments);
        dataManager = new PlayerDataManager(this, config::get, violationHandler::handle, registry);

        MovementListener movement = new MovementListener(dataManager);
        PacketInputDispatcher packetInputs = new PacketInputDispatcher(dataManager, movement,
                new CombatListener(dataManager), getSLF4JLogger());

        PluginManager plugins = getServer().getPluginManager();
        plugins.registerEvents(new ConnectionListener(dataManager, alerts, punishments), this);
        plugins.registerEvents(movement, this);
        plugins.registerEvents(new ExemptionListener(dataManager), this);
        // PacketEvents is a separate plugin (plugin.yml depend), so its API is ready by now.
        packetListener = PacketEvents.getAPI().getEventManager()
                .registerListener(new PacketCaptureListener(dataManager), PacketListenerPriority.MONITOR);

        AntiCheatCommand command = new AntiCheatCommand(dataManager, alerts, config);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> event.registrar().register(command.build(), "AntiCheat management command"));

        // Players already online after a reload.
        for (Player player : getServer().getOnlinePlayers()) {
            dataManager.create(player);
        }

        getServer().getScheduler().runTaskTimer(this, () -> {
            // Packets first, so exemptions and tick checks see this tick's moves and attacks.
            packetInputs.tick();
            dataManager.tick();
        }, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, dataManager::secondTick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        // PacketEvents outlives this plugin: stop capturing before the data goes away.
        if (packetListener != null) {
            PacketEvents.getAPI().getEventManager().unregisterListener(packetListener);
            packetListener = null;
        }
        if (violationHandler != null) {
            violationHandler.shutdown();
        }
        if (dataManager != null) {
            dataManager.clear();
        }
    }
}
