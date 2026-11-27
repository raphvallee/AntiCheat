package me.raph.anticheat.config;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import org.bukkit.configuration.ConfigurationSection;
import org.slf4j.Logger;

/**
 * Typed, immutable view of {@code config.yml}. A new instance is built on every reload.
 *
 * @param alertFormat           alert message with {@code &} colour codes and {@code %player%},
 *                              {@code %check%}, {@code %vl%}, {@code %debug%} placeholders
 * @param alertCooldownMs       minimum time between two alerts for the same player and check
 * @param decayIntervalSeconds  how often VL decays
 * @param decayAmount           VL removed from every check at each decay
 * @param logToFile             whether violations are appended to {@code violations.log}
 * @param checks                per-check settings by check id
 */
public record PluginConfig(
        String alertFormat,
        long alertCooldownMs,
        int decayIntervalSeconds,
        double decayAmount,
        boolean logToFile,
        Map<String, CheckConfig> checks
) {

    public static final String DEFAULT_ALERT_FORMAT = "&c[AC] &f%player% &7failed &c%check% &7(x%vl%) &8%debug%";

    public PluginConfig {
        checks = Map.copyOf(checks);
    }

    /** Settings of {@code checkId}, or {@link CheckConfig#DEFAULT} when it has no section. */
    public CheckConfig check(String checkId) {
        return checks.getOrDefault(checkId, CheckConfig.DEFAULT);
    }

    /** Built-in defaults with no per-check settings. Mostly for tests. */
    public static PluginConfig defaults() {
        return new PluginConfig(DEFAULT_ALERT_FORMAT, 500L, 1, 0.25, true, Map.of());
    }

    /** Reads the root section of {@code config.yml}. Invalid entries are logged and skipped. */
    public static PluginConfig load(ConfigurationSection root, Logger logger) {
        String format = root.getString("alerts.format", DEFAULT_ALERT_FORMAT);
        long cooldown = Math.max(0L, root.getLong("alerts.cooldown-ms", 500L));
        int interval = Math.max(1, root.getInt("violation-decay.interval-seconds", 1));
        double amount = Math.max(0.0, root.getDouble("violation-decay.amount", 0.25));
        boolean logToFile = root.getBoolean("logging.file", true);

        Map<String, CheckConfig> checks = new HashMap<>();
        ConfigurationSection checksSection = root.getConfigurationSection("checks");
        if (checksSection != null) {
            for (String checkId : checksSection.getKeys(false)) {
                ConfigurationSection section = checksSection.getConfigurationSection(checkId);
                if (section == null) {
                    logger.warn("Ignoring checks.{}: expected a section", checkId);
                    continue;
                }
                checks.put(checkId, loadCheck(checkId, section, logger));
            }
        }
        return new PluginConfig(format, cooldown, interval, amount, logToFile, checks);
    }

    private static CheckConfig loadCheck(String checkId, ConfigurationSection section, Logger logger) {
        boolean enabled = section.getBoolean("enabled", true);
        TreeMap<Integer, List<String>> punishments = new TreeMap<>();
        ConfigurationSection punishSection = section.getConfigurationSection("punishments");
        if (punishSection != null) {
            for (String key : punishSection.getKeys(false)) {
                int threshold;
                try {
                    threshold = Integer.parseInt(key.trim());
                } catch (NumberFormatException e) {
                    logger.warn("Ignoring checks.{}.punishments.{}: the key must be a whole VL number", checkId, key);
                    continue;
                }
                // Accept a single command or a list of commands.
                List<String> commands = new ArrayList<>();
                if (punishSection.isList(key)) {
                    commands.addAll(punishSection.getStringList(key));
                } else {
                    String command = punishSection.getString(key);
                    if (command != null && !command.isBlank()) {
                        commands.add(command);
                    }
                }
                if (!commands.isEmpty()) {
                    punishments.put(threshold, commands);
                }
            }
        }
        return new CheckConfig(enabled, punishments);
    }
}
