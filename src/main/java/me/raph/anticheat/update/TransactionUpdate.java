package me.raph.anticheat.update;

import me.raph.anticheat.latency.TransactionTracker;

/**
 * The client answered a transaction. Seen by every {@link me.raph.anticheat.check.handler.TransactionHandler},
 * after the latency compensated state it confirms was applied.
 *
 * @param id       the pong id
 * @param result   whether it answered in order, skipped some, or sent an id that was never sent
 * @param rttNanos round trip time of this transaction, -1 when unknown
 * @param pending  transactions still unanswered after this one
 */
public record TransactionUpdate(int id, TransactionTracker.AckResult result, long rttNanos, int pending) {
}
