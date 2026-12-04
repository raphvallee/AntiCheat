package me.raph.anticheat.capture;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.GZIPOutputStream;

/**
 * Writes a trace file. Not thread safe: the recorder only uses it on its IO thread.
 *
 * <p>The gzip stream is flushed with a sync flush on {@link #flush()}, so a file cut off by a crash is still readable
 * up to the last flush.
 */
public final class TraceWriter implements Closeable {

    private final GZIPOutputStream gzip;
    private final DataOutputStream out;
    private long bytes;

    private TraceWriter(GZIPOutputStream gzip) {
        this.gzip = gzip;
        this.out = new DataOutputStream(new BufferedOutputStream(gzip, 65536));
    }

    /**
     * Creates (or replaces) {@code file} and writes the preamble.
     */
    public static TraceWriter create(Path file) throws IOException {
        Files.createDirectories(file.toAbsolutePath().getParent());
        TraceWriter writer = new TraceWriter(new GZIPOutputStream(Files.newOutputStream(file), 65536, true));
        TraceFormat.writePreamble(writer.out);
        return writer;
    }

    /**
     * Appends entries already framed by {@link TraceFormat#writeEntry}.
     */
    public void writeFramed(byte[] framed) throws IOException {
        out.write(framed);
        bytes += framed.length;
    }

    public void write(byte tag, byte[] payload) throws IOException {
        TraceFormat.writeEntry(out, tag, payload);
        bytes += payload.length + 2;
    }

    public void write(TraceEntry entry) throws IOException {
        write(entry.tag(), TraceEntry.encode(entry));
    }

    /**
     * Uncompressed bytes written so far, preamble excluded.
     */
    public long bytes() {
        return bytes;
    }

    public void flush() throws IOException {
        out.flush();
        gzip.flush();
    }

    @Override
    public void close() throws IOException {
        out.close();
    }
}
