package me.raph.anticheat.listener;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckRegistryAccess;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.network.IntegrationInput;
import me.raph.anticheat.violation.Violation;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PacketInputDispatcherTest {

    @Test
    void mirroredFlagIsNeverPunished() {
        PlayerData data = new PlayerData(TestFixtures.player("Steve", false), TestFixtures.plugin(),
                PluginConfig::defaults, violation -> { }, CheckRegistryAccess.of(List.of()));
        Violation violation = PacketInputDispatcher.externalViolation(data,
                new IntegrationInput.ExternalFlag("Grim", "Simulation", 3.0, "offset=0.2"));
        assertEquals("Grim:Simulation", violation.checkId());
        assertEquals(CheckCategory.EXTERNAL, violation.category());
        assertTrue(violation.experimental(), "experimental violations only alert");
        assertEquals(2.0, violation.previousVl(), 1e-9);
        assertEquals(3.0, violation.vl(), 1e-9);
        assertEquals("offset=0.2", violation.debug());
    }
}
