package me.raph.anticheat.capture;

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
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * One player's recording, from the join to the quit: the {@link TraceSink} of their pipeline. Encodes each entry on
 * the main thread (the values must be the ones the checks saw) into a small buffer, handed to the {@link TraceStore}
 * once a second or every 64 KB. Main thread only.
 *
 * <p>Never throws into the pipeline: a failure stops the recording (labelled {@code incomplete}) and is logged once.
 */
public final class Recording implements TraceSink {

    static final int CHUNK_BYTES = 64 * 1024;
    static final int FLUSH_TICKS = 20;

    private final TraceStore store;
    private final Logger logger;
    private final Consumer<Recording> onEnd;
    private final String baseName;
    private final Path part;
    private final TraceHeader header;
    private final boolean nearMisses;
    private final long trimAfterMillis;
    private final TraceStats stats;

    private final ByteArrayOutputStream chunk = new ByteArrayOutputStream(CHUNK_BYTES + 4096);
    private final DataOutputStream chunkOut = new DataOutputStream(chunk);
    private final ByteArrayOutputStream scratch = new ByteArrayOutputStream(256);
    private final DataOutputStream scratchOut = new DataOutputStream(scratch);

    private boolean writing = true;
    private boolean ended;
    private boolean incomplete;
    private @Nullable String endReason;
    private long endMillis;
    private long bytes;
    private int ticksSinceFlush;
    /**
     * Labels added during the session ({@link #label(String)}), written into the header at the end.
     */
    private final Set<String> addedLabels = new LinkedHashSet<>();
    /**
     * When each throttled note key was last written ({@link #noteThrottled}).
     */
    private final Map<String, Long> lastNotes = new HashMap<>();
    /**
     * Kept whole whatever happened ({@link #keepWhole()}).
     */
    private boolean keepWhole;

    /**
     * Starts a recording: the header is the first entry.
     *
     * @param nearMisses      whether near misses are looked for and keep the recording
     * @param trimAfterMillis a kept recording is cut this long after its last trigger
     * @param onEnd           called once, on the main thread, when the recording ended
     */
    public Recording(TraceStore store, Logger logger, String baseName, TraceHeader header, boolean nearMisses,
                     long trimAfterMillis, Consumer<Recording> onEnd) {
        this.store = store;
        this.logger = logger;
        this.baseName = baseName;
        this.part = store.partFor(baseName);
        this.header = header;
        this.nearMisses = nearMisses;
        this.trimAfterMillis = trimAfterMillis;
        this.onEnd = onEnd;
        this.stats = new TraceStats(nearMisses);
        write(new TraceEntry.Header(header));
    }

    // ---------------------------------------------------------------- TraceSink

    @Override
    public void step(Step step, long millis, long nanos, int tick) {
        stats.step(millis, step == Step.TICK);
        write(new TraceEntry.StepEntry(step, millis, nanos, tick));
        if (step == Step.TICK && ++ticksSinceFlush >= FLUSH_TICKS) {
            flush();
        }
    }

    @Override
    public void input(PacketInput input, long nanos) {
        stats.input();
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
        if (ended) {
            return;
        }
        stats.outcome(outcome);
        write(new TraceEntry.OutcomeEntry(outcome));
    }

    @Override
    public boolean wantsNearMisses() {
        return nearMisses && !ended;
    }

    @Override
    public void end(String reason) {
        end(reason, System.currentTimeMillis());
    }

    // ---------------------------------------------------------------- notes and labels

    /**
     * Writes a note at this point of the session. Replays skip notes, and notes do not keep a recording.
     *
     * @return false once the recording ended or stopped writing
     */
    public boolean note(String kind, String text, long millis) {
        if (!writing) {
            return false;
        }
        write(new TraceEntry.Note(millis, kind, text));
        return true;
    }

    /**
     * Writes a note unless one with the same {@code key} was written less than {@code intervalMillis} ago (for
     * witnesses that may fire every tick).
     */
    public boolean noteThrottled(String key, long intervalMillis, String kind, String text, long millis) {
        Long last = lastNotes.get(key);
        if (last != null && millis - last < intervalMillis) {
            return false;
        }
        lastNotes.put(key, millis);
        return note(kind, text, millis);
    }

    /**
     * Adds a label, written into the header when the recording ends.
     *
     * @return false once the recording ended
     */
    public boolean label(String label) {
        if (ended) {
            return false;
        }
        addedLabels.add(label);
        return true;
    }

    // ---------------------------------------------------------------- lifecycle

    /**
     * Ends the recording: no entry is written after this. Idempotent.
     */
    public void end(String reason, long millis) {
        if (ended) {
            return;
        }
        write(new TraceEntry.End(millis, reason));
        flush();
        ended = true;
        writing = false;
        endReason = reason;
        endMillis = millis;
        onEnd.accept(this);
    }

    /**
     * Keeps this recording whole, flagged or not, never trimmed: a bot session the launcher replays for the fidelity
     * check ({@code capture.keep-bot-sessions}).
     */
    public void keepWhole() {
        keepWhole = true;
    }

    /**
     * What the store must do with the file now that the recording ended.
     */
    public TraceStore.Finish finish() {
        boolean keep = keepWhole || stats.triggerCount() > 0;
        long cutoff = keepWhole ? Long.MAX_VALUE : stats.cutoff(trimAfterMillis);
        List<String> labels = new ArrayList<>(addedLabels);
        long lastMillis = Math.max(stats.lastStepMillis(), header.startMillis());
        if (keep && lastMillis > cutoff) {
            labels.add(TraceHeader.LABEL_TRIMMED);
        }
        if (incomplete) {
            labels.add(TraceHeader.LABEL_INCOMPLETE);
        }
        String reason = endReason == null ? "" : endReason;
        long end = keep ? Math.min(lastMillis, cutoff) : endMillis;
        TraceHeader finished = header.finish(end, reason, labels, stats.outcomes(), stats.triggers());
        String summary = TraceStore.summaryLine(finished, endMillis, stats, reason);
        return new TraceStore.Finish(part, baseName, finished, keep, cutoff, summary);
    }

    private void write(TraceEntry entry) {
        if (!writing) {
            return;
        }
        try {
            scratch.reset();
            TraceEntry.writePayload(scratchOut, entry);
            chunkOut.writeByte(entry.tag());
            TraceFormat.writeVarInt(chunkOut, scratch.size());
            scratch.writeTo(chunkOut);
            bytes += scratch.size() + 2;
            if (chunk.size() >= CHUNK_BYTES) {
                flush();
            }
        } catch (IOException | RuntimeException e) {
            stop("could not encode " + entry.getClass().getSimpleName() + ": " + e, e);
        }
    }

    private void flush() {
        ticksSinceFlush = 0;
        if (chunk.size() == 0) {
            return;
        }
        byte[] data = chunk.toByteArray();
        chunk.reset();
        if (!store.append(part, data)) {
            stop("the disk could not keep up, or the file failed", null);
        }
    }

    /**
     * Stops writing after a failure. What was written stays a valid trace, labelled {@code incomplete}; the
     * outcomes still count, so it is still kept when something flagged.
     */
    private void stop(String why, @Nullable Throwable cause) {
        if (!writing) {
            return;
        }
        writing = false;
        incomplete = true;
        chunk.reset();
        if (cause != null) {
            logger.warn("Stopped recording {}: {}", header.playerName(), why, cause);
        } else {
            logger.warn("Stopped recording {}: {}", header.playerName(), why);
        }
    }

    // ---------------------------------------------------------------- state

    public UUID player() {
        return header.player();
    }

    public String playerName() {
        return header.playerName();
    }

    public TraceHeader header() {
        return header;
    }

    public String baseName() {
        return baseName;
    }

    public int triggers() {
        return stats.triggerCount();
    }

    /**
     * Uncompressed bytes recorded so far.
     */
    public long bytes() {
        return bytes;
    }

    public boolean isIncomplete() {
        return incomplete;
    }

    public boolean isEnded() {
        return ended;
    }
}
