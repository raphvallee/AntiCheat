package me.raph.anticheat.config;

import org.bukkit.configuration.ConfigurationSection;

import java.util.*;

/**
 * Typed, immutable view of {@code config.yml}. A new instance is built on every reload.
 *
 * @param alertFormat          alert message with {@code &} colour codes and {@code %player%},
 *                             {@code %check%}, {@code %vl%}, {@code %debug%} placeholders
 * @param alertCooldownMs      minimum time between two alerts for the same player and check
 * @param decayIntervalSeconds how often VL decays
 * @param decayAmount          VL removed from every check at each decay
 * @param logToFile            whether violations are appended to {@code violations.log}
 * @param checks               per-check settings by check id
 * @param framework            settings of the framework itself (client world, setbacks, packet limit, timeouts)
 * @param capture              flight recorder settings
 */
public record PluginConfig(
        String alertFormat,
        long alertCooldownMs,
        int decayIntervalSeconds,
        double decayAmount,
        boolean logToFile,
        Map<String, CheckConfig> checks,
        FrameworkConfig framework,
        CaptureConfig capture
) {

    public static final String DEFAULT_ALERT_FORMAT = "&c[AC] &f%player% &7failed &c%check% &7(x%vl%) &8%debug%";

    public PluginConfig {
        Map<String, CheckConfig> lowerCase = new HashMap<>();
        checks.forEach((id, check) -> lowerCase.put(key(id), check));
        checks = Map.copyOf(lowerCase);
        Objects.requireNonNull(framework, "framework");
        Objects.requireNonNull(capture, "capture");
    }

    /**
     * With the default capture settings.
     */
    public PluginConfig(String alertFormat, long alertCooldownMs, int decayIntervalSeconds, double decayAmount,
                        boolean logToFile, Map<String, CheckConfig> checks, FrameworkConfig framework) {
        this(alertFormat, alertCooldownMs, decayIntervalSeconds, decayAmount, logToFile, checks, framework,
                CaptureConfig.DEFAULT);
    }

    /**
     * With the default framework settings.
     */
    public PluginConfig(String alertFormat, long alertCooldownMs, int decayIntervalSeconds, double decayAmount,
                        boolean logToFile, Map<String, CheckConfig> checks) {
        this(alertFormat, alertCooldownMs, decayIntervalSeconds, decayAmount, logToFile, checks,
                FrameworkConfig.DEFAULT);
    }

    /**
     * Built-in defaults with no per-check settings. Mostly for tests.
     */
    public static PluginConfig defaults() {
        return new PluginConfig(DEFAULT_ALERT_FORMAT, 500L, 1, 0.25, true, Map.of());
    }

    /**
     * Reads the root section of {@code config.yml}. Invalid entries are logged and skipped.
     */
    public static PluginConfig load(ConfigurationSection root, List<String> warnings, Collection<String> knownChecks) {
        String format = string(root, "alerts.format", DEFAULT_ALERT_FORMAT, warnings);
        long cooldown = Math.max(0L, number(root, "alerts.cooldown-ms", 500L, warnings).longValue());
        int interval = Math.max(1, number(root, "violation-decay.interval-seconds", 1, warnings).intValue());
        double amount = Math.max(0.0, number(root, "violation-decay.amount", 0.25, warnings).doubleValue());
        boolean logToFile = bool(root, "logging.file", true, warnings);

        Set<String> known = new HashSet<>();
        for (String id : knownChecks) {
            known.add(key(id));
        }

        Map<String, CheckConfig> checks = new HashMap<>();
        ConfigurationSection checksSection = root.getConfigurationSection("checks");
        if (checksSection != null) {
            for (String checkId : checksSection.getKeys(false)) {
                ConfigurationSection section = checksSection.getConfigurationSection(checkId);
                if (section == null) {
                    warnings.add("Ignoring checks." + checkId + ": expected a section");
                    continue;
                }
                if (!known.isEmpty() && !known.contains(key(checkId))) {
                    warnings.add("Ignoring checks." + checkId + ": no such check. Known checks: "
                            + String.join(", ", knownChecks));
                    continue;
                }
                if (checks.containsKey(key(checkId))) {
                    warnings.add("Ignoring checks." + checkId + ": this check is already configured above"
                            + " (check ids are not case sensitive)");
                    continue;
                }
                checks.put(key(checkId), loadCheck(checkId, section, warnings));
            }
        }
        return new PluginConfig(format, cooldown, interval, amount, logToFile, checks, loadFramework(root, warnings),
                loadCapture(root, warnings));
    }

    private static CaptureConfig loadCapture(ConfigurationSection root, List<String> warnings) {
        CaptureConfig def = CaptureConfig.DEFAULT;
        List<String> bots = new ArrayList<>();
        if (root.isList("capture.bots")) {
            for (String bot : root.getStringList("capture.bots")) {
                if (!bot.isBlank()) {
                    bots.add(bot.trim());
                }
            }
        } else if (root.isSet("capture.bots")) {
            warnings.add("Ignoring capture.bots: expected a list of player names");
        }
        return new CaptureConfig(
                bool(root, "capture.sessions", def.sessions(), warnings),
                CaptureConfig.KeepOn.parse(string(root, "capture.keep-on", "flags-and-near-misses", warnings),
                        warnings),
                bool(root, "capture.require-consent", def.requireConsent(), warnings),
                bool(root, "capture.allow-non-vanilla-brand", def.allowNonVanillaBrand(), warnings),
                java.util.Set.copyOf(bots),
                bool(root, "capture.keep-bot-sessions", def.keepBotSessions(), warnings),
                Math.max(0, number(root, "capture.trim-after-seconds", def.trimAfterSeconds(), warnings).intValue()),
                Math.max(1, number(root, "capture.storage.max-total-mb", def.maxTotalMegabytes(), warnings)
                        .intValue()),
                Math.max(1, number(root, "capture.storage.max-age-days", def.maxAgeDays(), warnings).intValue()),
                string(root, "capture.consent-text", def.consentText(), warnings),
                loadBuffers(root, warnings));
    }

    private static CaptureConfig.Buffers loadBuffers(ConfigurationSection root, List<String> warnings) {
        CaptureConfig.Buffers def = CaptureConfig.Buffers.DEFAULT;
        return new CaptureConfig.Buffers(
                Math.max(0, number(root, "capture.buffers.background-seconds", def.backgroundSeconds(), warnings)
                        .intValue()),
                Math.clamp(number(root, "capture.buffers.watch-minutes", def.watchMinutes(), warnings).intValue(),
                        1, 30),
                Math.clamp(number(root, "capture.buffers.keyframe-seconds", def.keyframeSeconds(), warnings)
                        .intValue(), 5, 300),
                Math.max(0, number(root, "capture.buffers.punish-seconds", def.punishSeconds(), warnings)
                        .intValue()),
                Math.max(1, number(root, "capture.buffers.max-player-mb", def.maxPlayerMegabytes(), warnings)
                        .intValue()),
                Math.max(1, number(root, "capture.buffers.max-total-mb", def.maxTotalMegabytes(), warnings)
                        .intValue()));
    }

    private static FrameworkConfig loadFramework(ConfigurationSection root, List<String> warnings) {
        FrameworkConfig def = FrameworkConfig.DEFAULT;
        return new FrameworkConfig(
                bool(root, "framework.client-world", def.clientWorld(), warnings),
                bool(root, "framework.setbacks", def.setbacks(), warnings),
                Math.max(0, number(root, "framework.packet-limit.max-per-second", def.maxPacketsPerSecond(), warnings)
                        .intValue()),
                string(root, "framework.packet-limit.kick-message", def.packetLimitKickMessage(), warnings),
                Math.max(0, number(root, "framework.transaction-timeout.seconds", def.transactionTimeoutSeconds(),
                        warnings).intValue()),
                string(root, "framework.transaction-timeout.kick-message", def.timeoutKickMessage(), warnings),
                loadGrim(root, def.grim(), warnings));
    }

    private static GrimConfig loadGrim(ConfigurationSection root, GrimConfig def, List<String> warnings) {
        return new GrimConfig(bool(root, "framework.grim.enabled", def.enabled(), warnings));
    }

    private static CheckConfig loadCheck(String checkId, ConfigurationSection section, List<String> warnings) {
        boolean enabled = bool(section, "enabled", true, warnings);
        TreeMap<Integer, List<String>> punishments = new TreeMap<>();
        ConfigurationSection punishSection = section.getConfigurationSection("punishments");
        if (punishSection == null && section.isSet("punishments")) {
            warnings.add("Ignoring checks." + checkId + ".punishments: expected a section of 'VL: command'");
        }
        if (punishSection != null) {
            for (String key : punishSection.getKeys(false)) {
                String where = "checks." + checkId + ".punishments." + key;
                int threshold;
                try {
                    threshold = Integer.parseInt(key.trim());
                } catch (NumberFormatException e) {
                    warnings.add("Ignoring " + where + ": the key must be a whole VL number");
                    continue;
                }
                if (threshold < 1) {
                    warnings.add("Ignoring " + where + ": the threshold must be 1 or more");
                    continue;
                }
                // Accept a single command or a list of commands.
                List<String> commands = new ArrayList<>();
                if (punishSection.isList(key)) {
                    for (String command : punishSection.getStringList(key)) {
                        if (!command.isBlank()) {
                            commands.add(command);
                        }
                    }
                } else if (punishSection.isString(key)) {
                    String command = punishSection.getString(key, "");
                    if (!command.isBlank()) {
                        commands.add(command);
                    }
                } else {
                    warnings.add("Ignoring " + where + ": expected a command or a list of commands");
                    continue;
                }
                if (commands.isEmpty()) {
                    warnings.add("Ignoring " + where + ": no command");
                    continue;
                }
                punishments.put(threshold, commands);
            }
        }
        return new CheckConfig(enabled, punishments);
    }

    private static String path(ConfigurationSection section, String path) {
        String parent = section.getCurrentPath();
        return parent == null || parent.isEmpty() ? path : parent + "." + path;
    }

    private static boolean bool(ConfigurationSection section, String path, boolean def, List<String> warnings) {
        Object value = section.get(path);
        if (value == null) {
            return def;
        }
        if (value instanceof Boolean b) {
            return b;
        }
        warnings.add(path(section, path) + ": expected true or false without quotes, got '" + value + "'. Using " + def);
        return def;
    }

    private static Number number(ConfigurationSection section, String path, Number def, List<String> warnings) {
        Object value = section.get(path);
        if (value == null) {
            return def;
        }
        if (value instanceof Number n) {
            return n;
        }
        warnings.add(path(section, path) + ": expected a number without quotes, got '" + value + "'. Using " + def);
        return def;
    }

    private static String string(ConfigurationSection section, String path, String def, List<String> warnings) {
        Object value = section.get(path);
        if (value == null) {
            return def;
        }
        if (value instanceof String s) {
            return s;
        }
        warnings.add(path(section, path) + ": expected text, got '" + value + "'. Using the default");
        return def;
    }

    private static String key(String checkId) {
        return checkId.toLowerCase(Locale.ROOT);
    }

    /**
     * Settings of {@code checkId}, or {@link CheckConfig#DEFAULT} when it has no section.
     */
    public CheckConfig check(String checkId) {
        return checks.getOrDefault(key(checkId), CheckConfig.DEFAULT);
    }
}
