package me.raph.anticheat.check;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.check.handler.TickHandler;
import me.raph.anticheat.config.CheckConfig;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.violation.Violation;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import static me.raph.anticheat.check.CheckRegistry.entry;
import static org.junit.jupiter.api.Assertions.*;

class CheckTest {

    private final List<Violation> violations = new ArrayList<>();

    private PlayerData data(PluginConfig config, boolean bypass, List<CheckRegistry.Entry> checks) {
        PlayerData data = new PlayerData(TestFixtures.player("Steve", bypass), TestFixtures.plugin(),
                () -> config, violations::add, new CheckRegistry(checks));
        data.refreshPermissions();
        return data;
    }

    private TestCheck testCheck(PluginConfig config, boolean bypass) {
        return (TestCheck) data(config, bypass, List.of(entry(TestCheck.class, TestCheck::new))).checks().getFirst();
    }

    private TestCheck testCheck() {
        return testCheck(PluginConfig.defaults(), false);
    }

    @Test
    void missingCheckInfoThrows() {
        PlayerData data = data(PluginConfig.defaults(), false, List.of());
        assertThrows(IllegalStateException.class, () -> new NoInfoCheck(data));
    }

    @Test
    void idIsNamePlusType() {
        assertEquals("TestB", testCheck().id());
        assertEquals("TestB", Check.idOf(TestCheck.class));
    }

    @Test
    void registryKnowsIdsWithoutInstances() {
        CheckRegistry registry = new CheckRegistry(List.of(
                entry(TestCheck.class, TestCheck::new), entry(CountingTickCheck.class, CountingTickCheck::new)));
        assertEquals(List.of("TestB", "CountingA"), registry.ids());
    }

    @Test
    void registryRejectsDuplicateIds() {
        assertThrows(IllegalStateException.class, () -> new CheckRegistry(List.of(
                entry(TestCheck.class, TestCheck::new), entry(TestCheck.class, TestCheck::new))));
    }

    @Test
    void registryRejectsMissingCheckInfo() {
        assertThrows(IllegalStateException.class, () -> new CheckRegistry(List.of(entry(NoInfoCheck.class, NoInfoCheck::new))));
    }

    @Test
    void configLookupIsCaseInsensitive() {
        PluginConfig config = new PluginConfig(PluginConfig.DEFAULT_ALERT_FORMAT, 0, 1, 0.25, false,
                Map.of("testb", new CheckConfig(false, new TreeMap<>())));
        assertFalse(testCheck(config, false).isEnabled());
    }

    @Test
    void restoredVlIsNeverNegative() {
        TestCheck check = testCheck();
        check.restoreVl(4.5);
        assertEquals(4.5, check.vl(), 1e-9);
        check.restoreVl(-2);
        assertEquals(0.0, check.vl(), 1e-9);
    }

    @Test
    void bufferReturnsTrueOnlyAboveMax() {
        TestCheck check = testCheck();
        assertFalse(check.addBuffer(2));
        assertFalse(check.addBuffer(1)); // exactly 3 is not above 3
        assertTrue(check.addBuffer(0.5));
        assertEquals(3.5, check.buffer(), 1e-9);
    }

    @Test
    void bufferIsCappedAtTwiceMax() {
        TestCheck check = testCheck();
        assertTrue(check.addBuffer(100));
        assertEquals(6.0, check.buffer(), 1e-9);
    }

    @Test
    void bufferNeverGoesBelowZero() {
        TestCheck check = testCheck();
        check.addBuffer(1);
        check.removeBuffer(5);
        assertEquals(0.0, check.buffer(), 1e-9);
    }

    @Test
    void flagIncreasesVlAndReportsViolation() {
        TestCheck check = testCheck();
        check.fail("first");
        check.fail("second");
        assertEquals(2.0, check.vl(), 1e-9);
        assertEquals(2, violations.size());
        Violation last = violations.getLast();
        assertEquals("TestB", last.checkId());
        assertEquals(1.0, last.previousVl(), 1e-9);
        assertEquals(2.0, last.vl(), 1e-9);
        assertEquals("second", last.debug());
        assertEquals("Steve", last.playerName());
    }

    @Test
    void decayNeverGoesBelowZero() {
        TestCheck check = testCheck();
        check.fail("x");
        check.decayVl(0.25);
        assertEquals(0.75, check.vl(), 1e-9);
        check.decayVl(10);
        assertEquals(0.0, check.vl(), 1e-9);
    }

    @Test
    void disabledCheckDoesNotFlag() {
        PluginConfig config = new PluginConfig(PluginConfig.DEFAULT_ALERT_FORMAT, 0, 1, 0.25, false,
                Map.of("TestB", new CheckConfig(false, new TreeMap<>())));
        TestCheck check = testCheck(config, false);
        check.fail("x");
        assertEquals(0.0, check.vl(), 1e-9);
        assertTrue(violations.isEmpty());
    }

    @Test
    void exemptPlayerDoesNotFlag() {
        TestCheck check = testCheck();
        check.data().exemptions().exempt(ExemptType.JOIN, 10_000);
        check.fail("x");
        assertEquals(0.0, check.vl(), 1e-9);
        assertTrue(violations.isEmpty());
    }

    @Test
    void bypassPermissionAloneStillFlags() {
        TestCheck check = testCheck(PluginConfig.defaults(), true);
        assertFalse(check.data().isBypassing());
        check.fail("x");
        assertEquals(1.0, check.vl(), 1e-9);
        assertEquals(1, violations.size());
    }

    @Test
    void bypassingPlayerStillFlags() {
        TestCheck check = testCheck(PluginConfig.defaults(), true);
        check.data().setBypassing(true);
        check.fail("x");
        assertEquals(1.0, check.vl(), 1e-9);
        assertEquals(1, violations.size(), "bypass only skips punishments");
    }

    @Test
    void losingBypassPermissionTurnsBypassOff() {
        TestCheck check = testCheck(PluginConfig.defaults(), false);
        check.data().setBypassing(true);
        check.data().refreshPermissions();
        assertFalse(check.data().isBypassing());
    }

    @Test
    void reloadUpdatesEnabledFlag() {
        TestCheck check = testCheck();
        PluginConfig disabled = new PluginConfig(PluginConfig.DEFAULT_ALERT_FORMAT, 0, 1, 0.25, false,
                Map.of("TestB", new CheckConfig(false, new TreeMap<>())));
        check.data().applyConfig(disabled, "");
        assertFalse(check.isEnabled());
        check.data().applyConfig(PluginConfig.defaults(), "");
        assertTrue(check.isEnabled());
    }

    @Test
    void throwingCheckIsDisabledWithoutBreakingOthers() {
        PlayerData data = data(PluginConfig.defaults(), false, List.of(
                entry(BrokenTickCheck.class, BrokenTickCheck::new),
                entry(CountingTickCheck.class, CountingTickCheck::new)));
        Check broken = data.checks().get(0);
        CountingTickCheck counting = (CountingTickCheck) data.checks().get(1);

        data.handleTick();
        data.handleTick();

        assertTrue(broken.hasFailed());
        assertFalse(broken.isActive());
        assertEquals(2, counting.ticks);
    }

    @CheckInfo(name = "Test", type = "B", category = CheckCategory.MOVEMENT, description = "test", maxBuffer = 3)
    static final class TestCheck extends Check {
        TestCheck(PlayerData data) {
            super(data);
        }

        boolean addBuffer(double amount) {
            return increaseBuffer(amount);
        }

        void removeBuffer(double amount) {
            decreaseBuffer(amount);
        }

        void fail(String debug) {
            flag(debug);
        }
    }

    static final class NoInfoCheck extends Check {
        NoInfoCheck(PlayerData data) {
            super(data);
        }
    }

    @CheckInfo(name = "Broken", category = CheckCategory.PLAYER, description = "always throws")
    static final class BrokenTickCheck extends Check implements TickHandler {
        BrokenTickCheck(PlayerData data) {
            super(data);
        }

        @Override
        public void handleTick() {
            throw new IllegalStateException("boom");
        }
    }

    @CheckInfo(name = "Counting", category = CheckCategory.PLAYER, description = "counts ticks")
    static final class CountingTickCheck extends Check implements TickHandler {
        int ticks;

        CountingTickCheck(PlayerData data) {
            super(data);
        }

        @Override
        public void handleTick() {
            ticks++;
        }
    }
}
