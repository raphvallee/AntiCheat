package me.raph.anticheat.data;

/**
 * Reasons a player is temporarily not checked.
 *
 * <p>Timed types are set by {@link me.raph.anticheat.listener.ExemptionListener}, and by
 * {@link me.raph.anticheat.listener.PacketInputDispatcher} for teleport confirms and resyncs. Live types are computed
 * from the player state by {@link ExemptionManager#refresh(org.bukkit.entity.Player)} and stay active for
 * {@link #liveGraceMillis()} after the state ends, so the movement right after (landing, leaving a boat)
 * is not checked either.
 */
public enum ExemptType {
    /**
     * Just joined.
     */
    JOIN(0L),
    /**
     * Teleported or respawned.
     */
    TELEPORT(0L),
    /**
     * Received velocity from the server (knockback, explosions, plugins).
     */
    VELOCITY(0L),
    /**
     * Changed world.
     */
    WORLD_CHANGE(0L),
    /**
     * Packets were lost (the player's packet inbox overflowed), so the anticheat restarted from a fresh position.
     */
    RESYNC(0L),
    /**
     * Live: creative or spectator mode. Also set for a moment after a game mode change.
     */
    GAMEMODE(500L),
    /**
     * Live: flying (creative flight or allow-flight).
     */
    FLIGHT(500L),
    /**
     * Live: gliding with an elytra.
     */
    ELYTRA(1000L),
    /**
     * Live: riding a vehicle.
     */
    VEHICLE(1000L),
    /**
     * Live: swimming.
     */
    SWIMMING(500L),
    /**
     * Live: riptide trident launch.
     */
    RIPTIDE(1500L);

    private final long liveGraceMillis;

    ExemptType(long liveGraceMillis) {
        this.liveGraceMillis = liveGraceMillis;
    }

    /**
     * How long a live exemption lasts after its state ends. 0 for timed only types.
     */
    public long liveGraceMillis() {
        return liveGraceMillis;
    }
}
