package me.raph.anticheat.violation;

import me.raph.anticheat.config.CheckConfig;
import me.raph.anticheat.config.PluginConfig;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.List;
import java.util.NavigableMap;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Runs the configured console commands when a check's VL crosses a threshold.
 *
 * <p>Players for which {@code exempt} returns {@code true} (staff running {@code /ac debug}) are never
 * punished; their violations still alert and get logged.
 */
public final class PunishmentManager {

    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final Predicate<UUID> exempt;

    /**
     * @param exempt players that must never be punished right now, tested on every crossed threshold
     */
    public PunishmentManager(Plugin plugin, Supplier<PluginConfig> config, Predicate<UUID> exempt) {
        this.plugin = plugin;
        this.config = config;
        this.exempt = exempt;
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
        if (exempt.test(violation.playerId())) {
            plugin.getSLF4JLogger().info("Not punishing {} for {} at vl {}: they are using /ac debug",
                    violation.playerName(), violation.checkId(), AlertManager.formatVl(violation.vl()));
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
