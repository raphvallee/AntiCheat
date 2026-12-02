package me.raph.anticheat.check;

/**
 * Broad family a check belongs to. The category decides which exemptions apply to the check,
 * see {@link me.raph.anticheat.data.ExemptionManager#isExempt(CheckCategory)}.
 */
public enum CheckCategory {
    /**
     * Movement checks. Every exemption applies.
     */
    MOVEMENT,
    /**
     * Combat checks. Only join, teleport, world change and game mode exemptions apply, otherwise every hit taken
     * would exempt the attacker.
     */
    COMBAT,
    /**
     * Player state checks (sprinting, inventory, interaction). Every exemption applies.
     */
    PLAYER,
    /**
     * Protocol checks: packets that are invalid or out of order whatever the player is doing. No exemption
     * applies, a vanilla client never sends them.
     */
    PACKET,
    /**
     * Flags mirrored from another anticheat (Grim, through the optional bridge). No check of this plugin uses it.
     * No exemption applies: the other plugin already decided.
     */
    EXTERNAL
}
