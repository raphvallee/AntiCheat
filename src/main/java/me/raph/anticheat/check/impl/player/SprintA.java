package me.raph.anticheat.check.impl.player;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.ClientPacketHandler;
import me.raph.anticheat.client.ClientPlayer;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.network.ClientPacket;

/**
 * Started sprinting with 6 food or less. The vanilla client refuses to, unless it may fly.
 *
 * <p>Reference for latency compensation: food and abilities come from the server, so the check uses every value the
 * client may have right now ({@link me.raph.anticheat.latency.Compensated#allMatch}). A player who just ate is
 * never flagged, even if the food update is still on its way.
 */
@CheckInfo(name = "Sprint", type = "A", category = CheckCategory.PLAYER, maxBuffer = 1.0,
        description = "Started sprinting while too hungry")
public final class SprintA extends Check implements ClientPacketHandler {

    public SprintA(PlayerData data) {
        super(data);
    }

    @Override
    public void handleClientPacket(ClientPacket packet, long receivedNanos) {
        if (!(packet instanceof ClientPacket.EntityAction action)
                || action.action() != ClientPacket.EntityActionType.START_SPRINTING || isExempt()) {
            return;
        }
        boolean tooHungry = self().health().allMatch(health -> !health.canSprint());
        boolean cannotFly = self().abilities().allMatch(abilities -> !abilities.mayFly());
        if (tooHungry && cannotFly) {
            ClientPlayer.Health health = self().health().confirmed();
            if (increaseBuffer(1.0)) {
                flag("food=" + health.food());
            }
        } else {
            decreaseBuffer(0.25);
        }
    }
}
