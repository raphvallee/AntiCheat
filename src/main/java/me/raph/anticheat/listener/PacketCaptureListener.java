package me.raph.anticheat.listener;

import com.github.retrooper.packetevents.event.PacketListener;
import com.github.retrooper.packetevents.event.PacketReceiveEvent;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.manager.server.ServerVersion;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.packettype.PacketTypeCommon;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.Location;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientAttack;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientPlayerFlying;
import com.github.retrooper.packetevents.wrapper.play.client.WrapperPlayClientTeleportConfirm;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerPlayerPositionAndLook;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.network.PacketInbox;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.update.Vec3;
import org.jspecify.annotations.Nullable;

import java.util.UUID;

/**
 * Network thread half of the packet pipeline: copies the packets the anticheat needs into the player's
 * {@link PacketInbox}. {@link PacketInputDispatcher} processes them on the main thread.
 *
 * <p>Runs on Netty threads for every packet of every player, so it stays cheap and touches nothing but the
 * inbox: it compares the packet type first, decodes only the packets it needs and copies their values into a
 * {@link PacketInput} (a wrapper is tied to the packet buffer and must not leave this class).
 *
 * <p>Registered at {@code MONITOR}: it only reads, and skips packets another plugin cancelled, because the server
 * never sees those either. Packets of players without data yet (still logging in) are ignored.
 */
public final class PacketCaptureListener implements PacketListener {

    private final PlayerDataManager dataManager;

    public PacketCaptureListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
    }

    @Override
    public void onPacketReceive(PacketReceiveEvent event) {
        if (event.isCancelled()) {
            return;
        }
        PacketTypeCommon type = event.getPacketType();
        if (WrapperPlayClientPlayerFlying.isFlying(type)) {
            captureMove(event);
        } else if (type == PacketType.Play.Client.ATTACK) {
            captureAttack(event);
        } else if (type == PacketType.Play.Client.TELEPORT_CONFIRM) {
            captureTeleportConfirm(event);
        }
    }

    @Override
    public void onPacketSend(PacketSendEvent event) {
        if (event.isCancelled() || event.getPacketType() != PacketType.Play.Server.PLAYER_POSITION_AND_LOOK) {
            return;
        }
        PacketInbox inbox = inbox(event.getUser());
        if (inbox != null) {
            int teleportId = new WrapperPlayServerPlayerPositionAndLook(event).getTeleportId();
            inbox.offer(new PacketInput.TeleportSent(teleportId));
        }
    }

    private void captureMove(PacketReceiveEvent event) {
        PacketInbox inbox = inbox(event.getUser());
        if (inbox == null) {
            return;
        }
        WrapperPlayClientPlayerFlying flying = new WrapperPlayClientPlayerFlying(event);
        // TODO(decision): rotation only and status only packets are dropped. Timer and aim checks will need them.
        if (!flying.hasPositionChanged()) {
            return;
        }
        Location location = flying.getLocation();
        inbox.offer(new PacketInput.Move(
                new Vec3(location.getX(), location.getY(), location.getZ()), flying.isOnGround()));
    }

    private void captureAttack(PacketReceiveEvent event) {
        PacketInbox inbox = inbox(event.getUser());
        if (inbox != null) {
            int entityId = new WrapperPlayClientAttack(event).getEntityId();
            inbox.offer(new PacketInput.Attack(entityId, System.currentTimeMillis()));
        }
    }

    private void captureTeleportConfirm(PacketReceiveEvent event) {
        PacketInbox inbox = inbox(event.getUser());
        if (inbox == null) {
            return;
        }
        WrapperPlayClientTeleportConfirm confirm = new WrapperPlayClientTeleportConfirm(event);
        // Since 26.3 the confirm carries the position the client ended up at.
        Vec3 position = event.getServerVersion().isNewerThanOrEquals(ServerVersion.V_26_3)
                ? new Vec3(confirm.getX(), confirm.getY(), confirm.getZ())
                : null;
        inbox.offer(new PacketInput.TeleportConfirm(confirm.getTeleportId(), position));
    }

    private @Nullable PacketInbox inbox(User user) {
        UUID uuid = user.getUUID();
        if (uuid == null) {
            return null;
        }
        PlayerData data = dataManager.get(uuid);
        return data == null ? null : data.inbox();
    }
}
