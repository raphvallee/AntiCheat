package me.raph.anticheat.check.impl.packet;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.ClientPacketHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.network.ClientPacket;

import java.util.Locale;

/**
 * Rotation with a pitch outside -90 to 90, or a non finite position or rotation. The vanilla client clamps the
 * pitch and never sends NaN or infinity; cheats that "look through" the ground or crash servers do.
 *
 * <p>Reference for {@link ClientPacketHandler}: a stateless protocol check on the raw packet.
 */
@CheckInfo(name = "BadPackets", type = "A", category = CheckCategory.PACKET,
        description = "Sent an impossible rotation or a non finite position")
public final class BadPacketsA extends Check implements ClientPacketHandler {

    private static final float MAX_PITCH = 90f;

    public BadPacketsA(PlayerData data) {
        super(data);
    }

    @Override
    public void handleClientPacket(ClientPacket packet, long receivedNanos) {
        if (!(packet instanceof ClientPacket.Flying flying)) {
            return;
        }
        if (flying.hasPosition() && !flying.position().isFinite()) {
            flag("position=" + flying.position());
            return;
        }
        if (!flying.hasRotation()) {
            return;
        }
        if (!Float.isFinite(flying.yaw()) || !Float.isFinite(flying.pitch())
                || Math.abs(flying.pitch()) > MAX_PITCH) {
            flag(String.format(Locale.ROOT, "yaw=%s pitch=%s", flying.yaw(), flying.pitch()));
        }
    }
}
