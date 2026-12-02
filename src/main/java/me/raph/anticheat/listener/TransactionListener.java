package me.raph.anticheat.listener;

import com.destroystokyo.paper.event.server.ServerTickEndEvent;
import me.raph.anticheat.data.PlayerDataManager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

/**
 * Sends one transaction to every player at the end of every server tick, after everything the tick sent. The
 * client's answer tells when it processed that tick: the base of all latency compensation.
 */
public final class TransactionListener implements Listener {

    private final PlayerDataManager dataManager;

    public TransactionListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTickEnd(ServerTickEndEvent event) {
        dataManager.sendTransactions();
    }
}
