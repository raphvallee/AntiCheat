package me.raph.anticheat.server;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;

/**
 * Something that changes a player's pipeline state from outside the packets: a Bukkit event, a command, the decay
 * timer. Live, {@link PlayerData#apply(ServerEvent)} records it (while the player is recorded) and applies it; a
 * replay applies the recorded ones at the same point.
 *
 * <p>Times are absolute (epoch millis), taken when the event happened, so applying it later gives the same result.
 */
public sealed interface ServerEvent {

    /**
     * Applies the event to the player's pipeline state. Called by {@link PlayerData#apply(ServerEvent)} only.
     */
    void applyTo(PlayerData data);

    /**
     * A timed exemption, for example from a velocity or teleport event.
     */
    record Exempt(ExemptType type, long untilMillis) implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            data.exemptions().exemptUntil(type, untilMillis);
        }
    }

    /**
     * An exemption for the next {@code moves} moves, at most until {@code untilMillis}.
     */
    record ExemptMoves(ExemptType type, int moves, long untilMillis) implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            data.exemptions().exemptForMovesUntil(type, moves, untilMillis);
        }
    }

    /**
     * The vehicle the player rides moved (riders send no position).
     */
    record VehicleMove(double length, int tick) implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            data.movement().processVehicleMove(length, tick);
        }
    }

    /**
     * The VL decay timer ran.
     */
    record Decay(double amount) implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            data.decay(amount);
        }
    }

    /**
     * VL kept from a previous session of the same player.
     */
    record RestoreVl(String checkId, double vl) implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            Check check = data.check(checkId);
            if (check != null) {
                check.restoreVl(vl);
            }
        }
    }

    /**
     * {@code /ac bypass} turned on or off.
     */
    record Bypass(boolean on) implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            data.setBypassingNow(on);
        }
    }

    /**
     * The Grim bridge started or stopped.
     */
    record Prediction(boolean available) implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            data.setPredictionAvailableNow(available);
        }
    }

    /**
     * The config was reloaded.
     *
     * @param yaml the whole {@code config.yml} as loaded
     */
    record Config(String yaml) implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            data.applyConfigNow(data.config());
        }
    }

    /**
     * The inbox overflowed: packets were lost and the client view starts again.
     */
    record LostPackets() implements ServerEvent {
        @Override
        public void applyTo(PlayerData data) {
            data.recoverLostPackets();
        }
    }
}
