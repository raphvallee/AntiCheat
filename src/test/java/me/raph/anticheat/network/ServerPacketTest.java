package me.raph.anticheat.network;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class ServerPacketTest {

    /**
     * The pipeline asks the server about each attribute in iteration order: the order must not depend on the JVM
     * (found by the Line's self-replay: Map.copyOf iterates differently live and in the replay).
     */
    @Test
    void attributesIterateInKeyOrderWhateverTheSourceMap() {
        Map<String, Double> source = new HashMap<>();
        source.put("minecraft:movement_speed", 0.1);
        source.put("minecraft:entity_interaction_range", 3.0);
        source.put("minecraft:block_interaction_range", 4.5);

        ServerPacket.Attributes fromHashMap = new ServerPacket.Attributes(1, source);
        ServerPacket.Attributes fromCopy = new ServerPacket.Attributes(1, Map.copyOf(source));

        List<String> sorted = List.of("minecraft:block_interaction_range", "minecraft:entity_interaction_range",
                "minecraft:movement_speed");
        assertEquals(sorted, List.copyOf(fromHashMap.values().keySet()));
        assertEquals(sorted, List.copyOf(fromCopy.values().keySet()));
        assertEquals(fromHashMap, fromCopy);
    }
}
