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
 */
final class TraceCursor {

    private final TraceReader reader;
    private final List<TraceEntry> ahead = new ArrayList<>();
    private boolean exhausted;
    private int index;

    TraceCursor(TraceReader reader) {
        this.reader = reader;
    }

    /**
     * The entry {@code offset} entries ahead of the next one, {@code null} past the end.
     */
    @Nullable TraceEntry peek(int offset) {
        while (ahead.size() <= offset && !exhausted) {
            TraceEntry entry;
            try {
                entry = reader.next();
            } catch (IOException | RuntimeException e) {
                throw new ReplayFailure(ReplayFailure.Kind.BAD_TRACE, "entry " + (index + ahead.size())
                        + " cannot be read: " + e);
            }
            if (entry == null) {
                exhausted = true;
            } else {
                ahead.add(entry);
            }
        }
        return offset < ahead.size() ? ahead.get(offset) : null;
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
        return reader.truncated();
    }
}
