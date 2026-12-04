package me.raph.anticheat.capture;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.entity.type.EntityTypes;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.item.type.ItemTypes;
import com.github.retrooper.packetevents.protocol.potion.PotionType;
import com.github.retrooper.packetevents.protocol.potion.PotionTypes;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.impl.v_1_18.Chunk_v1_18;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.IntegrationInput;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.replay.OfflinePacketEvents;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.update.BlockPos;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.MotionType;
import me.raph.anticheat.update.PredictionUpdate;
import me.raph.anticheat.update.Vec3;
import org.bukkit.GameMode;
import org.bukkit.entity.Pose;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every input, answer, event and outcome must read back exactly as written. Inputs are built reflectively, one per
 * record of the sealed packet interfaces, so a new packet record without a codec fails here.
 */
class TraceCodecTest {

    @BeforeAll
    static void packetEvents() {
        OfflinePacketEvents.install();
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3})
    void everyInputRoundTrips(int seed) throws Exception {
        List<PacketInput> inputs = new ArrayList<>();
        Samples samples = new Samples(seed);
        for (Class<?> type : ClientPacket.class.getPermittedSubclasses()) {
            inputs.add((PacketInput) samples.record(type));
        }
        for (Class<?> type : ServerPacket.class.getPermittedSubclasses()) {
            inputs.add((PacketInput) samples.record(type));
        }
        inputs.add(new IntegrationInput.Prediction((PredictionUpdate) samples.record(PredictionUpdate.class)));
        Set<Integer> ids = new HashSet<>();
        for (PacketInput input : inputs) {
            byte[] bytes = write(out -> TraceCodec.writeInput(out, input));
            int id = TraceFormat.readVarInt(new DataInputStream(new ByteArrayInputStream(bytes)));
            assertTrue(ids.add(id), "Two inputs share the id " + id + ": " + input.getClass().getSimpleName());
            PacketInput read = TraceCodec.readInput(in(bytes));
            assertDeepEquals(input, read, input.getClass().getSimpleName());
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void everyEventRoundTrips(int seed) throws Exception {
        Samples samples = new Samples(seed);
        for (Class<?> type : ServerEvent.class.getPermittedSubclasses()) {
            ServerEvent event = (ServerEvent) samples.record(type);
            ServerEvent read = TraceCodec.readEvent(in(write(out -> TraceCodec.writeEvent(out, event))));
            assertEquals(event, read);
        }
    }

    @Test
    void everyAnswerRoundTrips() throws Exception {
        Samples samples = new Samples(5);
        for (Answer<?> question : Answers.all()) {
            if (question == Answers.SERVER_BLOCK) {
                continue; // Block data needs a server; read back as unreplayable, see below.
            }
            Object value = samples.value(question.type(), question.type());
            String argument = question.hasArgument() ? "minecraft:arg" : null;
            TraceCodec.ReadAnswer read = TraceCodec.readAnswer(in(write(out ->
                    TraceCodec.writeAnswer(out, question, argument, value))));
            assertSame(question, read.question());
            assertEquals(argument, read.argument());
            assertDeepEquals(value, read.value(), question.name());
        }
    }

    @Test
    void missingAnswersRoundTrip() throws Exception {
        TraceCodec.ReadAnswer read = TraceCodec.readAnswer(in(write(out ->
                TraceCodec.writeAnswer(out, Answers.ENTITY_SIZE, "12", null))));
        assertNull(read.value());
        assertEquals("12", read.argument());
    }

    @Test
    void outcomesRoundTrip() throws Exception {
        for (Outcome.Kind kind : Outcome.Kind.values()) {
            Outcome outcome = new Outcome(kind, "SpeedA", 3.5, "detail " + kind, 1_700_000_000_123L);
            assertEquals(outcome, TraceCodec.readOutcome(in(write(out -> TraceCodec.writeOutcome(out, outcome)))));
        }
    }

    @Test
    void entriesRoundTripThroughTheirTags() throws Exception {
        List<TraceEntry> entries = List.of(
                new TraceEntry.StepEntry(me.raph.anticheat.server.Step.DRAIN, 1L, 2L, 3),
                new TraceEntry.InputEntry(42L, new ClientPacket.Pong(7)),
                new TraceEntry.EventEntry(new ServerEvent.Decay(1.5)),
                new TraceEntry.OutcomeEntry(new Outcome(Outcome.Kind.FLAG, "FlyA", 2.0, "d", 9L)),
                new TraceEntry.Note(5L, "bookmark", "jumped"),
                new TraceEntry.End(6L, "quit"));
        for (TraceEntry entry : entries) {
            assertEquals(entry, TraceEntry.decode(entry.tag(), TraceEntry.encode(entry)));
        }
        assertNull(TraceEntry.decode((byte) 99, new byte[0]), "unknown tags are skipped");
    }

    // ---------------------------------------------------------------- helpers

    interface Body {
        void write(DataOutputStream out) throws IOException;
    }

    static byte[] write(Body body) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        body.write(new DataOutputStream(bytes));
        return bytes.toByteArray();
    }

    static DataInputStream in(byte[] bytes) {
        return new DataInputStream(new ByteArrayInputStream(bytes));
    }

    /**
     * Equality that also compares arrays, chunk sections and item stacks by content.
     */
    static void assertDeepEquals(Object expected, Object actual, String path) throws Exception {
        if (expected == null || actual == null) {
            assertEquals(expected, actual, path);
            return;
        }
        if (expected instanceof Record) {
            assertEquals(expected.getClass(), actual.getClass(), path);
            for (RecordComponent component : expected.getClass().getRecordComponents()) {
                assertDeepEquals(component.getAccessor().invoke(expected), component.getAccessor().invoke(actual),
                        path + "." + component.getName());
            }
        } else if (expected instanceof int[] ints) {
            assertArrayEquals(ints, (int[]) actual, path);
        } else if (expected instanceof Object[] array) {
            Object[] other = (Object[]) actual;
            assertEquals(array.length, other.length, path);
            for (int i = 0; i < array.length; i++) {
                assertDeepEquals(array[i], other[i], path + "[" + i + "]");
            }
        } else if (expected instanceof List<?> list) {
            List<?> other = (List<?>) actual;
            assertEquals(list.size(), other.size(), path);
            for (int i = 0; i < list.size(); i++) {
                assertDeepEquals(list.get(i), other.get(i), path + "[" + i + "]");
            }
        } else if (expected instanceof Map<?, ?> map && !map.isEmpty()
                && map.values().iterator().next() instanceof ItemStack) {
            Map<?, ?> other = (Map<?, ?>) actual;
            assertEquals(map.keySet(), other.keySet(), path);
            for (Object key : map.keySet()) {
                assertDeepEquals(map.get(key), other.get(key), path + "[" + key + "]");
            }
        } else if (expected instanceof BaseChunk chunk) {
            BaseChunk other = (BaseChunk) actual;
            assertEquals(chunk.isEmpty(), other.isEmpty(), path);
            for (int i = 0; i < 4096; i++) {
                assertEquals(chunk.getBlockId(i & 15, i >> 8, (i >> 4) & 15),
                        other.getBlockId(i & 15, i >> 8, (i >> 4) & 15), path + " block " + i);
            }
        } else if (expected instanceof ItemStack item) {
            ItemStack other = (ItemStack) actual;
            assertEquals(item.isEmpty(), other.isEmpty(), path);
            if (!item.isEmpty()) {
                assertEquals(item.getType(), other.getType(), path);
                assertEquals(item.getAmount(), other.getAmount(), path);
            }
        } else {
            assertEquals(expected, actual, path);
        }
    }

    /**
     * Distinct values for every field, so two swapped fields of the same type are caught.
     */
    static final class Samples {

        private final int seed;
        private int counter;

        Samples(int seed) {
            this.seed = seed;
            this.counter = seed * 100;
        }

        Object record(Class<?> type) throws Exception {
            RecordComponent[] components = type.getRecordComponents();
            Class<?>[] types = new Class<?>[components.length];
            Object[] values = new Object[components.length];
            for (int i = 0; i < components.length; i++) {
                types[i] = components[i].getType();
                values[i] = value(components[i].getType(), components[i].getGenericType());
            }
            Constructor<?> constructor = type.getDeclaredConstructor(types);
            constructor.setAccessible(true);
            return constructor.newInstance(values);
        }

        Object value(Class<?> type, Type generic) throws Exception {
            int n = ++counter;
            if (type == int.class || type == Integer.class) {
                return n;
            }
            if (type == long.class || type == Long.class) {
                return n * 1_000_003L;
            }
            if (type == double.class || type == Double.class) {
                return n + 0.25;
            }
            if (type == float.class || type == Float.class) {
                return n + 0.5f;
            }
            if (type == boolean.class || type == Boolean.class) {
                return ((n * 2_654_435_761L) >>> (seed + 3) & 1L) == 1L;
            }
            if (type == byte.class || type == Byte.class) {
                return (byte) n;
            }
            if (type == String.class) {
                return "s" + n;
            }
            if (type.isEnum()) {
                Object[] constants = type.getEnumConstants();
                return constants[n % constants.length];
            }
            if (type == Vec3.class) {
                return new Vec3(n + 0.1, n + 0.2, -n - 0.3);
            }
            if (type == BlockPos.class) {
                return new BlockPos(n, -n, n * 2);
            }
            if (type == Box.class) {
                return new Box(n, n + 1, n + 2, n + 3, n + 4, n + 5);
            }
            if (type == UUID.class) {
                return new UUID(n, n * 31L);
            }
            if (type == int[].class) {
                return new int[]{n, n + 1, -n};
            }
            if (type == EntityType.class) {
                return seed % 2 == 0 ? EntityTypes.ZOMBIE : EntityTypes.PIG;
            }
            if (type == PotionType.class) {
                return seed % 2 == 0 ? PotionTypes.SPEED : PotionTypes.JUMP_BOOST;
            }
            if (type == ItemStack.class) {
                return item(n);
            }
            if (type == BaseChunk[].class) {
                return sections(n);
            }
            if (type == GameMode.class || type == Pose.class) {
                Object[] constants = type.getEnumConstants();
                return constants[n % constants.length];
            }
            if (type == Set.class) {
                return EnumSet.of(MotionType.values()[n % MotionType.values().length]);
            }
            if (type == List.class) {
                Type element = ((ParameterizedType) generic).getActualTypeArguments()[0];
                if (element == ItemStack.class) {
                    List<ItemStack> items = new ArrayList<>();
                    items.add(item(n));
                    items.add(ItemStack.EMPTY);
                    items.add(item(n + 1));
                    return items;
                }
                if (element == ServerPacket.BlockChange.class) {
                    return List.of(record(ServerPacket.BlockChange.class), record(ServerPacket.BlockChange.class));
                }
                if (element == Probes.Effect.class) {
                    return List.of(new Probes.Effect("minecraft:speed", 1, 200));
                }
                throw new IllegalArgumentException("No sample for List<" + element + ">");
            }
            if (type == Map.class) {
                Type[] arguments = ((ParameterizedType) generic).getActualTypeArguments();
                if (arguments[1] == Double.class) {
                    return Map.of("minecraft:movement_speed", n + 0.5, "minecraft:jump_strength", 0.42);
                }
                if (arguments[1] == ItemStack.class) {
                    return Map.of(36, item(n), 45, item(n + 2));
                }
                throw new IllegalArgumentException("No sample for " + generic);
            }
            if (type.isRecord()) {
                return record(type);
            }
            throw new IllegalArgumentException("No sample for " + generic);
        }

        private ItemStack item(int n) {
            return ItemStack.builder().type(n % 2 == 0 ? ItemTypes.DIAMOND_SWORD : ItemTypes.COBBLESTONE)
                            .amount(1 + n % 16).build();
        }

        private BaseChunk[] sections(int n) {
            BaseChunk empty = BaseChunk.create();
            Chunk_v1_18 mixed = (Chunk_v1_18) BaseChunk.create();
            int count = 0;
            for (int i = 0; i < 4096; i += 3) {
                mixed.set(i & 15, i >> 8, (i >> 4) & 15, 1 + (i / 7 + n) % 5);
                count++;
            }
            // As a chunk from the server: its block count is exact.
            mixed.setBlockCount(count);
            Chunk_v1_18 full = (Chunk_v1_18) BaseChunk.create();
            for (int i = 0; i < 4096; i++) {
                full.set(i & 15, i >> 8, (i >> 4) & 15, 1);
            }
            full.setBlockCount(4096);
            return new BaseChunk[]{null, empty, mixed, full};
        }
    }
}
