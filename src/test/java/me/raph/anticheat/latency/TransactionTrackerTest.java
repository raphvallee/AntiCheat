package me.raph.anticheat.latency;

import me.raph.anticheat.network.PlayerConnection;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class TransactionTrackerTest {

    static final int T1 = PlayerConnection.transactionId(0);
    static final int T2 = PlayerConnection.transactionId(1);

    static TransactionTracker tracker() {
        return new TransactionTracker(new PlayerConnection(null), NOPLogger.NOP_LOGGER);
    }

    @Test
    void runsTasksWhenTheirTransactionIsAnswered() {
        TransactionTracker tracker = tracker();
        List<String> ran = new ArrayList<>();
        tracker.afterConfirmed(() -> ran.add("first"));
        tracker.onSent(T1, 0L);
        tracker.afterConfirmed(() -> ran.add("second"));
        tracker.onSent(T2, 10L);

        assertTrue(ran.isEmpty());
        TransactionTracker.Ack ack = tracker.onPong(T1, 1_000_000L);
        assertEquals(TransactionTracker.AckResult.IN_ORDER, ack.result());
        assertEquals(List.of("first"), ran);
        assertEquals(1, tracker.pingMillis());

        tracker.onPong(T2, 20L);
        assertEquals(List.of("first", "second"), ran);
        assertEquals(0, tracker.pending());
    }

    @Test
    void runsAtOnceWhenAlreadyAnswered() {
        TransactionTracker tracker = tracker();
        tracker.onSent(T1, 0L);
        tracker.onPong(T1, 0L);
        List<String> ran = new ArrayList<>();
        tracker.whenPossiblyReceived(() -> ran.add("now"));
        assertEquals(List.of("now"), ran);
    }

    @Test
    void skippingAnswersConfirmsEverythingBefore() {
        TransactionTracker tracker = tracker();
        List<Integer> ran = new ArrayList<>();
        tracker.afterConfirmed(() -> ran.add(1));
        tracker.onSent(T1, 0L);
        tracker.afterConfirmed(() -> ran.add(2));
        tracker.onSent(T2, 0L);

        TransactionTracker.Ack ack = tracker.onPong(T2, 0L);
        assertEquals(TransactionTracker.AckResult.SKIPPED, ack.result());
        assertEquals(List.of(1, 2), ran);
        assertEquals(TransactionTracker.AckResult.UNKNOWN, tracker.onPong(T1, 0L).result(), "already answered");
    }

    @Test
    void ignoresForeignPings() {
        TransactionTracker tracker = tracker();
        tracker.onSent(T1, 0L);
        assertEquals(TransactionTracker.AckResult.FOREIGN, tracker.onPong(5, 0L).result());
        assertEquals(1, tracker.pending());
    }

    @Test
    void grimPongIsForeignNotUnknown() {
        TransactionTracker tracker = tracker();
        tracker.onSent(T1, 0L);
        tracker.onSent(T2, 0L);
        // Grim's ids are 0 to -32767: answers to its pings must not count as unknown or skipped answers of ours.
        for (int grimId : new int[]{0, -1, -2, -32767, Short.MIN_VALUE}) {
            assertEquals(TransactionTracker.AckResult.FOREIGN, tracker.onPong(grimId, 0L).result(), "id " + grimId);
        }
        assertEquals(2, tracker.pending());
        assertEquals(TransactionTracker.AckResult.IN_ORDER, tracker.onPong(T1, 0L).result());
    }

    @Test
    void measuresOldestPending() {
        TransactionTracker tracker = tracker();
        assertEquals(0L, tracker.oldestPendingNanos(100L));
        tracker.onSent(T1, 100L);
        tracker.onSent(T2, 200L);
        assertEquals(400L, tracker.oldestPendingNanos(500L));
    }

    @Test
    void flushRunsEverything() {
        TransactionTracker tracker = tracker();
        List<String> ran = new ArrayList<>();
        tracker.onSent(T1, 0L);
        tracker.afterConfirmed(() -> ran.add("late"));
        tracker.flush();
        assertEquals(List.of("late"), ran);
        assertEquals(0, tracker.pending());
        // Still usable afterwards.
        tracker.afterConfirmed(() -> ran.add("next"));
        tracker.onSent(T2, 0L);
        tracker.onPong(T2, 0L);
        assertEquals(List.of("late", "next"), ran);
    }

    @Test
    void aFailingTaskDoesNotStopTheOthers() {
        TransactionTracker tracker = tracker();
        List<String> ran = new ArrayList<>();
        tracker.afterConfirmed(() -> {
            throw new IllegalStateException("boom");
        });
        tracker.afterConfirmed(() -> ran.add("after"));
        tracker.onSent(T1, 0L);
        tracker.onPong(T1, 0L);
        assertEquals(List.of("after"), ran);
    }
}
