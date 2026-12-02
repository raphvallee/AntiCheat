package me.raph.anticheat.latency;

import org.junit.jupiter.api.Test;

import java.util.List;

import static me.raph.anticheat.latency.TransactionTrackerTest.T1;
import static me.raph.anticheat.latency.TransactionTrackerTest.T2;

import static org.junit.jupiter.api.Assertions.*;

class CompensatedTest {

    @Test
    void followsTheThreeStatesOfAChange() {
        TransactionTracker tracker = TransactionTrackerTest.tracker();
        tracker.onSent(T1, 0L);
        Compensated<Integer> food = tracker.compensated(20);

        // Sent between transaction 1 and 2.
        food.set(4);
        tracker.onSent(T2, 0L);
        assertEquals(20, food.confirmed());
        assertEquals(4, food.latest());
        assertEquals(List.of(20), food.possible(), "client has not answered the transaction before the change");

        tracker.onPong(T1, 0L);
        assertEquals(List.of(20, 4), food.possible(), "client may have it now");
        assertTrue(food.anyMatch(value -> value == 4));
        assertFalse(food.allMatch(value -> value == 4));

        tracker.onPong(T2, 0L);
        assertEquals(4, food.confirmed());
        assertEquals(List.of(4), food.possible());
        assertTrue(food.isSettled());
    }

    @Test
    void possibleRightAwayWhenThePreviousTransactionIsAnswered() {
        TransactionTracker tracker = TransactionTrackerTest.tracker();
        tracker.onSent(T1, 0L);
        tracker.onPong(T1, 0L);
        Compensated<String> mode = tracker.compensated("survival");
        mode.set("creative");
        assertEquals(List.of("survival", "creative"), mode.possible());
    }

    @Test
    void chainedChangesConfirmInOrder() {
        TransactionTracker tracker = TransactionTrackerTest.tracker();
        Compensated<Integer> value = tracker.compensated(0);
        value.set(1);
        tracker.onSent(T1, 0L);
        value.set(2);
        tracker.onSent(T2, 0L);

        tracker.onPong(T1, 0L);
        assertEquals(1, value.confirmed());
        assertEquals(List.of(1, 2), value.possible());
        tracker.onPong(T2, 0L);
        assertEquals(2, value.confirmed());
    }

    @Test
    void clientChangesApplyAtOnceAndOverrideServerChangesInFlight() {
        TransactionTracker tracker = TransactionTrackerTest.tracker();
        Compensated<Boolean> flying = tracker.compensated(false);
        flying.set(true);
        flying.setNow(false);
        tracker.onSent(T1, 0L);
        tracker.onPong(T1, 0L);
        assertFalse(flying.confirmed(), "the late server change must not undo the client's own change");
        assertTrue(flying.isSettled());
    }

    @Test
    void updateDerivesFromLatest() {
        TransactionTracker tracker = TransactionTrackerTest.tracker();
        Compensated<Integer> value = tracker.compensated(1);
        value.update(v -> v + 1);
        value.update(v -> v + 1);
        assertEquals(3, value.latest());
        assertEquals(1, value.confirmed());
    }
}
