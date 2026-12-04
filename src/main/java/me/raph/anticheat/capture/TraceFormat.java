package me.raph.anticheat.capture;

import java.io.DataInput;
import java.io.DataOutput;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Layout of an {@code .actrace} file: a gzip stream of
 * <pre>
 *   "ACTRACE" (7 bytes) | format version (int) | entry*
 *   entry = tag (byte) | payload length (varint) | payload
 * </pre>
 * Every entry is length prefixed, so tools can skip, count or copy entries without decoding them (trimming a kept
 * session, scanning a crashed one). Entries are in the order the main thread processed them. See
 * {@link TraceCodec} for the payloads.
 */
public final class TraceFormat {

    public static final byte[] MAGIC = "ACTRACE".getBytes(StandardCharsets.US_ASCII);
    /**
     * Bumped on any incompatible change. Readers refuse other versions.
     */
    public static final int VERSION = 1;
    public static final String EXTENSION = ".actrace";
    public static final String PART_EXTENSION = ".actrace.part";

    public static final byte HEADER = 1;
    public static final byte STEP = 2;
    public static final byte INPUT = 3;
    public static final byte ANSWER = 4;
    public static final byte EVENT = 5;
    public static final byte OUTCOME = 6;
    public static final byte NOTE = 7;
    public static final byte END = 8;

    private TraceFormat() {
    }

    public static void writeVarInt(DataOutput out, int value) throws IOException {
        while ((value & ~0x7F) != 0) {
            out.writeByte((value & 0x7F) | 0x80);
            value >>>= 7;
        }
        out.writeByte(value);
    }

    public static int readVarInt(DataInput in) throws IOException {
        int value = 0;
        int shift = 0;
        while (true) {
            byte b = in.readByte();
            value |= (b & 0x7F) << shift;
            if ((b & 0x80) == 0) {
                return value;
            }
            shift += 7;
            if (shift > 28) {
                throw new IOException("VarInt too long");
            }
        }
    }

    /**
     * Length prefixed UTF-8, without the 64 KB limit of {@link DataOutput#writeUTF}.
     */
    public static void writeString(DataOutput out, String value) throws IOException {
        byte[] bytes = value.getBytes(StandardCharsets.UTF_8);
        writeVarInt(out, bytes.length);
        out.write(bytes);
    }

    public static String readString(DataInput in) throws IOException {
        int length = readVarInt(in);
        if (length < 0 || length > 64 * 1024 * 1024) {
            throw new IOException("Bad string length " + length);
        }
        byte[] bytes = new byte[length];
        in.readFully(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public static void writeNullableString(DataOutput out, String value) throws IOException {
        out.writeBoolean(value != null);
        if (value != null) {
            writeString(out, value);
        }
    }

    public static String readNullableString(DataInput in) throws IOException {
        return in.readBoolean() ? readString(in) : null;
    }

    /**
     * Reads the file start and checks the magic and version.
     *
     * @throws IOException if this is not a trace, or one of another format version
     */
    public static void readPreamble(DataInput in) throws IOException {
        byte[] magic = new byte[MAGIC.length];
        try {
            in.readFully(magic);
        } catch (EOFException e) {
            throw new IOException("Not a trace: empty file", e);
        }
        if (!java.util.Arrays.equals(magic, MAGIC)) {
            throw new IOException("Not a trace: bad magic");
        }
        int version = in.readInt();
        if (version != VERSION) {
            throw new IOException("Trace format " + version + " is not supported by this build (format "
                    + VERSION + ")");
        }
    }

    public static void writePreamble(DataOutput out) throws IOException {
        out.write(MAGIC);
        out.writeInt(VERSION);
    }

    /**
     * Frames one entry: tag, payload length, payload.
     */
    public static void writeEntry(DataOutput out, byte tag, byte[] payload) throws IOException {
        out.writeByte(tag);
        writeVarInt(out, payload.length);
        out.write(payload);
    }
}
