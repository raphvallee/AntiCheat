package me.raph.anticheat.check.impl.combat;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.CombatHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.update.AttackUpdate;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.util.MathUtil;

import java.util.Locale;

/**
 * Melee attacks from further away than survival reach.
 *
 * <p>Measures from the attacker's eye to the closest point of the target's hitbox (grown by
 * {@value #HITBOX_EXPAND}, as the client does). The server sees the target slightly ahead of what the
 * attacker saw, so the limit grows with how fast both moved and with the attacker's ping. Creative and
 * spectator players are exempt through the central exemptions.
 */
@CheckInfo(name = "Reach", category = CheckCategory.COMBAT, description = "Attacks from too far away")
public final class ReachA extends Check implements CombatHandler {

    private static final double MAX_REACH = 3.1;
    private static final double HITBOX_EXPAND = 0.1;
    /**
     * Ping above this is treated as this, so very laggy players cannot get an unlimited allowance.
     */
    private static final int MAX_PING_MS = 500;
    private static final double MS_PER_TICK = 50.0;
    /**
     * The client draws other entities a couple of ticks behind their real position.
     */
    private static final double INTERPOLATION_TICKS = 2.0;

    private static final double BUFFER_DECAY = 0.5;

    public ReachA(PlayerData data) {
        super(data);
    }

    @Override
    public void handleAttack(AttackUpdate update) {
        if (isExempt()) {
            return;
        }
        Box box = update.targetBox().expand(HITBOX_EXPAND);
        double distance = MathUtil.distanceToBox(
                update.attackerEye().x(), update.attackerEye().y(), update.attackerEye().z(),
                box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());

        double pingTicks = Math.min(update.attackerPingMs(), MAX_PING_MS) / MS_PER_TICK;
        double allowance = update.attackerMovement() + update.targetMovement() * (pingTicks + INTERPOLATION_TICKS);
        double limit = MAX_REACH + allowance;

        if (isDebugging()) {
            debug(String.format(Locale.ROOT, "distance=%.3f limit=%.3f ping=%d buffer=%.2f",
                    distance, limit, update.attackerPingMs(), buffer()));
        }

        if (distance > limit) {
            if (increaseBuffer(1.0)) {
                flag(String.format(Locale.ROOT, "distance=%.3f limit=%.3f ping=%d",
                        distance, limit, update.attackerPingMs()));
            }
        } else {
            decreaseBuffer(BUFFER_DECAY);
        }
    }
}
