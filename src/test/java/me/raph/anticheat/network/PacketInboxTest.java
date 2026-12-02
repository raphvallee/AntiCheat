package me.raph.anticheat.network;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

class PacketInboxTest {

    private static PacketInput attack(int id) {
        return new ClientPacket.Attack(id);
    }

    private static PacketInput next(PacketInbox inbox) {
        PacketInbox.Received received = inbox.poll();
        return received == null ? null : received.input();
    }

    @Test
    void stampsCaptureTime() {
        PacketInbox inbox = new PacketInbox(4);
        inbox.offer(attack(1), 42L);
        PacketInbox.Received received = inbox.poll();
        assertNotNull(received);
        assertEquals(42L, received.nanoTime());
    }

    @Test
    void keepsArrivalOrder() {
        PacketInbox inbox = new PacketInbox(8);
        inbox.offer(attack(1));
        inbox.offer(attack(2));
        inbox.offer(attack(3));
        assertEquals(attack(1), next(inbox));
        assertEquals(attack(2), next(inbox));
        assertEquals(attack(3), next(inbox));
        assertNull(inbox.poll());
        assertEquals(0, inbox.size());
    }

    @Test
    void overflowDropsEverythingUntilCleared() {
        PacketInbox inbox = new PacketInbox(2);
        assertTrue(inbox.offer(attack(1)));
        assertTrue(inbox.offer(attack(2)));
        assertFalse(inbox.offer(attack(3)), "full");

        assertEquals(attack(1), next(inbox));
        // Room again, but accepting now would leave a hole where input 3 was.
        assertFalse(inbox.offer(attack(4)), "still recovering");

        assertTrue(inbox.clearIfOverflowed());
        assertNull(inbox.poll(), "inputs from before the hole are discarded");
        assertEquals(0, inbox.size());
        assertTrue(inbox.offer(attack(5)));
        assertEquals(attack(5), next(inbox));
    }

    @Test
    void clearIfOverflowedDoesNothingWithoutOverflow() {
        PacketInbox inbox = new PacketInbox(4);
        inbox.offer(attack(1));
        assertFalse(inbox.clearIfOverflowed());
        assertEquals(attack(1), next(inbox));
    }

    @Test
    void rejectsNonPositiveCapacity() {
        assertThrows(IllegalArgumentException.class, () -> new PacketInbox(0));
    }

    @Test
    void neverHoldsMoreThanCapacityUnderConcurrentProducers() throws InterruptedException {
        int capacity = 100;
        PacketInbox inbox = new PacketInbox(capacity);
        int producers = 4;
        CountDownLatch start = new CountDownLatch(1);
        try (ExecutorService pool = Executors.newFixedThreadPool(producers)) {
            for (int p = 0; p < producers; p++) {
                pool.submit(() -> {
                    start.await();
                    for (int i = 0; i < 1000; i++) {
                        inbox.offer(attack(i));
                    }
                    return null;
                });
            }
            start.countDown();
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }
        assertEquals(capacity, inbox.size());
        int polled = 0;
        while (inbox.poll() != null) {
            polled++;
        }
        assertEquals(capacity, polled);
    }
}
