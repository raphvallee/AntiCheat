package me.raph.anticheat.data;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.CheckRegistryAccess;
import me.raph.anticheat.config.PluginConfig;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Proxy;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class DebugSessionTest {

    private final PlayerData data = new PlayerData(TestFixtures.player("Steve", false), TestFixtures.plugin(),
            PluginConfig::defaults, v -> {
    }, CheckRegistryAccess.of(List.of(
            CheckRegistryAccess.entry(AlphaA.class, AlphaA::new),
            CheckRegistryAccess.entry(BetaA.class, BetaA::new))));
    private final Check alpha = data.checks().get(0);
    private final Check beta = data.checks().get(1);
    private final Player alice = TestFixtures.player("Alice", false);
    private final Player bob = TestFixtures.player("Bob", false);

    private static <T> T proxy(Class<T> type) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[]{type},
                (p, method, args) -> switch (method.getName()) {
                    case "equals" -> p == args[0];
                    case "hashCode" -> System.identityHashCode(p);
                    case "toString" -> type.getSimpleName();
                    default -> null;
                }));
    }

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

    @Test
    void sameViewerAcrossSenderObjects() {
        Player aliceAgain = TestFixtures.player("Alice", false);
        data.startDebug(alice, alpha);
        assertEquals(List.of("AlphaA"), data.debuggedBy(aliceAgain));
        assertTrue(data.stopDebug(aliceAgain));
        assertFalse(data.isDebugging(alpha));
    }

    @Test
    void consoleCanDebug() {
        ConsoleCommandSender console = proxy(ConsoleCommandSender.class);
        assertTrue(data.startDebug(console, alpha));
        assertTrue(data.hasDebugViewer(PlayerData.CONSOLE));
        assertEquals(List.of("AlphaA"), data.debuggedBy(console));
    }

    @Test
    void otherSendersCannotDebug() {
        CommandSender commandBlock = proxy(CommandSender.class);
        assertNull(PlayerData.viewerKey(commandBlock));
        assertFalse(data.startDebug(commandBlock, alpha));
        assertFalse(data.isDebugging(alpha));
    }

    @Test
    void removedDataDropsSessionsAndViolations() {
        data.startDebug(alice, alpha);
        data.markRemoved();
        assertTrue(data.isRemoved());
        assertFalse(data.isDebugging(alpha));
        assertFalse(data.startDebug(alice, alpha));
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
