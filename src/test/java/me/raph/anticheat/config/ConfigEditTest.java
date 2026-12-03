package me.raph.anticheat.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * What the in game menus do to {@code config.yml}: load it, set a value, save it, and read it back.
 */
class ConfigEditTest {

    private static final List<String> KNOWN = List.of("SpeedA", "FlyA", "ReachA", "BadPacketsA", "BadPacketsB",
            "SprintA", "TimerA");

    private static String bundled() throws IOException {
        try (InputStream stream = Objects.requireNonNull(
                ConfigEditTest.class.getClassLoader().getResourceAsStream("config.yml"))) {
            return new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /**
     * Same steps as {@link ConfigManager#edit}, on a string instead of the file.
     */
    private static String edit(String yaml, Consumer<YamlConfiguration> change)
            throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        change.accept(config);
        return config.saveToString();
    }

    private static PluginConfig parse(String yaml, List<String> warnings) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        return PluginConfig.load(config, warnings, KNOWN);
    }

    @Test
    void checkPathReusesTheSpellingInTheFile() throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString("""
                checks:
                  speeda:
                    enabled: true
                """);
        assertEquals("checks.speeda", ConfigManager.checkPath(config, "SpeedA"));
        assertEquals("checks.FlyA", ConfigManager.checkPath(config, "FlyA"));
        assertEquals("checks.FlyA", ConfigManager.checkPath(new YamlConfiguration(), "FlyA"));
    }

    @Test
    void togglingACheckKeepsCommentsAndPunishments() throws IOException, InvalidConfigurationException {
        String edited = edit(bundled(), config -> config.set(ConfigManager.checkPath(config, "SpeedA") + ".enabled", false));

        List<String> warnings = new ArrayList<>();
        PluginConfig config = parse(edited, warnings);
        assertEquals(List.of(), warnings);
        assertFalse(config.check("SpeedA").enabled());
        assertTrue(config.check("FlyA").enabled());
        assertEquals(List.of("kick %player% Unfair advantage"), config.check("SpeedA").punishments().get(10));
        assertTrue(edited.contains("# AntiCheat configuration"), "comments are kept");
    }

    @Test
    void togglingACheckWithoutSectionAddsOne() throws IOException, InvalidConfigurationException {
        String yaml = bundled().replace("  SprintA:\n    enabled: true\n", "");
        String edited = edit(yaml, config -> config.set(ConfigManager.checkPath(config, "SprintA") + ".enabled", false));

        List<String> warnings = new ArrayList<>();
        assertFalse(parse(edited, warnings).check("SprintA").enabled());
        assertEquals(List.of(), warnings);
    }

    @Test
    void numbersStayNumbers() throws IOException, InvalidConfigurationException {
        String edited = edit(bundled(), config -> {
            config.set("alerts.cooldown-ms", 800L);
            config.set("violation-decay.amount", 0.3);
            config.set("framework.setbacks", false);
        });

        List<String> warnings = new ArrayList<>();
        PluginConfig config = parse(edited, warnings);
        assertEquals(List.of(), warnings);
        assertEquals(800L, config.alertCooldownMs());
        assertEquals(0.3, config.decayAmount(), 1e-9);
        assertFalse(config.framework().setbacks());
    }
}
