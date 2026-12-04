package me.raph.anticheat.api;

import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.player.PlayerEvent;

/**
 * Another anticheat flagged a player (an independent witness, such as Grim). Called on the main thread.
 */
public final class WitnessEvent extends PlayerEvent {

    private static final HandlerList HANDLERS = new HandlerList();

    private final String anticheat;
    private final String check;
    private final double vl;

    public WitnessEvent(Player player, String anticheat, String check, double vl) {
        super(player);
        this.anticheat = anticheat;
        this.check = check;
        this.vl = vl;
    }

    /**
     * The other anticheat, such as {@code Grim}.
     */
    public String anticheat() {
        return anticheat;
    }

    public String check() {
        return check;
    }

    public double vl() {
        return vl;
    }

    @Override
    public HandlerList getHandlers() {
        return HANDLERS;
    }

    public static HandlerList getHandlerList() {
        return HANDLERS;
    }
}
