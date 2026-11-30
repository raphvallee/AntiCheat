package me.raph.anticheat.update;

import java.util.UUID;

/**
 * One melee attack by the player, as seen by every {@link me.raph.anticheat.check.handler.CombatHandler}.
 *
 * @param attackerEye           attacker eye position, from the last position the client reported before the attack
 * @param targetId              target entity id
 * @param targetBox             target bounding box (server side, not expanded)
 * @param distance              distance from {@code attackerEye} to the closest point of {@code targetBox}
 * @param timeSinceLastAttackMs milliseconds since the previous attack, {@link Long#MAX_VALUE} for the first one
 * @param attacksThisTick       attacks by this player during the current server tick, including this one
 * @param attackerPingMs        attacker latency in milliseconds, as reported by the server
 * @param attackerMovement      distance the attacker moved during their last move
 * @param targetMovement        distance the target moved during its last tick (player move or entity velocity)
 * @param attackerReach         attacker entity interaction range attribute
 */
public record AttackUpdate(
        Vec3 attackerEye,
        UUID targetId,
        Box targetBox,
        double distance,
        long timeSinceLastAttackMs,
        int attacksThisTick,
        int attackerPingMs,
        double attackerMovement,
        double targetMovement,
        double attackerReach
) {
}
