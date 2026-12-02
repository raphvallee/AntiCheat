package me.raph.anticheat.network;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PlayerConnectionTest {

    @Test
    void transactionIdsNeverOverlapTheShortRange() {
        int[] counters = {0, 1, 2, 0x3FFF_FFFE, 0x3FFF_FFFF, 0x4000_0000, Integer.MAX_VALUE, -1, Integer.MIN_VALUE};
        for (int counter : counters) {
            int id = PlayerConnection.transactionId(counter);
            assertTrue(id < Short.MIN_VALUE, "counter " + counter + " gave " + id);
            assertTrue(PlayerConnection.isTransactionId(id), "counter " + counter);
        }
        assertEquals(PlayerConnection.transactionId(0), PlayerConnection.transactionId(0x4000_0000), "ids wrap around");
    }

    @Test
    void grimAndPositiveIdsAreNotOurs() {
        // Grim sends (short) -(counter & 0x7FFF): 0 to -32767. -32768 is the last short, keep it out too.
        for (int id = Short.MIN_VALUE; id <= 0; id++) {
            assertFalse(PlayerConnection.isTransactionId(id), "id " + id);
        }
        assertFalse(PlayerConnection.isTransactionId(1));
        assertFalse(PlayerConnection.isTransactionId(Integer.MAX_VALUE));
        assertFalse(PlayerConnection.isTransactionId(Integer.MIN_VALUE));
    }

    @Test
    void onlyPingsThisConnectionSentAreClaimed() {
        PlayerConnection connection = new PlayerConnection(null);
        int first = connection.nextTransactionId();
        int second = connection.nextTransactionId();
        assertNotEquals(first, second);

        assertFalse(connection.claimSent(-5), "a Grim ping is foreign");
        assertFalse(connection.claimSent(PlayerConnection.transactionId(1000)), "in range but never sent");
        assertFalse(new PlayerConnection(null).claimSent(first), "sent by another connection");

        assertTrue(connection.claimSent(first));
        assertFalse(connection.claimSent(first), "claimed once");
        assertTrue(connection.claimSent(second));
    }
}
