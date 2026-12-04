package me.raph.anticheat.api;

import me.raph.anticheat.server.Outcome;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/**
 * Something the anticheat held against a player: a flag, a suppressed flag, a setback, a check failure, a kick, or
 * a near miss (near misses are only looked for in recorded players). Called on the main thread, from inside the
 * check pipeline: a handler must not change the player or the world right away (schedule it for later), and must be
 * quick.
 */
public final class OutcomeEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final Outcome outcome;
    private final boolean recorded;

    public OutcomeEvent(Player player, Outcome outcome, boolean recorded) {
        super(player);
        this.outcome = outcome;
        this.recorded = recorded;
    }

    public Outcome outcome() {
        return outcome;
    }

    /**
     * Whether the outcome went into a recording of the player.
     */
    public boolean isRecorded() {
        return recorded;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
