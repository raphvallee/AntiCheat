package me.raph.anticheat.violation;

import me.raph.anticheat.config.CheckConfig;
import me.raph.anticheat.config.PluginConfig;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.List;
import java.util.NavigableMap;
import java.util.function.Supplier;

/**
 * Runs the configured console commands when a check's VL crosses a threshold.
 */
public final class PunishmentManager {

    private final Plugin plugin;
    private final Supplier<PluginConfig> config;

    public PunishmentManager(Plugin plugin, Supplier<PluginConfig> config) {
        this.plugin = plugin;
        this.config = config;
    }

    /**
     * Thresholds {@code t} with {@code previousVl < t <= vl}, that is the ones this violation went past.
     */
    static <T> NavigableMap<Integer, T> crossedThresholds(NavigableMap<Integer, T> thresholds,
                                                          double previousVl, double vl) {
        int from = (int) Math.floor(previousVl);
        int to = (int) Math.floor(vl);
        if (thresholds.isEmpty() || to <= from) {
            return Collections.emptyNavigableMap();
        }
        return thresholds.subMap(from, false, to, true);
    }

    /**
     * Runs the commands of every threshold crossed by {@code violation}. Main thread only.
     */
    public void handle(Violation violation) {
        if (violation.experimental()) {
            return; // Experimental checks only alert.
        }
        CheckConfig check = config.get().check(violation.checkId());
        NavigableMap<Integer, List<String>> crossed =
                crossedThresholds(check.punishments(), violation.previousVl(), violation.vl());
        if (crossed.isEmpty()) {
            return;
        }
        CommandSender console = plugin.getServer().getConsoleSender();
        for (List<String> commands : crossed.values()) {
            for (String command : commands) {
                String resolved = command
                        .replace("%player%", violation.playerName())
                        .replace("%check%", violation.checkId())
                        .replace("%vl%", AlertManager.formatVl(violation.vl()));
                try {
                    plugin.getServer().dispatchCommand(console, resolved);
                } catch (RuntimeException e) {
                    plugin.getSLF4JLogger().error("Punishment command failed: {}", resolved, e);
                }
            }
        }
    }
}
