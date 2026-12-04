package me.raph.anticheat.config;

import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PluginConfigTest {

    private static final List<String> KNOWN = List.of("SpeedA", "FlyA");

    private final List<String> warnings = new ArrayList<>();

    private PluginConfig load(String yaml) throws InvalidConfigurationException {
        YamlConfiguration config = new YamlConfiguration();
        config.loadFromString(yaml);
        return PluginConfig.load(config, warnings, KNOWN);
    }

    @Test
    void readsValuesAndPunishments() throws InvalidConfigurationException {
        PluginConfig config = load("""
                alerts:
                  cooldown-ms: 2000
                violation-decay:
                  interval-seconds: 2
                  amount: 0.5
                checks:
                  SpeedA:
                    enabled: false
                    punishments:
                      10: "kick %player%"
                      20: ["a", "b"]
                """);
        assertEquals(2000L, config.alertCooldownMs());
        assertEquals(2, config.decayIntervalSeconds());
        assertEquals(0.5, config.decayAmount(), 1e-9);
        assertFalse(config.check("SpeedA").enabled());
        assertEquals(List.of("kick %player%"), config.check("SpeedA").punishments().get(10));
        assertEquals(List.of("a", "b"), config.check("SpeedA").punishments().get(20));
        assertEquals(List.of(), warnings);
    }

    @Test
    void readsTheCaptureSection() throws InvalidConfigurationException {
        PluginConfig config = load("""
                capture:
                  sessions: true
                  keep-on: flags
                  require-consent: true
                  allow-non-vanilla-brand: false
                  bots: [Line_01, " "]
                  trim-after-seconds: 10
                  storage:
                    max-total-mb: 50
                    max-age-days: 7
                  consent-text: "Agree?"
                """);
        CaptureConfig capture = config.capture();
        assertTrue(capture.sessions());
        assertEquals(CaptureConfig.KeepOn.FLAGS, capture.keepOn());
        assertTrue(capture.requireConsent());
        assertFalse(capture.allowNonVanillaBrand());
        assertTrue(capture.isBot("line_01"));
        assertFalse(capture.isBot("Steve"));
        assertEquals(10, capture.trimAfterSeconds());
        assertEquals(50, capture.maxTotalMegabytes());
        assertEquals(7, capture.maxAgeDays());
        assertEquals("Agree?", capture.consentText());
        assertEquals(List.of(), warnings);
    }

    @Test
    void captureIsOffByDefaultAndWarnsOnBadValues() throws InvalidConfigurationException {
        assertEquals(CaptureConfig.DEFAULT, load("").capture());
        PluginConfig config = load("""
                capture:
                  keep-on: sometimes
                  bots: Line_01
                """);
        assertEquals(CaptureConfig.KeepOn.FLAGS_AND_NEAR_MISSES, config.capture().keepOn());
        assertTrue(config.capture().bots().isEmpty());
        assertEquals(2, warnings.size());
    }

    @Test
    void checkIdsAreCaseInsensitive() throws InvalidConfigurationException {
        PluginConfig config = load("""
                checks:
                  speeda:
                    enabled: false
                """);
        assertFalse(config.check("SpeedA").enabled());
        assertFalse(config.check("SPEEDA").enabled());
        assertEquals(List.of(), warnings);
    }

    @Test
    void unknownCheckIsReported() throws InvalidConfigurationException {
        PluginConfig config = load("""
                checks:
                  Speed_A:
                    enabled: false
                """);
        assertTrue(config.check("SpeedA").enabled());
        assertEquals(1, warnings.size());
        assertTrue(warnings.getFirst().contains("Speed_A"), warnings.getFirst());
    }

    @Test
    void duplicateIdIsReported() throws InvalidConfigurationException {
        load("""
                checks:
                  SpeedA:
                    enabled: false
                  speeda:
                    enabled: true
                """);
        assertEquals(1, warnings.size());
    }

    @Test
    void wrongTypesFallBackToDefaultsAndAreReported() throws InvalidConfigurationException {
        PluginConfig config = load("""
                alerts:
                  cooldown-ms: "2000"
                checks:
                  SpeedA:
                    enabled: "false"
                """);
        assertEquals(500L, config.alertCooldownMs());
        assertTrue(config.check("SpeedA").enabled());
        assertEquals(2, warnings.size(), warnings.toString());
        assertTrue(warnings.stream().anyMatch(w -> w.startsWith("checks.SpeedA.enabled")), warnings.toString());
    }

    @Test
    void thresholdsBelowOneAreReported() throws InvalidConfigurationException {
        PluginConfig config = load("""
                checks:
                  SpeedA:
                    punishments:
                      0: "ban %player%"
                      -1: "ban %player%"
                      x: "ban %player%"
                      5: "kick %player%"
                """);
        assertEquals(List.of(5), List.copyOf(config.check("SpeedA").punishments().keySet()));
        assertEquals(3, warnings.size(), warnings.toString());
    }

    @Test
    void grimBridgeIsOnByDefault() throws InvalidConfigurationException {
        assertEquals(GrimConfig.DEFAULT, load("alerts:\n  cooldown-ms: 1\n").framework().grim());
        assertTrue(GrimConfig.DEFAULT.enabled());
    }

    @Test
    void readsGrimBridge() throws InvalidConfigurationException {
        PluginConfig config = load("""
                framework:
                  grim:
                    enabled: false
                """);
        assertEquals(new GrimConfig(false), config.framework().grim());
        assertEquals(List.of(), warnings);
    }

    @Test
    void noKnownChecksSkipsIdValidation() throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString("checks:\n  Anything:\n    enabled: false\n");
        PluginConfig config = PluginConfig.load(yaml, warnings, List.of());
        assertFalse(config.check("anything").enabled());
        assertEquals(List.of(), warnings);
    }
}
