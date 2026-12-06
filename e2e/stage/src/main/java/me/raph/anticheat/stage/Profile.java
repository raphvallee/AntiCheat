package me.raph.anticheat.stage;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.slf4j.Logger;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The server profile (docs/false-positive-testing.md, section 4.1), applied to AntiCheat's {@code config.yml} before
 * AntiCheat enables (the stage depends on it, so its {@code onLoad} runs first and its {@code onEnable} after).
 *
 * <p>{@code proving-ground}: session recording on (with the consent dialog), setbacks off and every punishment
 * removed, so one false positive never hides the next. Alerts stay as configured.
 *
 * <p>{@code line}: the same, plus the Line agents as bots (recorded without the dialog) whose sessions are kept
 * whole, so every run can be replayed for the fidelity check.
 */
final class Profile {

    static final String PROVING_GROUND = "proving-ground";
    static final String LINE = "line";
    static final String NONE = "none";

    private Profile() {
    }

    /**
     * @param bots the Line agents' names, for the {@code line} profile
     */
    static void apply(String profile, List<String> bots, File pluginsFolder, Plugin antiCheat, Logger logger) {
        if (profile.equalsIgnoreCase(NONE)) {
            return;
        }
        boolean line = profile.equalsIgnoreCase(LINE);
        if (!line && !profile.equalsIgnoreCase(PROVING_GROUND)) {
            logger.warn("Unknown profile '{}' in config.yml, expected {}, {} or {}: AntiCheat's config is left as"
                    + " is", profile, PROVING_GROUND, LINE, NONE);
            return;
        }
        File file = new File(new File(pluginsFolder, antiCheat.getName()), "config.yml");
        try {
            if (!file.exists()) {
                Files.createDirectories(file.getParentFile().toPath());
                try (InputStream defaults = antiCheat.getResource("config.yml")) {
                    if (defaults == null) {
                        logger.warn("AntiCheat has no default config.yml: the profile is not applied");
                        return;
                    }
                    Files.copy(defaults, file.toPath(), StandardCopyOption.REPLACE_EXISTING);
                }
            }
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.load(file);
            List<String> changes = new ArrayList<>();
            set(yaml, "capture.sessions", true, changes);
            set(yaml, "framework.setbacks", false, changes);
            if (line) {
                set(yaml, "capture.keep-bot-sessions", true, changes);
                List<String> captured = new ArrayList<>(yaml.getStringList("capture.bots"));
                for (String bot : bots) {
                    if (captured.stream().noneMatch(name -> name.equalsIgnoreCase(bot))) {
                        captured.add(bot);
                        yaml.set("capture.bots", captured);
                        changes.add("capture.bots+=" + bot);
                    }
                }
            }
            ConfigurationSection checks = yaml.getConfigurationSection("checks");
            if (checks != null) {
                for (String check : checks.getKeys(false)) {
                    String path = "checks." + check + ".punishments";
                    ConfigurationSection punishments = yaml.getConfigurationSection(path);
                    if (punishments != null && !punishments.getKeys(false).isEmpty()) {
                        yaml.createSection(path);
                        changes.add(path + " removed");
                    }
                }
            }
            if (!changes.isEmpty()) {
                yaml.save(file);
                logger.info("Applied the {} profile to AntiCheat's config.yml: {}",
                        profile.toLowerCase(Locale.ROOT), String.join(", ", changes));
            }
        } catch (IOException | InvalidConfigurationException e) {
            logger.error("Could not apply the {} profile to {}", profile.toLowerCase(Locale.ROOT), file, e);
        }
    }

    private static void set(YamlConfiguration yaml, String path, boolean value, List<String> changes) {
        if (yaml.getBoolean(path, !value) != value) {
            yaml.set(path, value);
            changes.add(path + "=" + value);
        }
    }
}
