package me.raph.anticheat.data.tracker;

import java.util.UUID;

/**
 * Shared combat state of one player. Updated exactly once per attack by the combat listener.
 */
public final class CombatTracker {

    private long lastAttackTime;
    private UUID lastTarget;
    private int attacksThisTick;
    private int lastAttackTick = Integer.MIN_VALUE;
    private long timeSinceLastAttack = Long.MAX_VALUE;

    /**
     * Records one attack.
     *
     * @param target     attacked entity
     * @param now        current epoch millis
     * @param serverTick current server tick number
     */
    public void process(UUID target, long now, int serverTick) {
        timeSinceLastAttack = lastAttackTime == 0L ? Long.MAX_VALUE : now - lastAttackTime;
        lastAttackTime = now;
        lastTarget = target;
        if (serverTick != lastAttackTick) {
            attacksThisTick = 0;
            lastAttackTick = serverTick;
        }
        attacksThisTick++;
    }

    /**
     * Epoch millis of the last attack, 0 if none yet.
     */
    public long lastAttackTime() {
        return lastAttackTime;
    }

    /**
     * Milliseconds between the last two attacks, {@link Long#MAX_VALUE} after the first one.
     */
    public long timeSinceLastAttack() {
        return timeSinceLastAttack;
    }

    public UUID lastTarget() {
        return lastTarget;
    }

    /**
     * Attacks during the tick of the last attack, including it.
     */
    public int attacksThisTick() {
        return attacksThisTick;
    }
}
