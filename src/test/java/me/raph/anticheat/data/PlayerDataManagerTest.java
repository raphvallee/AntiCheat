package me.raph.anticheat.data;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.CheckRegistryAccess;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.violation.Violation;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlayerDataManagerTest {

    private final PluginConfig config = PluginConfig.defaults();
    private final AtomicLong now = new AtomicLong(1_000_000L);
    private final List<Violation> violations = new ArrayList<>();
    private final PlayerDataManager manager = new PlayerDataManager(TestFixtures.plugin(), () -> config,
            violations::add, CheckRegistryAccess.of(List.of(CheckRegistryAccess.entry(FlagA.class, FlagA::new))),
            now::get);
    private final Player steve = TestFixtures.player("Steve", false);

    private static FlagA check(PlayerData data) {
        return (FlagA) data.checks().getFirst();
    }

    @Test
    void newPlayerIsJoinExempt() {
        PlayerData data = manager.create(steve);
        assertTrue(data.exemptions().isExempt(ExemptType.JOIN));
    }

    @Test
    void vlSurvivesARelog() {
        PlayerData first = manager.create(steve);
        check(first).restoreVl(9.0);
        manager.remove(steve);
        assertEquals(1, manager.savedVlCount());

        PlayerData second = manager.create(steve);
        assertEquals(9.0, check(second).vl(), 1e-9);
        assertEquals(0, manager.savedVlCount(), "restored once");
    }

    @Test
    void savedVlDecaysWhileOffline() {
        check(manager.create(steve)).restoreVl(9.0);
        manager.remove(steve);
        now.addAndGet(4_000L);
        assertEquals(8.0, check(manager.create(steve)).vl(), 1e-9);
    }

    @Test
    void fullyDecayedSavedVlIsPruned() {
        check(manager.create(steve)).restoreVl(1.0);
        manager.remove(steve);
        manager.pruneSavedVl(config);
        assertEquals(1, manager.savedVlCount());
        now.addAndGet(4_000L);
        manager.pruneSavedVl(config);
        assertEquals(0, manager.savedVlCount());
    }

    @Test
    void savedVlIsPrunedAfterRetentionEvenWithoutDecay() {
        PluginConfig noDecay = new PluginConfig(PluginConfig.DEFAULT_ALERT_FORMAT, 0, 1, 0.0, false, Map.of());
        check(manager.create(steve)).restoreVl(5.0);
        manager.remove(steve);
        now.addAndGet(PlayerDataManager.SAVED_VL_RETENTION_MS);
        manager.pruneSavedVl(noDecay);
        assertEquals(0, manager.savedVlCount());
    }

    @Test
    void zeroVlIsNotSaved() {
        manager.create(steve);
        manager.remove(steve);
        assertEquals(0, manager.savedVlCount());
    }

    @Test
    void removedDataNoLongerReportsViolations() {
        PlayerData data = manager.create(steve);
        manager.remove(steve);
        assertTrue(data.isRemoved());
        check(data).fail();
        assertTrue(violations.isEmpty());
    }

    @Test
    void offlineDecayCountsWholeIntervals() {
        PluginConfig everyTwoSeconds = new PluginConfig(PluginConfig.DEFAULT_ALERT_FORMAT, 0, 2, 0.5, false, Map.of());
        assertEquals(0.0, PlayerDataManager.offlineDecay(1_999L, everyTwoSeconds), 1e-9);
        assertEquals(1.0, PlayerDataManager.offlineDecay(4_000L, everyTwoSeconds), 1e-9);
        assertEquals(0.0, PlayerDataManager.offlineDecay(-5L, everyTwoSeconds), 1e-9);
    }

    @CheckInfo(name = "Flag", category = CheckCategory.PLAYER, description = "flags on demand")
    static final class FlagA extends Check {
        FlagA(PlayerData data) {
            super(data);
        }

        void fail() {
            flag("x");
        }
    }
}
