package me.raph.anticheat.check.impl.player;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.ClientTickHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.update.ClientTickUpdate;

import java.util.Locale;

/**
 * Game running faster than 20 ticks per second ("timer").
 *
 * <p>Every client tick should take 50 ms. The balance adds the time each tick was early by, and removes the time it
 * was late by, down to a floor: a lag spike makes ticks arrive late and then in a burst, which only spends the
 * credit the late ticks built. A balance above the limit means the client produced more ticks than real time
 * allows.
 *
 * <p>Reference for {@link ClientTickHandler}. Experimental: alerts only, never punishes.
 */
@CheckInfo(name = "Timer", type = "A", category = CheckCategory.PLAYER, maxBuffer = 2.0, experimental = true,
        description = "Game running faster than normal")
public final class TimerA extends Check implements ClientTickHandler {

    private static final long TICK_NANOS = 50_000_000L;
    /**
     * Ahead of real time by this much (2.5 ticks) means a faster game.
     */
    private static final long LIMIT_NANOS = 125_000_000L;
    /**
     * Credit kept from late ticks, so a lag spike cannot be followed by a long burst.
     */
    private static final long FLOOR_NANOS = -1_000_000_000L;

    private long balance;

    public TimerA(PlayerData data) {
        super(data);
    }

    @Override
    public void handleClientTick(ClientTickUpdate update) {
        if (update.deltaNanos() < 0L) {
            return;
        }
        if (isExempt()) {
            balance = 0L;
            return;
        }
        balance = Math.max(FLOOR_NANOS, balance + TICK_NANOS - update.deltaNanos());
        if (isDebugging()) {
            debug(String.format(Locale.ROOT, "delta=%.1fms balance=%.1fms", update.deltaMillis(),
                    balance / 1_000_000.0));
        }
        if (balance > LIMIT_NANOS) {
            if (increaseBuffer(1.0)) {
                flag(String.format(Locale.ROOT, "balance=%.1fms", balance / 1_000_000.0));
            }
            balance = 0L;
        } else {
            decreaseBuffer(0.005);
        }
    }
}
