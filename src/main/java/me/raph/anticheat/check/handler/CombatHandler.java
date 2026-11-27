package me.raph.anticheat.check.handler;

import me.raph.anticheat.update.AttackUpdate;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to receive every melee attack the player makes.
 */
public interface CombatHandler {

    /**
     * Called for every melee attack by the player, after the combat tracker has been updated.
     *
     * @param update immutable snapshot of the attack
     */
    void handleAttack(AttackUpdate update);
}
