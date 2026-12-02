package me.raph.anticheat.latency;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;

/**
 * A value as the client sees it, following server changes with latency compensation.
 *
 * <p>The server changes it with {@link #set(Object)} when it sends the packet. The client sees the new value only
 * later, so at any time the value is in one of three states:
 * <ul>
 *   <li>{@link #confirmed()}: what the client has for sure;</li>
 *   <li>{@link #possible()}: every value the client may have right now (the confirmed one, plus changes it may
 *       already have received);</li>
 *   <li>{@link #latest()}: what the server last sent, which the client will have soon.</li>
 * </ul>
 * A check that must never false flag uses {@link #allMatch(Predicate)} ("flag only if every value the client may
 * have forbids this") or {@link #anyMatch(Predicate)} ("allow if any value the client may have allows it").
 *
 * <p>Changes the client makes itself (it toggled flight, closed its inventory) apply at once with
 * {@link #setNow(Object)}. Main thread only.
 *
 * @param <T> value type, preferably immutable
 */
public final class Compensated<T> {

    private final TransactionTracker tracker;
    private final ArrayDeque<Pending<T>> pending = new ArrayDeque<>(2);
    private T confirmed;
    private T latest;

    Compensated(TransactionTracker tracker, T initial) {
        this.tracker = tracker;
        this.confirmed = initial;
        this.latest = initial;
    }

    /**
     * The server sent a new value. The client may have it once it answers the transaction sent before, and has it
     * for sure once it answers the next one.
     */
    public void set(T value) {
        latest = value;
        Pending<T> change = new Pending<>(value);
        pending.addLast(change);
        long seq = tracker.lastSent() + 1;
        tracker.schedule(seq - 1, () -> change.possible = true);
        tracker.schedule(seq, () -> confirm(change));
    }

    /**
     * Like {@link #set(Object)}, computed from {@link #latest()}. Handy for records:
     * {@code abilities.update(a -> a.withFlying(true))}.
     */
    public void update(UnaryOperator<T> change) {
        set(change.apply(latest));
    }

    /**
     * The client changed the value itself: it has it now, and earlier server changes still in flight are
     * overridden.
     */
    public void setNow(T value) {
        pending.clear();
        confirmed = value;
        latest = value;
    }

    private void confirm(Pending<T> change) {
        if (!pending.contains(change)) {
            return;
        }
        while (!pending.isEmpty()) {
            Pending<T> head = pending.pollFirst();
            confirmed = head.value;
            if (head == change) {
                return;
            }
        }
    }

    /**
     * The value the client has for sure.
     */
    public T confirmed() {
        return confirmed;
    }

    /**
     * The value the server sent last.
     */
    public T latest() {
        return latest;
    }

    /**
     * Every value the client may have right now, the confirmed one first. Never empty.
     */
    public List<T> possible() {
        if (pending.isEmpty()) {
            return List.of(confirmed);
        }
        List<T> values = new ArrayList<>(pending.size() + 1);
        values.add(confirmed);
        for (Pending<T> change : pending) {
            if (change.possible) {
                values.add(change.value);
            }
        }
        return values;
    }

    /**
     * Whether at least one value the client may have matches.
     */
    public boolean anyMatch(Predicate<? super T> predicate) {
        if (predicate.test(confirmed)) {
            return true;
        }
        for (Pending<T> change : pending) {
            if (change.possible && predicate.test(change.value)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether every value the client may have matches.
     */
    public boolean allMatch(Predicate<? super T> predicate) {
        if (!predicate.test(confirmed)) {
            return false;
        }
        for (Pending<T> change : pending) {
            if (change.possible && !predicate.test(change.value)) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether the client certainly has the latest value (nothing in flight).
     */
    public boolean isSettled() {
        return pending.isEmpty();
    }

    @Override
    public String toString() {
        return isSettled() ? String.valueOf(confirmed) : confirmed + " -> " + latest;
    }

    private static final class Pending<T> {
        private final T value;
        private boolean possible;

        private Pending(T value) {
            this.value = value;
        }
    }
}
