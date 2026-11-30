package me.raph.anticheat.violation;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.config.CheckConfig;
import me.raph.anticheat.config.PluginConfig;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PunishmentManagerTest {

    private static final UUID STEVE = UUID.randomUUID();

    private static NavigableMap<Integer, String> thresholds() {
        NavigableMap<Integer, String> map = new TreeMap<>();
        map.put(10, "kick");
        map.put(20, "ban");
        return map;
    }

    private static Violation flag(double previousVl, double vl) {
        return new Violation(STEVE, "Steve", "SpeedA", CheckCategory.MOVEMENT, false, previousVl, vl, "", 0L);
    }

    private static PunishmentManager manager() {
        return new PunishmentManager(TestFixtures.plugin(), PluginConfig::defaults, uuid -> false, uuid -> false);
    }

    @Test
    void crossingAThresholdReturnsIt() {
        assertEquals(List.of(10), List.copyOf(PunishmentManager.crossedThresholds(thresholds(), 9, 10).keySet()));
    }

    @Test
    void stayingAboveAThresholdDoesNotRepeatIt() {
        assertTrue(PunishmentManager.crossedThresholds(thresholds(), 10, 11).isEmpty());
    }

    @Test
    void fractionalVlAfterDecayCrossesAgain() {
        // Decayed from 10 to 9.5, then flagged again: 10 is crossed a second time.
        assertEquals(List.of(10), List.copyOf(PunishmentManager.crossedThresholds(thresholds(), 9.5, 10.5).keySet()));
    }

    @Test
    void belowEveryThresholdReturnsNothing() {
        assertTrue(PunishmentManager.crossedThresholds(thresholds(), 3, 4).isEmpty());
    }

    @Test
    void thresholdCrossedWhileBypassingIsNeverOwed() {
        NavigableMap<Integer, List<String>> punishments = new TreeMap<>();
        punishments.put(10, List.of("kick %player%"));
        PluginConfig config = new PluginConfig(PluginConfig.DEFAULT_ALERT_FORMAT, 0, 1, 0.25, false,
                Map.of("SpeedA", new CheckConfig(true, punishments)));
        AtomicBoolean bypassing = new AtomicBoolean(true);
        PunishmentManager manager = new PunishmentManager(TestFixtures.plugin(), () -> config,
                uuid -> false, uuid -> bypassing.get());
        // Would dispatch through the (null) server and throw if bypass did not stop it.
        manager.handle(flag(9, 10));
        bypassing.set(false);
        assertTrue(manager.due(flag(10, 11), thresholds(), false).isEmpty(), "bypass leaves nothing owed");
    }

    @Test
    void notExemptRunsCrossedThresholds() {
        assertEquals(List.of(10), List.copyOf(manager().due(flag(9, 10), thresholds(), false).keySet()));
    }

    @Test
    void thresholdCrossedWhileExemptRunsOnNextFlag() {
        PunishmentManager manager = manager();
        assertTrue(manager.due(flag(9, 10), thresholds(), true).isEmpty(), "exempt: nothing runs");
        assertTrue(manager.due(flag(10, 11), thresholds(), true).isEmpty());
        assertEquals(List.of(10), List.copyOf(manager.due(flag(11, 12), thresholds(), false).keySet()),
                "owed threshold runs once the exemption ended");
        assertTrue(manager.due(flag(12, 13), thresholds(), false).isEmpty(), "and only once");
    }

    @Test
    void owedThresholdAboveCurrentVlDoesNotRun() {
        PunishmentManager manager = manager();
        manager.due(flag(9, 10), thresholds(), true);
        assertTrue(manager.due(flag(3, 4), thresholds(), false).isEmpty());
    }

    @Test
    void forgetDropsOwedThresholds() {
        PunishmentManager manager = manager();
        manager.due(flag(9, 10), thresholds(), true);
        manager.forget(STEVE);
        assertTrue(manager.due(flag(10, 11), thresholds(), false).isEmpty());
    }

    @Test
    void alertFormatReplacesPlaceholders() {
        Violation v = new Violation(UUID.randomUUID(), "Steve", "SpeedA",
                CheckCategory.MOVEMENT, false, 2, 3, "speed=0.5", 0L);
        assertEquals("Steve SpeedA 3.0 speed=0.5", AlertManager.format("%player% %check% %vl% %debug%", v));
    }
}
