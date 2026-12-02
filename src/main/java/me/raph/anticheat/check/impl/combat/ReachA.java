package me.raph.anticheat.check.impl.combat;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.CombatHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.update.AttackUpdate;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.util.MathUtil;

import java.util.Locale;

/**
 * Melee attacks from further away than the attacker's reach.
 *
 * <p>With the client view (the usual case), the target is every place the attacker's client may have shown it:
 * latency compensated positions plus the interpolation towards them, from
 * {@link me.raph.anticheat.client.ClientEntities#possibleBox}. The attacker eye is the last position their client
 * reported, at every eye height it may use. No ping based allowance is needed: the hit is judged against what the
 * attacker saw. The limit is the attacker's entity interaction range attribute as their client has it.
 *
 * <p>Without the client view (target unknown to it), it falls back to the server position of the target, grown with
 * how fast both moved and with the attacker's ping. Creative and spectator players are exempt through the central
 * exemptions.
 */
@CheckInfo(name = "Reach", category = CheckCategory.COMBAT, description = "Attacks from too far away")
public final class ReachA extends Check implements CombatHandler {

    /**
     * The client grows hitboxes by this much when picking the entity under the crosshair.
     */
    private static final double HITBOX_EXPAND = 0.1;
    /**
     * The client does not send a position for moves under 0.0002 blocks squared, and the last one may be 0.03
     * behind.
     */
    private static final double MOVEMENT_UNCERTAINTY = 0.03;
    /**
     * Fallback (no client view): ping above this is treated as this, so very laggy players cannot get an unlimited
     * allowance.
     */
    private static final int MAX_PING_MS = 500;
    private static final double MS_PER_TICK = 50.0;
    private static final double INTERPOLATION_TICKS = 2.0;
    private static final double FALLBACK_EXTRA = 0.1;

    private static final double BUFFER_DECAY = 0.5;

    public ReachA(PlayerData data) {
        super(data);
    }

    @Override
    public void handleAttack(AttackUpdate update) {
        if (isExempt()) {
            return;
        }
        Box clientBox = update.clientTargetBox();
        Vec3 feet = self().position();
        if (clientBox != null && feet != null) {
            compensated(update, clientBox.expand(HITBOX_EXPAND), feet);
        } else {
            fallback(update);
        }
    }

    private void compensated(AttackUpdate update, Box target, Vec3 feet) {
        double distance = Double.MAX_VALUE;
        for (double eyeHeight : self().possibleEyeHeights()) {
            distance = Math.min(distance, target.distanceTo(feet.add(0.0, eyeHeight, 0.0)));
        }
        double limit = update.attackerReach() + MOVEMENT_UNCERTAINTY;
        check(distance, limit, "compensated");
    }

    private void fallback(AttackUpdate update) {
        Box box = update.targetBox().expand(HITBOX_EXPAND);
        double distance = MathUtil.distanceToBox(
                update.attackerEye().x(), update.attackerEye().y(), update.attackerEye().z(),
                box.minX(), box.minY(), box.minZ(), box.maxX(), box.maxY(), box.maxZ());
        double pingTicks = Math.min(update.attackerPingMs(), MAX_PING_MS) / MS_PER_TICK;
        double allowance = update.attackerMovement() + update.targetMovement() * (pingTicks + INTERPOLATION_TICKS);
        check(distance, update.attackerReach() + FALLBACK_EXTRA + allowance, "server");
    }

    private void check(double distance, double limit, String mode) {
        if (isDebugging()) {
            debug(String.format(Locale.ROOT, "distance=%.3f limit=%.3f mode=%s ping=%d buffer=%.2f",
                    distance, limit, mode, latency().pingMillis(), buffer()));
        }
        if (distance > limit) {
            if (increaseBuffer(1.0)) {
                flag(String.format(Locale.ROOT, "distance=%.3f limit=%.3f mode=%s", distance, limit, mode));
            }
        } else {
            decreaseBuffer(BUFFER_DECAY);
        }
    }
}
