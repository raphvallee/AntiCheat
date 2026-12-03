package me.raph.anticheat.listener;

import me.raph.anticheat.network.PlayerConnection;
import me.raph.anticheat.network.ServerPacket;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PacketCaptureListenerTest {

    @Test
    void foreignPingIsNotATransaction() {
        PlayerConnection connection = new PlayerConnection(null);
        // Grim's ping ids: the tracker must never wait for their answers (Grim cancels them).
        assertInstanceOf(ServerPacket.Other.class, PacketCaptureListener.ping(connection, -1));
        assertInstanceOf(ServerPacket.Other.class, PacketCaptureListener.ping(connection, -32767));
        assertInstanceOf(ServerPacket.Other.class, PacketCaptureListener.ping(connection, 42));
        assertInstanceOf(ServerPacket.Other.class,
                PacketCaptureListener.ping(connection, PlayerConnection.transactionId(7)), "in range, never sent");
    }
}
