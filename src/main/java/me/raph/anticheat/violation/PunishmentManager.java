package me.raph.anticheat.violation;

import me.raph.anticheat.config.PluginConfig;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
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
    private final Map<UUID, Map<String, Double>> owed = new ConcurrentHashMap<>();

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

    <T> NavigableMap<Integer, T> due(Violation violation, NavigableMap<Integer, T> thresholds, boolean exempt) {
        UUID player = violation.playerId();
        String check = violation.checkId();
        if (exempt) {
            if (!crossedThresholds(thresholds, violation.previousVl(), violation.vl()).isEmpty()) {
                owed.computeIfAbsent(player, id -> new ConcurrentHashMap<>())
                    .merge(check, violation.previousVl(), Math::min);
            }
            return Collections.emptyNavigableMap();
        }
        double from = violation.previousVl();
        Map<String, Double> playerOwed = owed.get(player);
        if (playerOwed != null) {
            Double owedFrom = playerOwed.remove(check);
            if (owedFrom != null) {
                from = Math.min(from, owedFrom);
            }
            if (playerOwed.isEmpty()) {
                owed.remove(player, playerOwed);
            }
        }
        return crossedThresholds(thresholds, from, violation.vl());
    }

    /**
     * Runs the commands of every threshold crossed by {@code violation}. Main thread only.
     */
    public void handle(Violation violation) {
        if (violation.experimental()) {
            return; // Experimental checks only alert.
        }
        NavigableMap<Integer, List<String>> thresholds = config.get().check(violation.checkId()).punishments();
        if (thresholds.isEmpty()) {
            return;
        }
        boolean isExempt = exempt.test(violation.playerId());
        NavigableMap<Integer, List<String>> due = due(violation, thresholds, isExempt);
        if (isExempt && !crossedThresholds(thresholds, violation.previousVl(), violation.vl()).isEmpty()) {
            plugin.getSLF4JLogger().info("Not punishing {} for {} at vl {} yet: they are using /ac debug",
                    violation.playerName(), violation.checkId(), AlertManager.formatVl(violation.vl()));
        }
        if (due.isEmpty()) {
            return;
        }
        CommandSender console = plugin.getServer().getConsoleSender();
        for (List<String> commands : due.values()) {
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

    public void forget(UUID player) {
        owed.remove(player);
    }
}
