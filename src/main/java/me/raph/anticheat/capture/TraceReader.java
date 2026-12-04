package me.raph.anticheat.capture;

import org.jspecify.annotations.Nullable;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPInputStream;
import java.util.zip.ZipException;

/**
 * Reads a trace entry by entry. Tolerates a cut off end (a {@code .part} file left by a crash): reading stops at the
 * last complete entry and {@link #truncated()} says so.
 */
public final class TraceReader implements Closeable {

    private static final int MAX_PAYLOAD = 64 * 1024 * 1024;

    private final DataInputStream in;
    private boolean truncated;
    private boolean ended;

    private TraceReader(DataInputStream in) {
        this.in = in;
    }

    /**
     * Opens a trace and checks its preamble.
     *
     * @throws IOException if the file is not a trace of this format version
     */
    public static TraceReader open(Path file) throws IOException {
        DataInputStream in = new DataInputStream(new BufferedInputStream(
                new GZIPInputStream(Files.newInputStream(file), 65536), 65536));
        try {
            TraceFormat.readPreamble(in);
        } catch (IOException e) {
            in.close();
            throw e;
        }
        return new TraceReader(in);
    }

    /**
     * Only the header of a trace (its first entry).
     */
    public static TraceHeader readHeader(Path file) throws IOException {
        try (TraceReader reader = open(file)) {
            RawEntry first = reader.nextRaw();
            if (first == null || first.tag() != TraceFormat.HEADER) {
                throw new IOException("Trace without a header: " + file.getFileName());
            }
            return TraceHeader.fromJson(TraceFormat.readString(
                    new DataInputStream(new java.io.ByteArrayInputStream(first.payload()))));
        }
    }

    /**
     * The next entry undecoded, {@code null} at the end of the file (or of its readable part).
     */
    public @Nullable RawEntry nextRaw() throws IOException {
        if (ended) {
            return null;
        }
        int tag;
        try {
            tag = in.read();
        } catch (EOFException | ZipException e) {
            return cut();
        }
        if (tag < 0) {
            ended = true;
            return null;
        }
        try {
            int length = TraceFormat.readVarInt(in);
            if (length < 0 || length > MAX_PAYLOAD) {
                return cut();
            }
            byte[] payload = new byte[length];
            in.readFully(payload);
            return new RawEntry((byte) tag, payload);
        } catch (EOFException | ZipException e) {
            return cut();
        }
    }

    /**
     * The next entry decoded, {@code null} at the end. Entries of an unknown tag are skipped.
     */
    public @Nullable TraceEntry next() throws IOException {
        RawEntry raw;
        while ((raw = nextRaw()) != null) {
            TraceEntry entry = TraceEntry.decode(raw.tag(), raw.payload());
            if (entry != null) {
                return entry;
            }
        }
        return null;
    }

    private @Nullable RawEntry cut() {
        truncated = true;
        ended = true;
        return null;
    }

    /**
     * Whether the file ended in the middle of an entry, or its compression was cut off.
     */
    public boolean truncated() {
        return truncated;
    }

    @Override
    public void close() throws IOException {
        in.close();
    }

    /**
     * One entry as stored: its tag and payload.
     */
    public record RawEntry(byte tag, byte[] payload) {
    }
}
