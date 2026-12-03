package me.raph.anticheat.config;

/**
 * Settings of the optional Grim bridge ({@code framework.grim} in {@code config.yml}). Nothing here has any effect
 * unless the supported GrimAC release is installed.
 *
 * <p>The bridge only reads Grim's movement simulation for this plugin's own checks. It never changes what Grim does:
 * Grim keeps its own flags, punishments and setbacks.
 *
 * @param enabled read Grim's movement simulation for {@code PredictionHandler} checks
 */
public record GrimConfig(boolean enabled) {

    public static final GrimConfig DEFAULT = new GrimConfig(true);
}
