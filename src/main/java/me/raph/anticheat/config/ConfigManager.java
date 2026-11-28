package me.raph.anticheat.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Holds the current {@link PluginConfig} and rebuilds it from disk on reload.
 */
public final class ConfigManager {

    private static final String FILE_NAME = "config.yml";

    private final JavaPlugin plugin;
    private final List<String> knownChecks;
    private volatile PluginConfig current;
    private volatile List<String> lastWarnings = List.of();

    public ConfigManager(JavaPlugin plugin, Collection<String> knownChecks) {
        this.plugin = plugin;
        this.knownChecks = List.copyOf(knownChecks);
        PluginConfig loaded;
        try {
            loaded = read();
        } catch (ConfigException e) {
            plugin.getSLF4JLogger().error("{} Using the built-in defaults until it is fixed and /ac reload is run.",
                    e.getMessage());
            loaded = parse(bundledDefaults());
        }
        this.current = loaded;
    }

    /**
     * Re-reads {@code config.yml}. Main thread only.
     */
    public PluginConfig reload() throws ConfigException {
        PluginConfig loaded = read();
        current = loaded;
        return loaded;
    }

    public PluginConfig get() {
        return current;
    }

    public List<String> lastWarnings() {
        return lastWarnings;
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
        yaml.setDefaults(bundledDefaults());
        return parse(yaml);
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

    public static final class ConfigException extends Exception {

        public ConfigException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
