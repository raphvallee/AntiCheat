package me.raph.anticheat.capture;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonParseException;
import me.raph.anticheat.server.Outcome;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/**
 * First entry of every trace, as JSON: what was recorded, where, and what came out of it.
 *
 * <p>A recording writes a provisional header at the join (no end, no outcomes). When it is kept, the final file gets
 * the complete one. Fields may be added in later versions (Gson leaves them at their defaults in older files); never
 * rename one.
 *
 * @param format              {@link TraceFormat#VERSION}
 * @param pluginVersion       version of the AntiCheat jar that recorded
 * @param serverVersion       {@code Bukkit.getVersion()}
 * @param minecraftVersion    of the server
 * @param serverProtocol      protocol version of the server
 * @param clientProtocol      protocol version the client reported, -1 when unknown
 * @param player              UUID of the recorded player
 * @param playerName          their name at the join
 * @param brand               client brand they reported, {@code null} when none
 * @param source              how the recording started: {@code session}, {@code bot}, or a rolling buffer:
 *                            {@code watch}, {@code background}
 * @param labels              how to weigh it: {@code verified-vanilla}, {@code tester-modded}, {@code bot},
 *                            {@code trimmed}, {@code crashed}, {@code incomplete}; saved windows:
 *                            {@code staff-vouched}, {@code reported-fp}, {@code auto-punish}, {@code suspect}
 * @param attestation         what the player confirmed in the consent dialog, {@code null} for bots
 * @param keepOn              the {@code capture.keep-on} it was recorded with
 * @param nearMisses          whether near misses were looked for (a replay compares them only then)
 * @param config              {@code config.yml} as loaded at the join; reloads follow as config events
 * @param predictionAvailable whether the Grim bridge was running at the join
 * @param redactions          what was blanked out at record time
 * @param startMillis         the join, epoch millis
 * @param endMillis           the end of the kept part, 0 while recording
 * @param endReason           why it ended: {@code quit}, {@code stopped}, {@code shutdown}, {@code crash}
 * @param outcomes            count per outcome signature ({@code FLAG SpeedA}, {@code SETBACK ...})
 * @param triggers            the first {@link #MAX_TRIGGERS} triggers, in order
 * @param window              for a window saved from a rolling buffer: where its replay starts and why it was
 *                            saved; {@code null} for a recording that starts at the join
 */
public record TraceHeader(
        int format,
        String pluginVersion,
        String serverVersion,
        String minecraftVersion,
        int serverProtocol,
        int clientProtocol,
        UUID player,
        String playerName,
        @Nullable String brand,
        String source,
        List<String> labels,
        @Nullable Attestation attestation,
        String keepOn,
        boolean nearMisses,
        String config,
        boolean predictionAvailable,
        List<String> redactions,
        long startMillis,
        long endMillis,
        @Nullable String endReason,
        Map<String, Integer> outcomes,
        List<Trigger> triggers,
        @Nullable Window window
) {

    public static final int MAX_TRIGGERS = 200;

    public static final String LABEL_VANILLA = "verified-vanilla";
    public static final String LABEL_MODDED = "tester-modded";
    public static final String LABEL_BOT = "bot";
    public static final String LABEL_TRIMMED = "trimmed";
    public static final String LABEL_CRASHED = "crashed";
    public static final String LABEL_INCOMPLETE = "incomplete";

    public static final String SOURCE_SESSION = "session";
    public static final String SOURCE_BOT = "bot";
    public static final String SOURCE_WATCH = "watch";
    public static final String SOURCE_BACKGROUND = "background";
    public static final String LABEL_VOUCHED = "staff-vouched";
    public static final String LABEL_REPORTED_FP = "reported-fp";
    public static final String LABEL_AUTO_PUNISH = "auto-punish";
    public static final String LABEL_SUSPECT = "suspect";

    public static final List<String> DEFAULT_REDACTIONS = List.of("chat text", "command arguments",
            "tab complete text", "book title", "anvil rename text");

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    public TraceHeader {
        labels = List.copyOf(labels);
        redactions = List.copyOf(redactions);
        outcomes = Map.copyOf(outcomes);
        triggers = List.copyOf(triggers);
    }

    /**
     * What a real player confirmed before being recorded.
     *
     * @param millis when they clicked
     * @param text   the dialog text they were shown
     * @param brand  the brand their client reported then
     */
    public record Attestation(long millis, String text, @Nullable String brand) {
    }

    /**
     * A window saved from a rolling buffer. Its replay starts at a keyframe (a fresh join with the live view), so
     * the checks need a moment to rebuild what they remember: outcomes before {@link #warmupEndMillis()} are not
     * compared.
     *
     * @param keyframeMillis when the keyframe was taken, or the join when the window starts there
     * @param warmupMillis   how long after it outcomes do not count (0 when the window starts at the join)
     * @param reason         why it was saved: {@code vouch}, {@code fp}, {@code punish}
     * @param by             who saved it, {@code null} for a save nobody asked for
     * @param note           what they wrote, {@code null} when nothing
     * @param flagMillis     for {@code fp}, the flag the button was on; 0 otherwise
     * @param rejected       why a vouch was refused (the window is labelled {@code suspect}), {@code null} when not
     */
    public record Window(long keyframeMillis, long warmupMillis, String reason, @Nullable String by,
                         @Nullable String note, long flagMillis, @Nullable String rejected) {

        public static final String VOUCH = "vouch";
        public static final String FALSE_POSITIVE = "fp";
        public static final String PUNISH = "punish";

        public long warmupEndMillis() {
            return keyframeMillis + warmupMillis;
        }
    }

    /**
     * Outcomes before this are not compared by a replay: the warm-up of a saved window, nothing for a recording
     * from the join.
     */
    public long warmupEndMillis() {
        return window == null ? Long.MIN_VALUE : window.warmupEndMillis();
    }

    /**
     * One trigger, for listings: kind, check and VL or buffer.
     */
    public record Trigger(String kind, String checkId, double value, long millis) {

        public static Trigger of(Outcome outcome) {
            return new Trigger(outcome.kind().name(), outcome.checkId(), outcome.value(), outcome.millis());
        }
    }

    /**
     * This header once the recording ended.
     */
    public TraceHeader finish(long endMillis, String endReason, List<String> extraLabels, Map<String, Integer> outcomes,
                              List<Trigger> triggers) {
        List<String> allLabels = new ArrayList<>(labels);
        for (String label : extraLabels) {
            if (!allLabels.contains(label)) {
                allLabels.add(label);
            }
        }
        return new TraceHeader(format, pluginVersion, serverVersion, minecraftVersion, serverProtocol, clientProtocol,
                player, playerName, brand, source, allLabels, attestation, keepOn, nearMisses, config,
                predictionAvailable, redactions, startMillis, endMillis, endReason, new TreeMap<>(outcomes),
                triggers, window);
    }

    public String toJson() {
        return GSON.toJson(this);
    }

    public static TraceHeader fromJson(String json) throws IOException {
        try {
            TraceHeader header = GSON.fromJson(json, TraceHeader.class);
            if (header == null) {
                throw new IOException("Empty trace header");
            }
            return header;
        } catch (JsonParseException e) {
            throw new IOException("Bad trace header: " + e.getMessage(), e);
        }
    }

    /**
     * Number of triggers counted in {@link #outcomes}.
     */
    public int triggerCount() {
        int count = 0;
        for (Map.Entry<String, Integer> entry : outcomes.entrySet()) {
            String kind = entry.getKey().split(" ", 2)[0];
            try {
                if (Outcome.Kind.valueOf(kind).isTrigger()) {
                    count += entry.getValue();
                }
            } catch (IllegalArgumentException ignored) {
                // A kind from a newer build.
            }
        }
        return count;
    }
}
