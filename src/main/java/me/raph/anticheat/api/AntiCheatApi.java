package me.raph.anticheat.api;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Set;

/**
 * What other plugins (the Proving Ground stage, test tools) may ask of the anticheat. Registered as a Bukkit service
 * while the plugin is enabled; {@link #get()} finds it. Main thread only.
 *
 * <p>Outcomes (flags, near misses, setbacks) are announced with {@link OutcomeEvent}, flags from another anticheat
 * with {@link WitnessEvent}.
 */
public interface AntiCheatApi {

    /**
     * A tester or the stage entered an area ({@code text} is its id).
     */
    String NOTE_ZONE = "zone";
    /**
     * A part of an area, such as one jump of a parkour course.
     */
    String NOTE_STATION = "station";
    /**
     * A checklist task was done ({@code zone/task}).
     */
    String NOTE_MARK = "mark";
    /**
     * A tester marked a flag as worth a look.
     */
    String NOTE_BOOKMARK = "bookmark";
    /**
     * Free text from a tester.
     */
    String NOTE_TEXT = "note";
    /**
     * A condition, {@code key=value} (network profile, settings).
     */
    String NOTE_TAG = "tag";
    /**
     * Another anticheat flagged the player (an independent witness).
     */
    String NOTE_WITNESS = "witness";

    /**
     * Label of a recording during which Grim flagged the player: not proof of vanilla play.
     */
    String LABEL_GRIM_FLAGGED = "grim-flagged";

    /**
     * The service, or {@code null} when the anticheat is not enabled.
     */
    static @Nullable AntiCheatApi get() {
        return Bukkit.getServicesManager().load(AntiCheatApi.class);
    }

    /**
     * Whether the flight recorder records {@code player} right now.
     */
    boolean isRecorded(Player player);

    /**
     * Where the recording of {@code player} is kept if it ends with a trigger (the file does not exist before);
     * {@code null} when they are not recorded.
     */
    @Nullable Path keptTrace(Player player);

    /**
     * Writes a note into the recording of {@code player}, at this point of the session. Notes never change what a
     * replay gives, and do not keep a recording by themselves.
     *
     * @param kind one of the {@code NOTE_} constants, or any short word
     * @return false when the player is not recorded
     */
    boolean note(Player player, String kind, String text);

    /**
     * Adds a label to the recording of {@code player}, written into its header when it ends.
     *
     * @return false when the player is not recorded
     */
    boolean label(Player player, String label);

    /**
     * The exemptions running for {@code player} right now, by name ({@code TELEPORT}, {@code VELOCITY},
     * {@code GLIDING}...): while one runs, movement checks ignore the player. Empty when the player has no data.
     */
    Set<String> exemptions(Player player);

    /**
     * The largest offset between Grim's prediction and the moves of {@code player} since the last call, then starts
     * over: how far the moves were from what a vanilla client does, as Grim sees it. -1 when Grim predicted nothing
     * since (no Grim bridge, or no move).
     */
    double takePredictionOffset(Player player);

    /**
     * Starts measuring what the anticheat costs (every check, the packet pipeline, the main thread time per tick),
     * dropping what was measured before. Off until then.
     */
    void startProfiling();

    /**
     * What the anticheat cost since {@link #startProfiling()}, or {@code null} if profiling never started.
     * Profiling goes on.
     */
    @Nullable PerformanceProfile profile();
}
