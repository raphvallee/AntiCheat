package me.raph.anticheat.violation;

import me.raph.anticheat.config.PluginConfig;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Runs the configured console commands when a check's VL crosses a threshold.
 *
 * <p>Players for which {@code exempt} returns {@code true} (staff running {@code /ac debug}) are not
 * punished while it lasts; thresholds they cross meanwhile are owed and run on their next flag after it.
 *
 * <p>Players for which {@code bypassing} returns {@code true} ({@code /ac bypass}) are never punished for
 * what they do while it is on, not even later. Both still alert and get logged.
 */
public final class PunishmentManager {

    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final Predicate<UUID> exempt;
    private final Predicate<UUID> bypassing;
    private final Map<UUID, Map<String, Double>> owed = new ConcurrentHashMap<>();
    private volatile Consumer<Violation> beforePunish = violation -> {
    };

    /**
     * @param exempt    players that must not be punished right now, but owe what they cross meanwhile
     * @param bypassing players whose violations are never punished, now or later
     */
    public PunishmentManager(Plugin plugin, Supplier<PluginConfig> config,
                             Predicate<UUID> exempt, Predicate<UUID> bypassing) {
        this.plugin = plugin;
        this.config = config;
        this.exempt = exempt;
        this.bypassing = bypassing;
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
        if (bypassing.test(violation.playerId())) {
            if (!crossedThresholds(thresholds, violation.previousVl(), violation.vl()).isEmpty()) {
                plugin.getSLF4JLogger().info("Not punishing {} for {} at vl {}: they are using /ac bypass",
                        violation.playerName(), violation.checkId(), AlertManager.formatVl(violation.vl()));
            }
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
        try {
            beforePunish.accept(violation);
        } catch (RuntimeException e) {
            plugin.getSLF4JLogger().error("Could not prepare the punishment of {}", violation.playerName(), e);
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

    /**
     * Runs before the commands of a punishment (a kick would end the player's data): the flight recorder saves
     * the last seconds of a buffered player there.
     */
    public void setBeforePunish(Consumer<Violation> hook) {
        this.beforePunish = hook;
    }

    public void forget(UUID player) {
        owed.remove(player);
    }
}
