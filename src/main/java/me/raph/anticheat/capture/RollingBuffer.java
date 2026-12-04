package me.raph.anticheat.capture;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.zip.Deflater;

/**
 * The last minutes of one player, in memory: the {@link TraceSink} of a watched player (or of every player with
 * {@code capture.buffers.background-seconds}). Nothing is written to disk unless someone saves a window (a vouch,
 * the {@code [FP]} button, a punishment).
 *
 * <p>The buffer is a list of segments. Each starts with a keyframe ({@link Keyframes}), or with the join itself for
 * the first segment of a player buffered from the join, so a saved window can start at any of them. A finished
 * segment is deflated. The oldest segment goes once the next one covers the kept duration, warm-up included, or
 * when a memory cap is reached. Where the warm-up of a keyframe ends, the buffer writes the live VL of every check
 * ({@link KeyframeSource#resync()}), so what the replay could not reproduce before it does not shift the VL after.
 *
 * <p>Main thread only. Never throws into the pipeline: a failure stops the buffer and is logged once.
 */
public final class RollingBuffer implements TraceSink {

    private static final byte[] NONE = new byte[0];

    /**
     * The live data of the player, as a buffer needs it.
     */
    public interface KeyframeSource {

        /**
         * The keyframe of the player at the step that just started.
         */
        byte[] keyframe() throws IOException;

        /**
         * Events that bring a replay to the live VL of every check, see
         * {@link me.raph.anticheat.data.PlayerData#vlResync()}.
         */
        List<ServerEvent> resync();
    }

    /**
     * Framed trace entries, deflated once their segment is finished. Never changed once made.
     */
    public record Blob(byte[] bytes, boolean deflated) {
    }

    /**
     * A copy of the part of the buffer a window needs, safe to hand to another thread.
     *
     * @param startMillis  where the replay starts: the keyframe, or the join
     * @param warmupMillis outcomes before {@code startMillis + warmupMillis} do not count: 0 from a join, up to the
     *                     VL resync from a keyframe, the whole window when the resync is not in it yet
     * @param config       {@code config.yml} as it was at the start
     * @param blobs        the entries, in order: keyframe first
     * @param outcomes     every outcome from the start on
     * @param grimChecks   checks Grim flagged from the start on
     * @param endMillis    the last step
     */
    public record Snapshot(long startMillis, long warmupMillis, String config, List<Blob> blobs,
                           List<Outcome> outcomes, Set<String> grimChecks, long endMillis) {
    }

    private static final class Segment {

        final long startMillis;
        final boolean join;
        final byte[] keyframe;
        final String config;
        final List<Outcome> outcomes = new ArrayList<>();
        final Set<String> grimChecks = new TreeSet<>();
        @Nullable ByteArrayOutputStream open = new ByteArrayOutputStream(64 * 1024);
        @Nullable DataOutputStream openOut = new DataOutputStream(open);
        @Nullable Blob closed;
        long lastMillis;
        /**
         * The step where the VL resync was written, -1 before it (and always for a join segment).
         */
        long resyncMillis = -1L;

        Segment(long startMillis, boolean join, byte[] keyframe, String config) {
            this.startMillis = startMillis;
            this.join = join;
            this.keyframe = keyframe;
            this.config = config;
            this.lastMillis = startMillis;
        }

        /**
         * Warm-up of a window that starts here: nominal until the resync is written.
         */
        long warmupMillis() {
            if (join) {
                return 0L;
            }
            return resyncMillis >= 0L ? resyncMillis - startMillis : Keyframes.WARMUP_MS;
        }

        /**
         * Warm-up of a window that starts here and ends at {@code endMillis}: everything when the resync is not in it.
         */
        long windowWarmupMillis(long endMillis) {
            if (join || resyncMillis >= 0L) {
                return warmupMillis();
            }
            return Math.max(Keyframes.WARMUP_MS, endMillis - startMillis + 1L);
        }

        long bytes() {
            return keyframe.length + (closed != null ? closed.bytes().length : open == null ? 0 : open.size());
        }

        Blob body() {
            if (closed != null) {
                return closed;
            }
            return new Blob(open == null ? NONE : open.toByteArray(), false);
        }

        void close() {
            if (closed != null || open == null) {
                return;
            }
            closed = new Blob(deflate(open.toByteArray()), true);
            open = null;
            openOut = null;
        }
    }

    private final UUID player;
    private final String playerName;
    private final boolean nearMisses;
    private final long keyframeIntervalMillis;
    private final long maxBytes;
    private final KeyframeSource keyframes;
    private final Supplier<String> configYaml;
    private final Logger logger;
    private final Consumer<RollingBuffer> onEnd;
    private final Deque<Segment> segments = new ArrayDeque<>();
    private final ByteArrayOutputStream scratch = new ByteArrayOutputStream(256);
    private final DataOutputStream scratchOut = new DataOutputStream(scratch);
    private final Map<String, Long> lastNotes = new HashMap<>();

    private long keepMillis;
    private boolean watched;
    private boolean ended;
    private boolean stopped;
    private long nextKeyframeMillis;
    private boolean forceKeyframe;
    private long lastCapWarning;
    private long lastStepMillis = Long.MIN_VALUE;

    /**
     * @param keepMillis             how far back a window can reach
     * @param keyframeIntervalMillis a new segment, with its keyframe, this often
     * @param maxBytes               memory cap of this buffer
     * @param configYaml             the config in force, stored with each segment
     * @param onEnd                  called once when the player's data goes away
     */
    public RollingBuffer(UUID player, String playerName, boolean nearMisses, long keepMillis,
                         long keyframeIntervalMillis, long maxBytes, KeyframeSource keyframes,
                         Supplier<String> configYaml, Logger logger, Consumer<RollingBuffer> onEnd) {
        this.player = player;
        this.playerName = playerName;
        this.nearMisses = nearMisses;
        this.keepMillis = keepMillis;
        this.keyframeIntervalMillis = keyframeIntervalMillis;
        this.maxBytes = maxBytes;
        this.keyframes = keyframes;
        this.configYaml = configYaml;
        this.logger = logger;
        this.onEnd = onEnd;
    }

    // ---------------------------------------------------------------- TraceSink

    @Override
    public void step(Step step, long millis, long nanos, int tick) {
        if (stopped) {
            return;
        }
        Segment current = segments.peekLast();
        if (step == Step.JOIN) {
            start(new Segment(millis, true, NONE, configYaml.get()));
        } else if (step == Step.DRAIN && millis >= nextKeyframeMillis && (current == null || forceKeyframe
                || millis - current.startMillis >= keyframeIntervalMillis)) {
            byte[] keyframe = keyframe(millis);
            if (keyframe != null) {
                forceKeyframe = false;
                start(new Segment(millis, false, keyframe, configYaml.get()));
            }
        }
        current = segments.peekLast();
        if (current == null) {
            return;
        }
        long previousMillis = lastStepMillis;
        lastStepMillis = millis;
        current.lastMillis = millis;
        write(new TraceEntry.StepEntry(step, millis, nanos, tick));
        // The resync goes on a drain strictly later than every step before it, so the warm-up ends between steps.
        if (step == Step.DRAIN && millis > previousMillis) {
            resync(millis);
        }
        if (step == Step.TICK) {
            enforceCap(current);
        }
    }

    @Override
    public void input(PacketInput input, long nanos) {
        write(new TraceEntry.InputEntry(nanos, Redaction.apply(input)));
    }

    @Override
    public <T> void answer(Answer<T> question, @Nullable String argument, @Nullable T value) {
        write(new TraceEntry.AnswerEntry(question, argument, value));
    }

    @Override
    public void event(ServerEvent event) {
        write(new TraceEntry.EventEntry(event));
    }

    @Override
    public void outcome(Outcome outcome) {
        Segment current = segments.peekLast();
        if (current == null || stopped) {
            return;
        }
        current.outcomes.add(outcome);
        write(new TraceEntry.OutcomeEntry(outcome));
    }

    @Override
    public boolean wantsNearMisses() {
        return nearMisses && !stopped;
    }

    @Override
    public void end(String reason) {
        if (ended) {
            return;
        }
        ended = true;
        stopped = true;
        segments.clear();
        onEnd.accept(this);
    }

    // ---------------------------------------------------------------- notes and witnesses

    /**
     * Writes a note at this point. Replays skip notes.
     *
     * @return false when nothing is buffered yet or the buffer stopped
     */
    public boolean note(String kind, String text, long millis) {
        if (stopped || segments.isEmpty()) {
            return false;
        }
        write(new TraceEntry.Note(millis, kind, text));
        return true;
    }

    /**
     * Another anticheat flagged the player: noted at most once a second per check, and remembered for the
     * automatic rejection of a vouch.
     */
    public void witness(String key, boolean grim, String check, String text, long millis) {
        Segment current = segments.peekLast();
        if (current == null || stopped) {
            return;
        }
        if (grim) {
            current.grimChecks.add(check);
        }
        Long last = lastNotes.get(key);
        if (last != null && millis - last < 1000L) {
            return;
        }
        lastNotes.put(key, millis);
        note(AntiCheatApi.NOTE_WITNESS, text, millis);
    }

    // ---------------------------------------------------------------- windows

    /**
     * Copies what a window starting at or before {@code fromMillis} needs: the newest segment whose start, warm-up
     * included, is not after {@code fromMillis}, or the oldest one, and everything after it.
     *
     * @return {@code null} when nothing is buffered yet
     */
    public @Nullable Snapshot snapshot(long fromMillis) {
        if (stopped || segments.isEmpty()) {
            return null;
        }
        List<Segment> all = new ArrayList<>(segments);
        int first = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            Segment segment = all.get(i);
            if (segment.startMillis + segment.warmupMillis() <= fromMillis) {
                first = i;
                break;
            }
        }
        Segment start = all.get(first);
        List<Blob> blobs = new ArrayList<>();
        if (start.keyframe.length > 0) {
            blobs.add(new Blob(start.keyframe, false));
        }
        List<Outcome> outcomes = new ArrayList<>();
        Set<String> grim = new TreeSet<>();
        long end = start.startMillis;
        for (int i = first; i < all.size(); i++) {
            Segment segment = all.get(i);
            blobs.add(segment.body());
            outcomes.addAll(segment.outcomes);
            grim.addAll(segment.grimChecks);
            end = Math.max(end, segment.lastMillis);
        }
        return new Snapshot(start.startMillis, start.windowWarmupMillis(end), start.config, blobs, outcomes, grim,
                end);
    }

    /**
     * Every outcome still buffered, oldest first.
     */
    public List<Outcome> outcomes() {
        List<Outcome> outcomes = new ArrayList<>();
        for (Segment segment : segments) {
            outcomes.addAll(segment.outcomes);
        }
        return outcomes;
    }

    /**
     * Start of the oldest segment, or {@code Long.MAX_VALUE} when nothing is buffered.
     */
    public long oldestMillis() {
        Segment oldest = segments.peekFirst();
        return oldest == null ? Long.MAX_VALUE : oldest.startMillis;
    }

    // ---------------------------------------------------------------- memory

    /**
     * Bytes held, compressed segments included.
     */
    public long bytes() {
        long total = 0L;
        for (Segment segment : segments) {
            total += segment.bytes();
        }
        return total;
    }

    /**
     * Drops the oldest segment, for the global memory cap.
     *
     * @return false when only the segment being written is left
     */
    public boolean dropOldest() {
        if (segments.size() < 2) {
            return false;
        }
        segments.removeFirst();
        return true;
    }

    // ---------------------------------------------------------------- settings

    /**
     * How far back a window can reach. Shortening it drops what is no longer needed at the next segment.
     */
    public void keep(long millis) {
        keepMillis = millis;
    }

    public long keepMillis() {
        return keepMillis;
    }

    /**
     * Whether staff asked for this buffer ({@code /ac watch}), rather than {@code background-seconds}.
     */
    public boolean isWatched() {
        return watched;
    }

    public void setWatched(boolean watched) {
        this.watched = watched;
    }

    public UUID player() {
        return player;
    }

    public String playerName() {
        return playerName;
    }

    public boolean nearMisses() {
        return nearMisses;
    }

    public boolean isEnded() {
        return ended;
    }

    // ---------------------------------------------------------------- internals

    private byte @Nullable [] keyframe(long millis) {
        try {
            return keyframes.keyframe();
        } catch (IOException | RuntimeException e) {
            // Try again one interval later, not every tick.
            nextKeyframeMillis = millis + keyframeIntervalMillis;
            logger.warn("Could not take a keyframe of {}: {}", playerName, e.toString());
            return null;
        }
    }

    /**
     * Writes the VL resync once the warm-up of a keyframe is over. Keyframes can come more often than the warm-up
     * lasts, so the resync of one is usually written in a later segment: still inside every window that starts at
     * it. One resync serves every keyframe whose warm-up is over.
     */
    private void resync(long millis) {
        List<Segment> due = new ArrayList<>(2);
        for (Segment segment : segments) {
            if (!segment.join && segment.resyncMillis < 0L && millis - segment.startMillis >= Keyframes.WARMUP_MS) {
                due.add(segment);
            }
        }
        if (due.isEmpty()) {
            return;
        }
        List<ServerEvent> events;
        try {
            events = keyframes.resync();
        } catch (RuntimeException e) {
            logger.warn("Could not resync the VL of {}: {}", playerName, e.toString());
            return;
        }
        for (ServerEvent event : events) {
            write(new TraceEntry.EventEntry(event));
        }
        for (Segment segment : due) {
            segment.resyncMillis = millis;
        }
    }

    private void start(Segment segment) {
        Segment previous = segments.peekLast();
        if (previous != null) {
            previous.close();
        }
        segments.addLast(segment);
        // The oldest segment goes once the next one can start every window the kept duration asks for.
        long horizon = segment.startMillis - keepMillis;
        while (segments.size() >= 2) {
            Iterator<Segment> iterator = segments.iterator();
            iterator.next();
            Segment second = iterator.next();
            if (second.startMillis + second.warmupMillis() > horizon) {
                break;
            }
            segments.removeFirst();
        }
    }

    private void write(TraceEntry entry) {
        Segment current = segments.peekLast();
        if (stopped || current == null || current.openOut == null) {
            return;
        }
        try {
            scratch.reset();
            TraceEntry.writePayload(scratchOut, entry);
            current.openOut.writeByte(entry.tag());
            TraceFormat.writeVarInt(current.openOut, scratch.size());
            scratch.writeTo(current.openOut);
        } catch (IOException | RuntimeException e) {
            stopped = true;
            segments.clear();
            logger.warn("Stopped the rolling buffer of {}: could not encode {}: {}", playerName,
                    entry.getClass().getSimpleName(), e.toString());
        }
    }

    /**
     * Keeps the buffer under its cap: the oldest segments go first; a segment being written that grows past half
     * the cap starts a new one at the next drain, so it can go too.
     */
    private void enforceCap(Segment current) {
        if (current.open != null && current.open.size() > maxBytes / 2) {
            forceKeyframe = true;
        }
        while (segments.size() >= 2 && bytes() > maxBytes) {
            segments.removeFirst();
            warnCap();
        }
    }

    private void warnCap() {
        long now = System.currentTimeMillis();
        if (now - lastCapWarning > 60_000L) {
            lastCapWarning = now;
            logger.warn("The rolling buffer of {} reached capture.buffers.max-player-mb: its oldest part was dropped",
                    playerName);
        }
    }

    static byte[] deflate(byte[] raw) {
        Deflater deflater = new Deflater(Deflater.BEST_SPEED);
        try {
            deflater.setInput(raw);
            deflater.finish();
            ByteArrayOutputStream out = new ByteArrayOutputStream(Math.max(64, raw.length / 4));
            byte[] buffer = new byte[16 * 1024];
            while (!deflater.finished()) {
                out.write(buffer, 0, deflater.deflate(buffer));
            }
            return out.toByteArray();
        } finally {
            deflater.end();
        }
    }
}
