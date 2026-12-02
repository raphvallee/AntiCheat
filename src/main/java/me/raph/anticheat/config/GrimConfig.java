package me.raph.anticheat.config;

/**
 * Settings of the optional Grim bridge ({@code framework.grim} in {@code config.yml}). Nothing here has any effect
 * unless the GrimAC plugin is installed.
 *
 * @param enabled               read Grim's movement simulation and flags through its public API
 * @param mirrorFlags           also report Grim's flags through this plugin's alerts and log (never punished here)
 * @param cancelGrimFlags       cancel Grim's flags, so Grim neither alerts nor punishes: this plugin decides
 * @param cancelGrimPredictions cancel Grim's handling of every simulated movement (no Simulation flag, no Grim
 *                              setback). Only when this plugin's checks own movement setbacks: only one plugin
 *                              should set players back
 */
public record GrimConfig(boolean enabled, boolean mirrorFlags, boolean cancelGrimFlags,
                         boolean cancelGrimPredictions) {

    public static final GrimConfig DEFAULT = new GrimConfig(true, false, false, false);

    /**
     * Whether Grim no longer sets players back for movement, so this plugin's simulation checks must. Either option
     * stops Grim's Simulation setbacks: a cancelled prediction is never flagged, and a cancelled flag never sets back.
     */
    public boolean pluginOwnsSetbacks() {
        return cancelGrimPredictions || cancelGrimFlags;
    }
}
