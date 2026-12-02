package me.raph.anticheat.check.handler;

import me.raph.anticheat.update.TransactionUpdate;

/**
 * Implement on a {@link me.raph.anticheat.check.Check} to see every answer to a transaction: order, unknown ids and
 * round trip time. The base of ping spoof and "blink" checks.
 */
public interface TransactionHandler {

    void handleTransaction(TransactionUpdate update);
}
