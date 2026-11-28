package me.raph.anticheat;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.command.AntiCheatCommand;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.listener.CombatListener;
import me.raph.anticheat.listener.ConnectionListener;
import me.raph.anticheat.listener.ExemptionListener;
import me.raph.anticheat.listener.MovementListener;
import me.raph.anticheat.violation.AlertManager;
import me.raph.anticheat.violation.PunishmentManager;
import me.raph.anticheat.violation.ViolationHandler;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Plugin entry point. Only builds and wires the managers, no logic lives here.
 */
public final class AntiCheatPlugin extends JavaPlugin {

    private PlayerDataManager dataManager;
    private ViolationHandler violationHandler;

    @Override
    public void onEnable() {
        CheckRegistry registry = CheckRegistry.defaults();
        ConfigManager config = new ConfigManager(this, registry.ids());
        AlertManager alerts = new AlertManager(this, config::get);
        PunishmentManager punishments = new PunishmentManager(this, config::get,
                uuid -> dataManager != null && dataManager.isDebugViewer(uuid));
        violationHandler = new ViolationHandler(this, config::get, alerts, punishments);
        dataManager = new PlayerDataManager(this, config::get, violationHandler::handle, registry);

        PluginManager plugins = getServer().getPluginManager();
        plugins.registerEvents(new ConnectionListener(dataManager, alerts, punishments), this);
        plugins.registerEvents(new MovementListener(dataManager), this);
        plugins.registerEvents(new CombatListener(dataManager), this);
        plugins.registerEvents(new ExemptionListener(dataManager), this);

        AntiCheatCommand command = new AntiCheatCommand(dataManager, alerts, config);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> event.registrar().register(command.build(), "AntiCheat management command"));

        // Players already online after a reload.
        for (Player player : getServer().getOnlinePlayers()) {
            dataManager.create(player);
        }

        getServer().getScheduler().runTaskTimer(this, dataManager::tick, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, dataManager::secondTick, 20L, 20L);
    }

    @Override
    public void onDisable() {
        if (violationHandler != null) {
            violationHandler.shutdown();
        }
        if (dataManager != null) {
            dataManager.clear();
        }
    }
}
