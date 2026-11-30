package me.raph.anticheat.data;

import me.raph.anticheat.check.CheckCategory;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ExemptionManagerTest {

    private final ExemptionManager exemptions = new ExemptionManager();

    @Test
    void moveLimitedExemptionEndsAfterItsMoves() {
        exemptions.exemptForMoves(ExemptType.TELEPORT, 2, 10_000);
        assertTrue(exemptions.isExempt(ExemptType.TELEPORT));
        exemptions.consumeMove();
        assertTrue(exemptions.isExempt(ExemptType.TELEPORT), "second move still exempt");
        exemptions.consumeMove();
        assertFalse(exemptions.isExempt(ExemptType.TELEPORT));
        assertFalse(exemptions.isExempt(CheckCategory.MOVEMENT));
    }

    @Test
    void moveLimitedExemptionAlsoEndsWithTime() {
        exemptions.exemptForMoves(ExemptType.TELEPORT, 5, 0);
        assertFalse(exemptions.isExempt(ExemptType.TELEPORT));
    }

    @Test
    void consumingMovesLeavesTimedTypesAlone() {
        exemptions.exempt(ExemptType.JOIN, 10_000);
        exemptions.consumeMove();
        exemptions.consumeMove();
        assertTrue(exemptions.isExempt(ExemptType.JOIN));
    }

    @Test
    void repeatedTeleportNeverShortensRemainingMoves() {
        exemptions.exemptForMoves(ExemptType.TELEPORT, 3, 10_000);
        exemptions.exemptForMoves(ExemptType.TELEPORT, 1, 10_000);
        exemptions.consumeMove();
        assertTrue(exemptions.isExempt(ExemptType.TELEPORT));
    }

    @Test
    void combatIgnoresVelocity() {
        exemptions.exempt(ExemptType.VELOCITY, 10_000);
        assertTrue(exemptions.isExempt(CheckCategory.MOVEMENT));
        assertFalse(exemptions.isExempt(CheckCategory.COMBAT));
    }
}
