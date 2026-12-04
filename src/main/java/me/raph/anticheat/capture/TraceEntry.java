package me.raph.anticheat.capture;

import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.Step;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInput;
import java.io.DataInputStream;
import java.io.DataOutput;
import java.io.DataOutputStream;
import java.io.IOException;

import static me.raph.anticheat.capture.TraceFormat.*;

/**
 * One decoded entry of a trace. See {@link TraceFormat} for the layout and {@link TraceCodec} for the payloads.
 */
public sealed interface TraceEntry {

    /**
     * Tag of this entry in the file.
     */
    byte tag();

    record Header(TraceHeader header) implements TraceEntry {
        @Override
        public byte tag() {
            return HEADER;
        }
    }

    /**
     * A step started (join, drain or tick), with the clock frozen for it.
     */
    record StepEntry(Step step, long millis, long nanos, int tick) implements TraceEntry {
        @Override
        public byte tag() {
            return STEP;
        }
    }

    /**
     * An input the dispatcher processed, with the time it was received at.
     */
    record InputEntry(long nanos, PacketInput input) implements TraceEntry {
        @Override
        public byte tag() {
            return INPUT;
        }
    }

    /**
     * What the server answered. {@code value} is a {@link TraceCodec.Unreplayable} for a value that needs a server.
     */
    record AnswerEntry(Answer<?> question, @Nullable String argument, @Nullable Object value) implements TraceEntry {
        @Override
        public byte tag() {
            return ANSWER;
        }
    }

    record EventEntry(ServerEvent event) implements TraceEntry {
        @Override
        public byte tag() {
            return EVENT;
        }
    }

    record OutcomeEntry(Outcome outcome) implements TraceEntry {
        @Override
        public byte tag() {
            return OUTCOME;
        }
    }

    /**
     * Free text for humans: why a recording stopped, a tester bookmark, a zone entered.
     */
    record Note(long millis, String kind, String text) implements TraceEntry {
        @Override
        public byte tag() {
            return NOTE;
        }
    }

    /**
     * Written last by a recording that ended normally. A trace without it was cut short (crash).
     */
    record End(long millis, String reason) implements TraceEntry {
        @Override
        public byte tag() {
            return END;
        }
    }

    /**
     * The payload of {@code entry}.
     */
    static byte[] encode(TraceEntry entry) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(64);
        DataOutputStream out = new DataOutputStream(bytes);
        writePayload(out, entry);
        return bytes.toByteArray();
    }

    static void writePayload(DataOutput out, TraceEntry entry) throws IOException {
        switch (entry) {
            case Header e -> writeString(out, e.header().toJson());
            case StepEntry e -> {
                writeString(out, e.step().name());
                out.writeLong(e.millis());
                out.writeLong(e.nanos());
                out.writeInt(e.tick());
            }
            case InputEntry e -> {
                out.writeLong(e.nanos());
                TraceCodec.writeInput(out, e.input());
            }
            case AnswerEntry e -> TraceCodec.writeAnswer(out, e.question(), e.argument(), e.value());
            case EventEntry e -> TraceCodec.writeEvent(out, e.event());
            case OutcomeEntry e -> TraceCodec.writeOutcome(out, e.outcome());
            case Note e -> {
                out.writeLong(e.millis());
                writeString(out, e.kind());
                writeString(out, e.text());
            }
            case End e -> {
                out.writeLong(e.millis());
                writeString(out, e.reason());
            }
        }
    }

    /**
     * Decodes one payload. Inputs and answers holding PacketEvents types need a PacketEvents instance.
     *
     * @return the entry, or {@code null} for a tag this build does not know (skipped)
     */
    static @Nullable TraceEntry decode(byte tag, byte[] payload) throws IOException {
        DataInput in = new DataInputStream(new ByteArrayInputStream(payload));
        return switch (tag) {
            case HEADER -> new Header(TraceHeader.fromJson(readString(in)));
            case STEP -> new StepEntry(step(readString(in)), in.readLong(), in.readLong(), in.readInt());
            case INPUT -> new InputEntry(in.readLong(), TraceCodec.readInput(in));
            case ANSWER -> {
                TraceCodec.ReadAnswer answer = TraceCodec.readAnswer(in);
                yield new AnswerEntry(answer.question(), answer.argument(), answer.value());
            }
            case EVENT -> new EventEntry(TraceCodec.readEvent(in));
            case OUTCOME -> new OutcomeEntry(TraceCodec.readOutcome(in));
            case NOTE -> new Note(in.readLong(), readString(in), readString(in));
            case END -> new End(in.readLong(), readString(in));
            default -> null;
        };
    }

    /**
     * Only the millis of a {@link StepEntry} payload, without decoding the rest.
     */
    static long stepMillis(byte[] payload) throws IOException {
        DataInput in = new DataInputStream(new ByteArrayInputStream(payload));
        readString(in);
        return in.readLong();
    }

    private static Step step(String name) throws IOException {
        try {
            return Step.valueOf(name);
        } catch (IllegalArgumentException e) {
            throw new IOException("Unknown step " + name, e);
        }
    }
}
