package me.raph.anticheat.stage;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/**
 * Writes one JSON file per session in {@code plugins/AntiCheatStage/sessions/}: zones visited, checklist coverage,
 * every flag with where it happened, and the trace it went into. The trace itself (with the same notes) is the
 * false positive report; this file is the coverage record, kept even when nothing flagged.
 */
final class SessionReport {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                                                                        .withZone(ZoneId.systemDefault());

    private final Stage stage;
    private final Path folder;
    private final Logger logger;

    SessionReport(Stage stage, Path folder, Logger logger) {
        this.stage = stage;
        this.folder = folder;
        this.logger = logger;
    }

    void write(Tester tester) {
        long now = System.currentTimeMillis();
        JsonObject root = new JsonObject();
        root.addProperty("player", tester.name);
        root.addProperty("uuid", tester.id.toString());
        root.addProperty("start", Instant.ofEpochMilli(tester.joinedMillis).toString());
        root.addProperty("end", Instant.ofEpochMilli(now).toString());
        root.addProperty("recorded", tester.recorded);
        if (tester.trace != null) {
            root.addProperty("trace", tester.trace.toAbsolutePath().toString());
            root.addProperty("traceNote", "kept only if something triggered: " + !tester.flags.isEmpty());
        }
        JsonArray visited = new JsonArray();
        tester.visited.forEach(visited::add);
        root.add("zonesVisited", visited);

        JsonObject coverage = new JsonObject();
        int done = 0;
        int total = 0;
        for (Zone zone : stage.zones()) {
            if (zone.tasks().isEmpty()) {
                continue;
            }
            JsonObject zoneJson = new JsonObject();
            JsonArray tasks = new JsonArray();
            int zoneDone = 0;
            for (Task task : zone.tasks()) {
                JsonObject taskJson = new JsonObject();
                taskJson.addProperty("task", task.id());
                taskJson.addProperty("text", task.text());
                boolean isDone = tester.isDone(zone, task);
                taskJson.addProperty("done", isDone);
                taskJson.addProperty("progress", tester.count(zone, task) + "/" + task.goal());
                tasks.add(taskJson);
                if (isDone) {
                    zoneDone++;
                }
            }
            zoneJson.addProperty("done", zoneDone);
            zoneJson.addProperty("total", zone.tasks().size());
            zoneJson.add("tasks", tasks);
            coverage.add(zone.id(), zoneJson);
            done += zoneDone;
            total += zone.tasks().size();
        }
        root.addProperty("coverage", done + "/" + total);
        root.add("zones", coverage);

        JsonArray flags = new JsonArray();
        for (Tester.Flag flag : tester.flags) {
            JsonObject flagJson = new JsonObject();
            flagJson.addProperty("time", Instant.ofEpochMilli(flag.millis).toString());
            flagJson.addProperty("kind", flag.kind);
            flagJson.addProperty("check", flag.check);
            flagJson.addProperty("value", flag.value);
            flagJson.addProperty("where", flag.where);
            flagJson.addProperty("bookmarked", flag.bookmarked);
            flags.add(flagJson);
        }
        root.add("flags", flags);

        String safeName = tester.name.replaceAll("[^A-Za-z0-9_]", "_");
        Path file = folder.resolve(FILE_TIME.format(Instant.ofEpochMilli(tester.joinedMillis)) + "-" + safeName
                + ".json");
        try {
            Files.createDirectories(folder);
            Files.writeString(file, GSON.toJson(root) + "\n", StandardCharsets.UTF_8);
        } catch (IOException e) {
            logger.warn("Could not write the session summary {}", file, e);
        }
    }
}
