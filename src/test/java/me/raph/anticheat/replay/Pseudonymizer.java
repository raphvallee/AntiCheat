package me.raph.anticheat.replay;

import me.raph.anticheat.capture.TraceEntry;
import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.capture.TraceReader;
import me.raph.anticheat.capture.TraceWriter;
import me.raph.anticheat.server.Outcome;

import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.RecordComponent;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Rewrites a trace without the identity of anyone in it, before it goes into git: every UUID (the player, the
 * entities and players they saw, attack targets) is replaced by a stable stand-in, and the player's name by
 * {@code player-xxxxxxxx}. The same UUID always maps to the same stand-in within a trace, so the replay is unchanged.
 */
public final class Pseudonymizer {

    private final Map<UUID, UUID> uuids = new HashMap<>();
    private final String salt;

    /**
     * @param salt makes stand-ins differ between traces, so two traces cannot be linked through them
     */
    public Pseudonymizer(String salt) {
        this.salt = salt;
    }

    UUID map(UUID uuid) {
        return uuids.computeIfAbsent(uuid, original -> UUID.nameUUIDFromBytes(
                (salt + ":" + original).getBytes(StandardCharsets.UTF_8)));
    }

    String name(UUID player) {
        return "player-" + map(player).toString().substring(0, 8);
    }

    /**
     * Copies {@code from} to {@code to}, pseudonymised.
     */
    public void rewrite(Path from, Path to) throws IOException {
        try (TraceReader reader = TraceReader.open(from); TraceWriter writer = TraceWriter.create(to)) {
            String realName = null;
            String standIn = null;
            TraceEntry entry;
            while ((entry = reader.next()) != null) {
                if (entry instanceof TraceEntry.Header header) {
                    realName = header.header().playerName();
                    standIn = name(header.header().player());
                    writer.write(new TraceEntry.Header(header(header.header())));
                    continue;
                }
                writer.write(entry(entry, realName, standIn));
            }
            if (reader.truncated()) {
                throw new IOException("The trace is cut off: promote it only once it reads to its end");
            }
        }
    }

    private TraceHeader header(TraceHeader header) {
        List<String> labels = new ArrayList<>(header.labels());
        if (!labels.contains("pseudonymised")) {
            labels.add("pseudonymised");
        }
        return new TraceHeader(header.format(), header.pluginVersion(), header.serverVersion(),
                header.minecraftVersion(), header.serverProtocol(), header.clientProtocol(), map(header.player()),
                name(header.player()), header.brand(), header.source(), labels, header.attestation(),
                header.keepOn(), header.nearMisses(), header.config(), header.predictionAvailable(),
                header.redactions(), header.startMillis(), header.endMillis(), header.endReason(),
                new LinkedHashMap<>(header.outcomes()), header.triggers(), window(header));
    }

    /**
     * Who saved a window is staff, not a name; the player's name in the note becomes their stand-in.
     */
    private TraceHeader.@Nullable Window window(TraceHeader header) {
        TraceHeader.Window window = header.window();
        if (window == null) {
            return null;
        }
        String note = window.note() == null ? null
                : window.note().replace(header.playerName(), name(header.player()));
        return new TraceHeader.Window(window.keyframeMillis(), window.warmupMillis(), window.reason(),
                window.by() == null ? null : "staff", note, window.flagMillis(), window.rejected());
    }

    private TraceEntry entry(TraceEntry entry, String realName, String standIn) {
        return switch (entry) {
            case TraceEntry.InputEntry input -> new TraceEntry.InputEntry(input.nanos(),
                    (me.raph.anticheat.network.PacketInput) rewrite(input.input()));
            case TraceEntry.AnswerEntry answer -> new TraceEntry.AnswerEntry(answer.question(), answer.argument(),
                    rewrite(answer.value()));
            case TraceEntry.OutcomeEntry outcome when realName != null -> {
                Outcome o = outcome.outcome();
                yield new TraceEntry.OutcomeEntry(new Outcome(o.kind(), o.checkId(), o.value(),
                        o.detail().replace(realName, standIn), o.millis()));
            }
            default -> entry;
        };
    }

    /**
     * {@code value} with every UUID inside it mapped; records are rebuilt only when something changed.
     */
    Object rewrite(Object value) {
        return switch (value) {
            case null -> null;
            case UUID uuid -> map(uuid);
            case Record record -> {
                RecordComponent[] components = record.getClass().getRecordComponents();
                Object[] values = new Object[components.length];
                Class<?>[] types = new Class<?>[components.length];
                boolean changed = false;
                try {
                    for (int i = 0; i < components.length; i++) {
                        Object original = components[i].getAccessor().invoke(record);
                        values[i] = rewrite(original);
                        types[i] = components[i].getType();
                        changed |= values[i] != original;
                    }
                    if (!changed) {
                        yield record;
                    }
                    Constructor<?> constructor = record.getClass().getDeclaredConstructor(types);
                    constructor.setAccessible(true);
                    yield constructor.newInstance(values);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException("Cannot rewrite " + record.getClass().getSimpleName(), e);
                }
            }
            case List<?> list -> {
                List<Object> copy = new ArrayList<>(list.size());
                boolean changed = false;
                for (Object element : list) {
                    Object mapped = rewrite(element);
                    copy.add(mapped);
                    changed |= mapped != element;
                }
                yield changed ? java.util.Collections.unmodifiableList(copy) : list;
            }
            default -> value;
        };
    }
}
