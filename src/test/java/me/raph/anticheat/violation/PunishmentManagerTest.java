package me.raph.anticheat.violation;

import me.raph.anticheat.check.CheckCategory;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PunishmentManagerTest {

    private static NavigableMap<Integer, String> thresholds() {
        NavigableMap<Integer, String> map = new TreeMap<>();
        map.put(10, "kick");
        map.put(20, "ban");
        return map;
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
    void alertFormatReplacesPlaceholders() {
        Violation v = new Violation(UUID.randomUUID(), "Steve", "SpeedA",
                CheckCategory.MOVEMENT, false, 2, 3, "speed=0.5", 0L);
        assertEquals("Steve SpeedA 3.0 speed=0.5", AlertManager.format("%player% %check% %vl% %debug%", v));
    }
}
