package me.raph.anticheat.replay;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;
import me.raph.anticheat.capture.TraceFormat;
import me.raph.anticheat.capture.TraceHeader;
import org.jspecify.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Stream;

/**
 * The regression corpus: promoted traces in {@code src/test/resources/corpus/<label>/}, each a past false positive
 * that must replay clean once fixed, or a canary that must flag.
 * <pre>
 *   corpus/verified-vanilla/&lt;name&gt;.actrace
 *   corpus/verified-vanilla/&lt;name&gt;.expect.json   optional: {"quarantine": {"issue": ..., "until": "2027-01-31"}}
 * </pre>
 */
public final class Corpus {

    public static final Path SOURCE = Path.of("src", "test", "resources", "corpus");
    public static final String CANARY = "canary";
    /**
     * Labels of legit play, in order of trust: these must replay without a trigger.
     */
    public static final List<String> LEGIT = List.of(TraceHeader.LABEL_VANILLA, TraceHeader.LABEL_MODDED,
            "staff-vouched", "reported-fp");
    public static final Set<String> LABELS = Set.of(TraceHeader.LABEL_VANILLA, TraceHeader.LABEL_MODDED,
            TraceHeader.LABEL_VOUCHED, TraceHeader.LABEL_REPORTED_FP, CANARY);
    public static final String EXPECT_EXTENSION = ".expect.json";

    private static final Gson GSON = new Gson();

    private Corpus() {
    }

    /**
     * A false positive not fixed yet: its trace may still trigger until {@code until}.
     */
    public record Quarantine(String issue, String until, @Nullable String reason) {

        public LocalDate untilDate() {
            try {
                return LocalDate.parse(until);
            } catch (DateTimeParseException e) {
                return LocalDate.MIN;
            }
        }

        public boolean expired(LocalDate today) {
            return today.isAfter(untilDate());
        }
    }

    public record Expectation(@Nullable Quarantine quarantine) {
        public static final Expectation NONE = new Expectation(null);
    }

    /**
     * One trace of the corpus.
     */
    public record Entry(Path trace, String label, Expectation expectation) {

        public String name() {
            return label + "/" + trace.getFileName();
        }

        public boolean canary() {
            return CANARY.equals(label);
        }
    }

    /**
     * Every trace under {@code root}, sorted by label and name.
     */
    public static List<Entry> list(Path root) throws IOException {
        List<Entry> entries = new ArrayList<>();
        if (!Files.isDirectory(root)) {
            return entries;
        }
        try (Stream<Path> files = Files.walk(root, 2)) {
            for (Path trace : files.filter(file -> file.getFileName().toString().endsWith(TraceFormat.EXTENSION))
                                   .sorted().toList()) {
                String label = trace.getParent().equals(root) ? "unlabelled"
                        : trace.getParent().getFileName().toString();
                entries.add(new Entry(trace, label, expectation(trace)));
            }
        }
        return entries;
    }

    static Path expectationFile(Path trace) {
        String name = trace.getFileName().toString();
        return trace.resolveSibling(name.substring(0, name.length() - TraceFormat.EXTENSION.length())
                + EXPECT_EXTENSION);
    }

    static Expectation expectation(Path trace) throws IOException {
        Path file = expectationFile(trace);
        if (!Files.isRegularFile(file)) {
            return Expectation.NONE;
        }
        try {
            Expectation expectation = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Expectation.class);
            return expectation == null ? Expectation.NONE : expectation;
        } catch (JsonParseException e) {
            throw new IOException("Bad " + file.getFileName() + ": " + e.getMessage(), e);
        }
    }

    static void writeExpectation(Path trace, Expectation expectation) throws IOException {
        Files.writeString(expectationFile(trace), new com.google.gson.GsonBuilder().setPrettyPrinting().create()
                                                                                  .toJson(expectation) + "\n",
                StandardCharsets.UTF_8);
    }
}
