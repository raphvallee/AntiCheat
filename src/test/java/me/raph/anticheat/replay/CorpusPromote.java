package me.raph.anticheat.replay;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.capture.TraceFormat;
import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.capture.TraceReader;
import me.raph.anticheat.server.Outcome;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Copies a kept trace into the regression corpus, pseudonymised:
 * <pre>
 *   ./gradlew corpusPromote --args="&lt;trace&gt; &lt;label&gt; [--quarantine &lt;issue&gt; --until &lt;yyyy-mm-dd&gt; [--reason &lt;text&gt;]]
 *                                   [--keep-identity] [--grim-reviewed]"
 * </pre>
 * A legit trace that still triggers with the current build is a false positive not fixed yet: it needs a
 * quarantine (an issue and a date), or the corpus test would fail. A canary must flag. A trace where Grim flagged
 * the player is {@code verified-vanilla} only once someone looked at Grim's flags and calls them Grim's own false
 * positives ({@code --grim-reviewed}). A {@code suspect} trace (a vouch rejected because of Grim's or packet checks'
 * flags) is never legit, only a canary.
 */
public final class CorpusPromote {

    private CorpusPromote() {
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2) {
            usage("");
        }
        Path trace = Path.of(args[0]);
        String label = args[1];
        String issue = null;
        String until = null;
        String reason = null;
        boolean keepIdentity = false;
        boolean grimReviewed = false;
        for (int i = 2; i < args.length; i++) {
            switch (args[i]) {
                case "--quarantine" -> issue = value(args, ++i);
                case "--until" -> until = value(args, ++i);
                case "--reason" -> reason = value(args, ++i);
                case "--keep-identity" -> keepIdentity = true;
                case "--grim-reviewed" -> grimReviewed = true;
                default -> usage("Unknown option " + args[i]);
            }
        }
        if (!Files.isRegularFile(trace)) {
            usage("No such trace: " + trace.toAbsolutePath());
        }
        if (!Corpus.LABELS.contains(label)) {
            usage("Unknown label '" + label + "', expected one of " + Corpus.LABELS);
        }
        if ((issue == null) != (until == null)) {
            usage("--quarantine and --until go together");
        }
        if (until != null) {
            try {
                LocalDate.parse(until);
            } catch (DateTimeParseException e) {
                usage("--until must be a date like 2027-01-31");
            }
        }

        TraceHeader header = TraceReader.readHeader(trace);
        List<String> labels = header.labels();
        if (labels.contains(TraceHeader.LABEL_SUSPECT) && !isCanary(label)) {
            String why = header.window() == null || header.window().rejected() == null ? "no reason recorded"
                    : header.window().rejected();
            fail("A vouch for this player was rejected (" + why + "), so the trace was saved as suspect and cannot"
                    + " be legit. If the rejection is wrong, reproduce the behaviour on the Proving Ground or with a"
                    + " bot and promote that trace instead.");
        }
        if (label.equals(TraceHeader.LABEL_VANILLA) && labels.contains(AntiCheatApi.LABEL_GRIM_FLAGGED)
                && !grimReviewed) {
            fail("Grim flagged this player during the session, so the trace is not verified-vanilla as it is."
                    + " Look at the witness notes in its report: if Grim's flags are Grim's own false positives,"
                    + " promote it with --grim-reviewed; otherwise do not promote it.");
        }
        ReplayResult result = ReplayHarness.replay(trace, ReplayHarness.Mode.LENIENT);
        if (result.failure() != null) {
            fail("The trace does not replay with this build: " + result.failure());
        }
        String triggers = result.triggers().stream().map(Outcome::signature).distinct()
                                .collect(Collectors.joining(", "));
        if (CorpusPromote.isCanary(label)) {
            if (result.flags().isEmpty()) {
                fail("A canary must flag, and this trace replays without a flag.");
            }
        } else if (!triggers.isEmpty() && issue == null) {
            fail("This trace still triggers with the current build (" + triggers + "). Fix the false positive"
                    + " first, or promote it with --quarantine <issue> --until <yyyy-mm-dd>.");
        } else if (triggers.isEmpty() && issue != null) {
            fail("This trace already replays clean: promote it without a quarantine.");
        }

        Path directory = Corpus.SOURCE.resolve(label);
        Files.createDirectories(directory);
        String name = trace.getFileName().toString().replaceFirst("\\.actrace$", "");
        if (!keepIdentity) {
            name = name.replaceAll("-[A-Za-z0-9_]{3,16}-([0-9a-f]{8})$", "-$1");
        }
        Path target = directory.resolve(name + TraceFormat.EXTENSION);
        if (Files.exists(target)) {
            fail("Already in the corpus: " + target);
        }
        if (keepIdentity) {
            Files.copy(trace, target);
        } else {
            new Pseudonymizer(UUID.randomUUID().toString()).rewrite(trace, target);
        }
        if (issue != null) {
            Corpus.writeExpectation(target, new Corpus.Expectation(new Corpus.Quarantine(issue, until, reason)));
        }
        System.out.println("Promoted to " + target + (keepIdentity ? "" : " (pseudonymised)")
                + (issue == null ? "" : ", quarantined until " + until));
        System.out.println("Replay with this build: " + (triggers.isEmpty() ? "clean" : triggers) + ", "
                + result.approximations());
    }

    private static boolean isCanary(String label) {
        return Corpus.CANARY.equals(label);
    }

    private static String value(String[] args, int index) {
        if (index >= args.length) {
            usage("Missing value after " + args[index - 1]);
        }
        return args[index];
    }

    private static void usage(String problem) {
        if (!problem.isEmpty()) {
            System.err.println(problem);
        }
        System.err.println("Usage: corpusPromote <trace> <label> [--quarantine <issue> --until <yyyy-mm-dd>"
                + " [--reason <text>]] [--keep-identity] [--grim-reviewed]");
        System.err.println("Labels: " + Corpus.LABELS);
        System.exit(2);
    }

    private static void fail(String message) {
        System.err.println(message);
        System.exit(1);
    }
}
