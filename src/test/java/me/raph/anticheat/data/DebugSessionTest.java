package me.raph.anticheat.data;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.CheckRegistryAccess;
import me.raph.anticheat.config.PluginConfig;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DebugSessionTest {

    private final PlayerData data = new PlayerData(TestFixtures.player("Steve", false), TestFixtures.plugin(),
            PluginConfig::defaults, v -> {
    }, CheckRegistryAccess.of(List.of(AlphaA::new, BetaA::new)));
    private final Check alpha = data.checks().get(0);
    private final Check beta = data.checks().get(1);
    private final Player alice = TestFixtures.player("Alice", false);
    private final Player bob = TestFixtures.player("Bob", false);

    @Test
    void nobodyDebuggingByDefault() {
        assertFalse(data.isDebugging(alpha));
        assertEquals(List.of(), data.debuggedBy(alice));
    }

    @Test
    void viewerCanWatchSeveralChecks() {
        data.startDebug(alice, beta);
        data.startDebug(alice, alpha);
        assertEquals(List.of("AlphaA", "BetaA"), data.debuggedBy(alice), "listed in check order");
        assertTrue(data.isDebugging(alpha));
        assertTrue(data.isDebugging(beta));
    }

    @Test
    void viewersAreIndependent() {
        data.startDebug(alice, alpha);
        data.startDebug(bob, beta);
        data.stopDebug(alice, alpha);
        assertEquals(List.of(), data.debuggedBy(alice));
        assertEquals(List.of("BetaA"), data.debuggedBy(bob));
        assertFalse(data.isDebugging(alpha));
        assertTrue(data.isDebugging(beta));
    }

    @Test
    void stopAllReportsWhetherAnythingStopped() {
        assertFalse(data.stopDebug(alice));
        data.startDebug(alice, alpha);
        data.startDebug(alice, beta);
        assertTrue(data.stopDebug(alice));
        assertFalse(data.isDebugging(alpha));
        assertFalse(data.isDebugging(beta));
    }

    @Test
    void viewerIsKnownUntilTheyStop() {
        assertFalse(data.hasDebugViewer(alice.getUniqueId()));
        data.startDebug(alice, alpha);
        assertTrue(data.hasDebugViewer(alice.getUniqueId()));
        assertFalse(data.hasDebugViewer(bob.getUniqueId()));
        data.stopDebug(alice, alpha);
        assertFalse(data.hasDebugViewer(alice.getUniqueId()));
    }

    @CheckInfo(name = "Alpha", category = CheckCategory.MOVEMENT, description = "a")
    static final class AlphaA extends Check {
        AlphaA(PlayerData data) {
            super(data);
        }
    }

    @CheckInfo(name = "Beta", category = CheckCategory.COMBAT, description = "b")
    static final class BetaA extends Check {
        BetaA(PlayerData data) {
            super(data);
        }
    }
}
