package me.raph.anticheat.check.impl.packet;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.TransactionHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.update.TransactionUpdate;

/**
 * Transaction answers out of order, or for transactions never sent. A vanilla client answers every ping in the order
 * it received them; clients that delay or fake answers to hide their latency ("ping spoof", some "blink" modules)
 * do not.
 *
 * <p>Reference for {@link TransactionHandler}.
 */
@CheckInfo(name = "BadPackets", type = "B", category = CheckCategory.PACKET, maxBuffer = 2.0,
        description = "Answered transactions out of order or that were never sent")
public final class BadPacketsB extends Check implements TransactionHandler {

    public BadPacketsB(PlayerData data) {
        super(data);
    }

    @Override
    public void handleTransaction(TransactionUpdate update) {
        if (update.result() == TransactionTracker.AckResult.IN_ORDER) {
            decreaseBuffer(0.05);
            return;
        }
        if (increaseBuffer(1.0)) {
            flag("result=" + update.result() + " id=" + update.id() + " pending=" + update.pending());
        }
    }
}
