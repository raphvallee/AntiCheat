package me.raph.anticheat.config;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.function.Consumer;

/**
 * Holds the current {@link PluginConfig} and rebuilds it from disk on reload.
 */
public final class ConfigManager {

    private static final String FILE_NAME = "config.yml";

    private final JavaPlugin plugin;
    private final List<String> knownChecks;
    private volatile PluginConfig current;
    private volatile List<String> lastWarnings = List.of();
    private volatile String yaml = "";

    public ConfigManager(JavaPlugin plugin, Collection<String> knownChecks) {
        this.plugin = plugin;
        this.knownChecks = List.copyOf(knownChecks);
        PluginConfig loaded;
        try {
            loaded = read();
        } catch (ConfigException e) {
            plugin.getSLF4JLogger().error("{} Using the built-in defaults until it is fixed and /ac reload is run.",
                    e.getMessage());
            YamlConfiguration defaults = bundledDefaults();
            yaml = defaults.saveToString();
            loaded = parse(defaults);
        }
        this.current = loaded;
    }

    private static String firstLines(String message) {
        if (message == null) {
            return "unknown error";
        }
        String[] lines = message.strip().split("\\R");
        if (lines.length <= 3) {
            return String.join(" ", lines);
        }
        return String.join(" ", lines[0], lines[1], lines[2]) + " ...";
    }

    /**
     * Re-reads {@code config.yml}. Main thread only.
     */
    public PluginConfig reload() throws ConfigException {
        PluginConfig loaded = read();
        current = loaded;
        return loaded;
    }

    /**
     * Changes {@code config.yml} on disk, keeping its comments, then reloads it. Used by the in game menus.
     * Main thread only.
     *
     * @param change edits the root section of the file as it is on disk now
     * @return the reloaded config
     * @throws ConfigException if the file cannot be read or written. The file and the active config are unchanged
     *                         when it cannot be read; the active config is unchanged when it cannot be written
     */
    public PluginConfig edit(Consumer<ConfigurationSection> change) throws ConfigException {
        plugin.saveDefaultConfig();
        File file = new File(plugin.getDataFolder(), FILE_NAME);
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            throw new ConfigException(FILE_NAME + " could not be loaded, fix it before changing settings in game: "
                    + firstLines(e.getMessage()), e);
        }
        change.accept(yaml);
        try {
            yaml.save(file);
        } catch (IOException e) {
            throw new ConfigException(FILE_NAME + " could not be saved: " + firstLines(e.getMessage()), e);
        }
        return reload();
    }

    /**
     * Path of the section of {@code checkId} under {@code checks}, reusing the spelling already in the file
     * (check ids are not case sensitive), so an edit never adds a second section for the same check.
     */
    public static String checkPath(ConfigurationSection root, String checkId) {
        ConfigurationSection checks = root.getConfigurationSection("checks");
        if (checks != null) {
            for (String key : checks.getKeys(false)) {
                if (key.equalsIgnoreCase(checkId)) {
                    return "checks." + key;
                }
            }
        }
        return "checks." + checkId;
    }

    public PluginConfig get() {
        return current;
    }

    public List<String> lastWarnings() {
        return lastWarnings;
    }

    /**
     * The whole {@code config.yml} the current config was loaded from, as YAML. Stored in recordings, so a replay
     * runs with the same settings.
     */
    public String yaml() {
        return yaml;
    }

    /**
     * Builds a config from YAML text the way {@link #reload()} builds it from the file: missing keys take the
     * defaults bundled with the plugin (read from the class path). For replays, without a server.
     *
     * @throws ConfigException if the text is not valid YAML
     */
    public static PluginConfig parse(String text, Collection<String> knownChecks, List<String> warnings)
            throws ConfigException {
        YamlConfiguration loaded = new YamlConfiguration();
        try {
            loaded.loadFromString(text);
        } catch (InvalidConfigurationException e) {
            throw new ConfigException(FILE_NAME + " could not be parsed: " + firstLines(e.getMessage()), e);
        }
        InputStream stream = ConfigManager.class.getClassLoader().getResourceAsStream(FILE_NAME);
        if (stream != null) {
            try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
                loaded.setDefaults(YamlConfiguration.loadConfiguration(reader));
            } catch (IOException ignored) {
                // No defaults: every missing key takes the code default.
            }
        }
        return PluginConfig.load(loaded, warnings, knownChecks);
    }

    private PluginConfig read() throws ConfigException {
        plugin.saveDefaultConfig();
        File file = new File(plugin.getDataFolder(), FILE_NAME);
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (IOException | InvalidConfigurationException e) {
            throw new ConfigException(FILE_NAME + " could not be loaded: " + firstLines(e.getMessage()), e);
        }
        String text = yaml.saveToString();
        yaml.setDefaults(bundledDefaults());
        PluginConfig parsed = parse(yaml);
        this.yaml = text;
        return parsed;
    }

    private PluginConfig parse(YamlConfiguration yaml) {
        List<String> warnings = new ArrayList<>();
        PluginConfig config = PluginConfig.load(yaml, warnings, knownChecks);
        for (String warning : warnings) {
            plugin.getSLF4JLogger().warn("{}: {}", FILE_NAME, warning);
        }
        lastWarnings = List.copyOf(warnings);
        return config;
    }

    private YamlConfiguration bundledDefaults() {
        InputStream stream = plugin.getResource(FILE_NAME);
        if (stream == null) {
            return new YamlConfiguration();
        }
        try (Reader reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (IOException e) {
            return new YamlConfiguration();
        }
    }

    public static final class ConfigException extends Exception {

        public ConfigException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
