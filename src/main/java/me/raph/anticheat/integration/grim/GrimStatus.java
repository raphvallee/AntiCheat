package me.raph.anticheat.integration.grim;

/**
 * State of the Grim bridge, for the console, {@code /ac status} and staff warnings. Names no Grim type.
 *
 * @param state          what the bridge does
 * @param detail         why, in a sentence or two
 * @param causedByReload a server reload ({@code /bukkit:reload}) is what limits or turns off the bridge: only a
 *                       restart restores it
 */
public record GrimStatus(State state, String detail, boolean causedByReload) {

    public enum State {
        /** GrimAC is not installed (or not enabled). */
        NOT_INSTALLED,
        /** Reading Grim's movement simulation for every player. */
        ACTIVE,
        /**
         * Reading Grim's simulation, except for the players who were online during a server reload: Grim itself no
         * longer simulates them until they rejoin.
         */
        LIMITED,
        /** Not reading Grim at all. */
        OFF
    }

    static GrimStatus notInstalled() {
        return new GrimStatus(State.NOT_INSTALLED, "GrimAC is not installed.", false);
    }
}
