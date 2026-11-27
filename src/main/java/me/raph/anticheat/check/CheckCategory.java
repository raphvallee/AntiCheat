package me.raph.anticheat.check;

/**
 * Broad family a check belongs to. The category decides which exemptions apply to the check,
 * see {@link me.raph.anticheat.data.ExemptionManager#isExempt(CheckCategory)}.
 */
public enum CheckCategory {
    MOVEMENT,
    COMBAT,
    PLAYER
}
