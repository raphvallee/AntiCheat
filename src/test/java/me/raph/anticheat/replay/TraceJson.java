package me.raph.anticheat.replay;

import com.github.retrooper.packetevents.protocol.entity.type.EntityType;
import com.github.retrooper.packetevents.protocol.item.ItemStack;
import com.github.retrooper.packetevents.protocol.potion.PotionType;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import me.raph.anticheat.capture.TraceEntry;
import me.raph.anticheat.server.Answer;

import java.lang.reflect.RecordComponent;
import java.util.Collection;
import java.util.Map;

/**
 * Trace entries as JSON, for humans: records become objects, PacketEvents types become their names, chunk sections a
 * count. Not meant to be read back.
 */
public final class TraceJson {

    private TraceJson() {
    }

    public static JsonObject entry(TraceEntry entry) {
        JsonObject json = new JsonObject();
        json.addProperty("entry", entry.getClass().getSimpleName().replace("Entry", "").toLowerCase());
        switch (entry) {
            case TraceEntry.Header header -> json.add("header", value(header.header()));
            case TraceEntry.InputEntry input -> {
                json.addProperty("nanos", input.nanos());
                json.addProperty("type", input.input().getClass().getSimpleName());
                json.add("input", value(input.input()));
            }
            case TraceEntry.AnswerEntry answer -> {
                json.addProperty("question", answer.question().name());
                if (answer.argument() != null) {
                    json.addProperty("argument", answer.argument());
                }
                json.add("value", value(answer.value()));
            }
            case TraceEntry.EventEntry event -> {
                json.addProperty("type", event.event().getClass().getSimpleName());
                json.add("event", value(event.event()));
            }
            default -> {
                JsonObject fields = value(entry).getAsJsonObject();
                fields.entrySet().forEach(field -> json.add(field.getKey(), field.getValue()));
            }
        }
        return json;
    }

    /**
     * Any value of a trace as JSON.
     */
    public static JsonElement value(Object value) {
        return switch (value) {
            case null -> JsonNull.INSTANCE;
            case Number number -> new JsonPrimitive(number);
            case Boolean bool -> new JsonPrimitive(bool);
            case Character character -> new JsonPrimitive(character);
            case String text -> new JsonPrimitive(text);
            case Enum<?> constant -> new JsonPrimitive(constant.name());
            case Answer<?> answer -> new JsonPrimitive(answer.name());
            case EntityType type -> new JsonPrimitive(type.getName().toString());
            case PotionType type -> new JsonPrimitive(type.getName().toString());
            case ItemStack item -> new JsonPrimitive(item.isEmpty() ? "empty"
                    : item.getType().getName() + " x" + item.getAmount());
            case BaseChunk[] sections -> {
                int filled = 0;
                for (BaseChunk section : sections) {
                    if (section != null && !section.isEmpty()) {
                        filled++;
                    }
                }
                yield new JsonPrimitive(sections.length + " sections, " + filled + " with blocks");
            }
            case int[] ints -> {
                JsonArray array = new JsonArray();
                for (int i : ints) {
                    array.add(i);
                }
                yield array;
            }
            case Collection<?> collection -> {
                JsonArray array = new JsonArray();
                for (Object element : collection) {
                    array.add(value(element));
                }
                yield array;
            }
            case Map<?, ?> map -> {
                JsonObject object = new JsonObject();
                map.forEach((key, element) -> object.add(String.valueOf(key), value(element)));
                yield object;
            }
            case Record record -> {
                JsonObject object = new JsonObject();
                for (RecordComponent component : record.getClass().getRecordComponents()) {
                    try {
                        object.add(component.getName(), value(component.getAccessor().invoke(record)));
                    } catch (ReflectiveOperationException e) {
                        object.addProperty(component.getName(), "?");
                    }
                }
                yield object;
            }
            default -> new JsonPrimitive(value.toString());
        };
    }
}
