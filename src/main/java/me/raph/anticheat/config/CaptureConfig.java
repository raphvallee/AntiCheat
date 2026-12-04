package me.raph.anticheat.config;

import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Settings of the flight recorder (the {@code capture:} section of {@code config.yml}): recordings of what players
 * sent, kept only when something flagged, to find false positives.
 *
 * @param sessions              record every player who joins, from the join to the quit. For test servers: real
 *                              players are asked for consent first
 * @param keepOn                what makes a recording worth keeping
 * @param requireConsent        disconnect real players who decline, instead of letting them in unrecorded
 * @param allowNonVanillaBrand  record players whose client brand is not {@code vanilla}, labelled
 *                              {@code tester-modded}; when off they join unrecorded
 * @param bots                  names of scripted test clients: recorded without the dialog (lower case)
 * @param keepBotSessions       keep every bot session whole, flagged or not: The Line replays them all for the
 *                              fidelity check, then deletes the clean ones
 * @param trimAfterSeconds      a kept session is cut this long after the last trigger
 * @param maxTotalMegabytes     kept traces above this total are deleted, oldest first
 * @param maxAgeDays            kept traces older than this are deleted
 * @param consentText           text of the consent dialog
 * @param buffers               rolling buffers: watch, background, vouch and the false positive button
 */
public record CaptureConfig(
        boolean sessions,
        KeepOn keepOn,
        boolean requireConsent,
        boolean allowNonVanillaBrand,
        Set<String> bots,
        boolean keepBotSessions,
        int trimAfterSeconds,
        int maxTotalMegabytes,
        int maxAgeDays,
        String consentText,
        Buffers buffers
) {

    public static final String DEFAULT_CONSENT_TEXT = "This server records your gameplay to find anticheat false "
            + "positives. Confirm that you use an unmodified vanilla Minecraft client: no mods, no modded launcher "
            + "clients, no cheats.";

    public static final CaptureConfig DEFAULT = new CaptureConfig(false, KeepOn.FLAGS_AND_NEAR_MISSES, false, true,
            Set.of(), false, 30, 2048, 30, DEFAULT_CONSENT_TEXT, Buffers.DEFAULT);

    public CaptureConfig {
        bots = Set.copyOf(bots.stream().map(name -> name.toLowerCase(Locale.ROOT)).toList());
    }

    /**
     * Whether a player with this name is one of the configured bots.
     */
    public boolean isBot(String name) {
        return bots.contains(name.toLowerCase(Locale.ROOT));
    }

    /**
     * Rolling buffers (the {@code capture.buffers:} section): the last minutes of a player, in memory, saved on
     * demand (a vouch, the {@code [FP]} button, a punishment).
     *
     * @param backgroundSeconds  every player keeps this many seconds (0: off, only watched players have a buffer)
     * @param watchMinutes       how much {@code /ac watch} keeps by default
     * @param keyframeSeconds    a keyframe every this many seconds; a saved window starts at one
     * @param punishSeconds      when a punishment command runs for a buffered player, this many seconds are saved
     *                           as {@code auto-punish} (0: off)
     * @param maxPlayerMegabytes memory cap per player; above it the oldest segment is dropped
     * @param maxTotalMegabytes  memory cap for all buffers together
     */
    public record Buffers(int backgroundSeconds, int watchMinutes, int keyframeSeconds, int punishSeconds,
                          int maxPlayerMegabytes, int maxTotalMegabytes) {

        public static final Buffers DEFAULT = new Buffers(0, 5, 30, 60, 16, 256);
    }

    public enum KeepOn {
        /**
         * Only flags, setbacks, kicks and check failures keep a recording.
         */
        FLAGS,
        /**
         * Near misses (a check's buffer at 75 percent of its max) keep a recording too.
         */
        FLAGS_AND_NEAR_MISSES;

        public static KeepOn parse(String value, List<String> warnings) {
            String normal = value.trim().toUpperCase(Locale.ROOT).replace('-', '_');
            for (KeepOn keepOn : values()) {
                if (keepOn.name().equals(normal)) {
                    return keepOn;
                }
            }
            warnings.add("Ignoring capture.keep-on: '" + value + "', expected flags or flags-and-near-misses");
            return FLAGS_AND_NEAR_MISSES;
        }
    }
}
