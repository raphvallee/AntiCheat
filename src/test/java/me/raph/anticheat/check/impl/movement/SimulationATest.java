package me.raph.anticheat.check.impl.movement;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckRegistryAccess;
import me.raph.anticheat.config.FrameworkConfig;
import me.raph.anticheat.config.GrimConfig;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.update.PredictionUpdate;
import me.raph.anticheat.violation.Violation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class SimulationATest {

    private final List<Violation> violations = new ArrayList<>();

    private static PluginConfig config(GrimConfig grim) {
        FrameworkConfig def = FrameworkConfig.DEFAULT;
        return new PluginConfig(PluginConfig.DEFAULT_ALERT_FORMAT, 0L, 1, 0.25, false, Map.of(),
                new FrameworkConfig(def.clientWorld(), def.setbacks(), def.maxPacketsPerSecond(),
                        def.packetLimitKickMessage(), def.transactionTimeoutSeconds(), def.timeoutKickMessage(), grim));
    }

    private PlayerData data(PluginConfig config) {
        return new PlayerData(TestFixtures.player("Steve", false), TestFixtures.plugin(), () -> config,
                violations::add, CheckRegistryAccess.of(List.of(
                CheckRegistryAccess.entry(SimulationA.class, SimulationA::new))));
    }

    private static void predict(PlayerData data, double offset) {
        data.handlePrediction(new PredictionUpdate("Grim", offset, 0L));
    }

    @Test
    void cleanMovementNeverFlags() {
        PlayerData data = data(PluginConfig.defaults());
        for (int i = 0; i < 10_000; i++) {
            predict(data, i % 2 == 0 ? 0.0 : SimulationA.THRESHOLD / 2);
        }
        assertTrue(violations.isEmpty());
    }

    @Test
    void smallOffsetsFlagOnceTheAdvantageAddsUp() {
        PlayerData data = data(PluginConfig.defaults());
        // 0.01 block per tick: a light speed cheat. 99 ticks stay under one block of advantage.
        for (int i = 0; i < 99; i++) {
            predict(data, 0.01);
        }
        assertTrue(violations.isEmpty());
        predict(data, 0.01);
        predict(data, 0.01);
        assertFalse(violations.isEmpty());
        Violation violation = violations.getFirst();
        assertEquals("SimulationA", violation.checkId());
        assertEquals(CheckCategory.MOVEMENT, violation.category());
        assertTrue(violation.experimental());
        assertTrue(violation.debug().contains("offset=0.01000"), violation.debug());
    }

    @Test
    void largeOffsetFlagsAtOnce() {
        PlayerData data = data(PluginConfig.defaults());
        predict(data, 0.25);
        assertEquals(1, violations.size());
    }

    @Test
    void cleanTicksDecayTheAdvantage() {
        PlayerData data = data(PluginConfig.defaults());
        SimulationA check = (SimulationA) data.checks().getFirst();
        predict(data, 0.05);
        double gained = check.advantage();
        predict(data, 0.0);
        assertEquals(gained * SimulationA.DECAY, check.advantage(), 1e-12);
    }

    @Test
    void advantageIsCapped() {
        PlayerData data = data(PluginConfig.defaults());
        SimulationA check = (SimulationA) data.checks().getFirst();
        for (int i = 0; i < 100; i++) {
            predict(data, 5.0);
        }
        assertEquals(SimulationA.MAX_ADVANTAGE_CEILING, check.advantage(), 1e-12);
    }

    @Test
    void setsBackOnlyWhenGrimNoLongerDoes() {
        PlayerData grimOwns = data(PluginConfig.defaults());
        predict(grimOwns, 0.25);
        assertFalse(grimOwns.setbacks().isRequested(), "Grim keeps its setbacks by default");

        PlayerData predictionsCancelled = data(config(new GrimConfig(true, false, false, true)));
        predict(predictionsCancelled, 0.25);
        assertTrue(predictionsCancelled.setbacks().isRequested());

        // A cancelled Grim flag never sets back either: without this, nobody would.
        PlayerData flagsCancelled = data(config(new GrimConfig(true, false, true, false)));
        predict(flagsCancelled, 0.25);
        assertTrue(flagsCancelled.setbacks().isRequested());
    }

    @Test
    void hasPredictionNeedsTheBridgeAndTheConfig() {
        PlayerData data = data(PluginConfig.defaults());
        assertFalse(data.hasPrediction(), "no bridge");
        data.setPredictionAvailable(true);
        assertTrue(data.hasPrediction());

        PlayerData disabled = data(config(new GrimConfig(false, false, false, false)));
        disabled.setPredictionAvailable(true);
        assertFalse(disabled.hasPrediction(), "framework.grim.enabled is off");
    }
}
