package me.raph.anticheat.replay;

import me.raph.anticheat.capture.TraceEntry;
import me.raph.anticheat.capture.TraceReader;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * A trace read one entry at a time, with look ahead. Shared by the harness and the replay view: both consume the
 * same stream, in order (a lenient replay may also take an answer a little ahead).
 *
 * <p>The source is a reader, or a list decoded once: a cursor over a list keeps its own position in it, so many
 * replays of one trace share the list without copying it.
 */
final class TraceCursor {

    private final @Nullable TraceReader reader;
    private final @Nullable List<TraceEntry> entries;
    private final boolean listTruncated;
    private final List<TraceEntry> ahead = new ArrayList<>();
    private boolean exhausted;
    private int position;
    private int index;

    TraceCursor(TraceReader reader) {
        this.reader = reader;
        this.entries = null;
        this.listTruncated = false;
    }

    /**
     * A cursor over entries decoded up front. The list is read, never changed.
     */
    TraceCursor(List<TraceEntry> entries, boolean truncated) {
        this.reader = null;
        this.entries = entries;
        this.listTruncated = truncated;
    }

    /**
     * The entry {@code offset} entries ahead of the next one, {@code null} past the end.
     */
    @Nullable TraceEntry peek(int offset) {
        while (ahead.size() <= offset && !exhausted) {
            TraceEntry entry = fetch();
            if (entry == null) {
                exhausted = true;
            } else {
                ahead.add(entry);
            }
        }
        return offset < ahead.size() ? ahead.get(offset) : null;
    }

    /**
     * The next entry of the source, {@code null} at its end.
     */
    private @Nullable TraceEntry fetch() {
        if (entries != null) {
            return position < entries.size() ? entries.get(position++) : null;
        }
        try {
            return reader.next();
        } catch (IOException | RuntimeException e) {
            throw new ReplayFailure(ReplayFailure.Kind.BAD_TRACE, "entry " + (index + ahead.size())
                    + " cannot be read: " + e);
        }
    }

    @Nullable TraceEntry peek() {
        return peek(0);
    }

    @Nullable TraceEntry next() {
        return take(0);
    }

    /**
     * Takes the entry {@code offset} entries ahead out of the stream.
     */
    @Nullable TraceEntry take(int offset) {
        if (peek(offset) == null) {
            return null;
        }
        index++;
        return ahead.remove(offset);
    }

    /**
     * Number of entries consumed so far, the header included.
     */
    int index() {
        return index;
    }

    boolean truncated() {
        return reader == null ? listTruncated : reader.truncated();
    }
}
