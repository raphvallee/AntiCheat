package me.raph.anticheat.capture;

import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/**
 * The trace folders and the one thread that touches them:
 * <pre>
 *   traces/tmp/&lt;name&gt;.actrace.part   sessions being recorded
 *   traces/inbox/&lt;name&gt;.actrace       kept traces (something flagged)
 *   traces/sessions.log                one line per session, kept or not
 * </pre>
 * Compression and every disk access run on its IO thread, never on the main or Netty threads.
 */
public final class TraceStore {

    /**
     * Data queued for the disk above which recordings stop (the disk cannot keep up).
     */
    static final long MAX_PENDING_BYTES = 64L * 1024L * 1024L;
    static final long MAX_SESSIONS_LOG_BYTES = 10L * 1024L * 1024L;

    private static final Pattern TRACE_NAME = Pattern.compile("[A-Za-z0-9._-]+\\.actrace");
    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                                                                        .withZone(ZoneOffset.UTC);

    private final Path tmp;
    private final Path inbox;
    private final Path sessionsLog;
    private final Logger logger;
    private final ExecutorService io;
    private final AtomicLong pending = new AtomicLong();
    private final Set<Path> failed = ConcurrentHashMap.newKeySet();
    /**
     * Open part files. IO thread only.
     */
    private final Map<Path, TraceWriter> writers = new HashMap<>();

    public TraceStore(Path root, Logger logger) {
        this.tmp = root.resolve("tmp");
        this.inbox = root.resolve("inbox");
        this.sessionsLog = root.resolve("sessions.log");
        this.logger = logger;
        this.io = Executors.newSingleThreadExecutor(runnable -> {
            Thread thread = new Thread(runnable, "AntiCheat-Traces");
            thread.setDaemon(true);
            return thread;
        });
    }

    public Path inbox() {
        return inbox;
    }

    /**
     * A file name for a new recording: start time, player name and a short id, so names sort by time.
     */
    static String baseName(long startMillis, String playerName, String id) {
        String safeName = playerName.replaceAll("[^A-Za-z0-9_]", "_");
        return FILE_TIME.format(Instant.ofEpochMilli(startMillis)) + "-" + safeName + "-" + id;
    }

    Path partFor(String baseName) {
        return tmp.resolve(baseName + TraceFormat.PART_EXTENSION);
    }

    /**
     * Where a recording named {@code baseName} goes if it is kept.
     */
    public Path inboxFor(String baseName) {
        return inbox.resolve(baseName + TraceFormat.EXTENSION);
    }

    // ---------------------------------------------------------------- recording

    /**
     * Queues entries already framed for a part file. Any thread.
     *
     * @return false when the disk cannot keep up or the file failed: the recording must stop
     */
    boolean append(Path part, byte[] framed) {
        if (failed.contains(part)) {
            return false;
        }
        if (pending.addAndGet(framed.length) > MAX_PENDING_BYTES) {
            pending.addAndGet(-framed.length);
            return false;
        }
        return submit(() -> {
            try {
                TraceWriter writer = writers.get(part);
                if (writer == null) {
                    writer = TraceWriter.create(part);
                    writers.put(part, writer);
                }
                writer.writeFramed(framed);
                writer.flush();
            } catch (IOException e) {
                if (failed.add(part)) {
                    logger.error("Could not write the trace {}", part.getFileName(), e);
                }
                closeWriter(part);
            } finally {
                pending.addAndGet(-framed.length);
            }
        });
    }

    /**
     * What to do with a recording that ended.
     *
     * @param part         its part file
     * @param baseName     its name
     * @param header       the final header
     * @param keep         whether something flagged
     * @param cutoffMillis steps after this are cut off
     * @param summary      the sessions.log line, without its result
     */
    public record Finish(Path part, String baseName, TraceHeader header, boolean keep, long cutoffMillis,
                         String summary) {
    }

    /**
     * @param kept  the kept file, {@code null} when deleted
     * @param error why keeping failed, {@code null} on success
     */
    public record FinishResult(@Nullable Path kept, @Nullable String error) {
    }

    /**
     * Closes a recording's file, then keeps (trimmed, with its final header) or deletes it. Runs after every queued
     * append of that recording.
     */
    public CompletableFuture<FinishResult> finish(Finish finish) {
        CompletableFuture<FinishResult> result = new CompletableFuture<>();
        boolean queued = submit(() -> {
            try {
                result.complete(finishNow(finish));
            } catch (RuntimeException e) {
                result.completeExceptionally(e);
            }
        });
        if (!queued) {
            result.complete(new FinishResult(null, "the trace store is closed"));
        }
        return result;
    }

    private FinishResult finishNow(Finish finish) {
        closeWriter(finish.part());
        failed.remove(finish.part());
        if (!finish.keep() || !Files.exists(finish.part())) {
            deleteQuietly(finish.part());
            appendSession(finish.summary() + " result=clean");
            return new FinishResult(null, null);
        }
        Path target = inboxFor(finish.baseName());
        try {
            copy(finish.part(), target, finish.header(), finish.cutoffMillis());
        } catch (IOException e) {
            logger.error("Could not keep the trace {}: the part file stays in traces/tmp", finish.baseName(), e);
            appendSession(finish.summary() + " result=error");
            return new FinishResult(null, e.getMessage());
        }
        deleteQuietly(finish.part());
        appendSession(finish.summary() + " result=kept file=" + target.getFileName());
        return new FinishResult(target, null);
    }

    /**
     * Writes {@code target}: the final header, then the entries of {@code part} up to the cutoff, then an end.
     */
    static void copy(Path part, Path target, TraceHeader header, long cutoffMillis) throws IOException {
        Path temp = target.resolveSibling(target.getFileName() + ".tmp");
        try (TraceReader reader = TraceReader.open(part); TraceWriter writer = TraceWriter.create(temp)) {
            writer.write(new TraceEntry.Header(header));
            TraceReader.RawEntry raw;
            while ((raw = reader.nextRaw()) != null) {
                if (raw.tag() == TraceFormat.HEADER || raw.tag() == TraceFormat.END) {
                    continue;
                }
                if (raw.tag() == TraceFormat.STEP && TraceEntry.stepMillis(raw.payload()) > cutoffMillis) {
                    break;
                }
                writer.write(raw.tag(), raw.payload());
            }
            writer.write(new TraceEntry.End(header.endMillis(),
                    header.endReason() == null ? "" : header.endReason()));
        } catch (IOException e) {
            deleteQuietly(temp);
            throw e;
        }
        Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
    }

    // ---------------------------------------------------------------- windows

    /**
     * Writes a window saved from a rolling buffer into the inbox: its header, the buffered entries (inflated where
     * deflated), then an end. The blobs are never changed by the buffer, so this runs on the IO thread.
     *
     * @return the kept file
     */
    public CompletableFuture<Path> saveWindow(String baseName, TraceHeader header, List<RollingBuffer.Blob> blobs) {
        CompletableFuture<Path> result = new CompletableFuture<>();
        boolean queued = submit(() -> {
            Path target = inboxFor(baseName);
            Path temp = target.resolveSibling(target.getFileName() + ".tmp");
            try {
                try (TraceWriter writer = TraceWriter.create(temp)) {
                    writer.write(new TraceEntry.Header(header));
                    for (RollingBuffer.Blob blob : blobs) {
                        writer.writeFramed(blob.deflated() ? inflate(blob.bytes()) : blob.bytes());
                    }
                    writer.write(new TraceEntry.End(header.endMillis(),
                            header.endReason() == null ? "" : header.endReason()));
                }
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
                result.complete(target);
            } catch (IOException | RuntimeException e) {
                deleteQuietly(temp);
                result.completeExceptionally(e);
            }
        });
        if (!queued) {
            result.completeExceptionally(new IOException("the trace store is closed"));
        }
        return result;
    }

    static byte[] inflate(byte[] deflated) throws IOException {
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(deflated);
            ByteArrayOutputStream out = new ByteArrayOutputStream(deflated.length * 4);
            byte[] buffer = new byte[64 * 1024];
            while (!inflater.finished()) {
                int read = inflater.inflate(buffer);
                if (read == 0 && (inflater.needsInput() || inflater.needsDictionary())) {
                    throw new IOException("A buffered segment is cut short");
                }
                out.write(buffer, 0, read);
            }
            return out.toByteArray();
        } catch (DataFormatException e) {
            throw new IOException("A buffered segment is corrupt", e);
        } finally {
            inflater.end();
        }
    }

    // ---------------------------------------------------------------- startup

    /**
     * Part files left by a crash: kept (labelled {@code crashed}) when they hold a trigger, deleted otherwise.
     * Call once at startup, before any recording starts.
     */
    public CompletableFuture<List<Path>> recover(long trimAfterMillis) {
        CompletableFuture<List<Path>> result = new CompletableFuture<>();
        submit(() -> {
            List<Path> kept = new ArrayList<>();
            for (Path part : list(tmp, "*" + TraceFormat.PART_EXTENSION)) {
                try {
                    Path recovered = recoverOne(part, trimAfterMillis);
                    if (recovered != null) {
                        kept.add(recovered);
                    }
                } catch (IOException | RuntimeException e) {
                    logger.warn("Could not recover the trace {}, deleting it: {}", part.getFileName(),
                            e.getMessage());
                    deleteQuietly(part);
                }
            }
            result.complete(kept);
        });
        return result;
    }

    private @Nullable Path recoverOne(Path part, long trimAfterMillis) throws IOException {
        TraceHeader header = null;
        TraceStats stats = null;
        try (TraceReader reader = TraceReader.open(part)) {
            TraceReader.RawEntry raw;
            while ((raw = reader.nextRaw()) != null) {
                if (header == null) {
                    if (raw.tag() != TraceFormat.HEADER) {
                        break;
                    }
                    TraceEntry.Header entry = (TraceEntry.Header) TraceEntry.decode(raw.tag(), raw.payload());
                    header = entry == null ? null : entry.header();
                    stats = header == null ? null : new TraceStats(header.nearMisses());
                    continue;
                }
                if (raw.tag() == TraceFormat.STEP
                        && TraceEntry.decode(raw.tag(), raw.payload()) instanceof TraceEntry.StepEntry step) {
                    stats.step(step.millis(), step.step() == me.raph.anticheat.server.Step.TICK);
                } else if (raw.tag() == TraceFormat.INPUT) {
                    stats.input();
                } else if (raw.tag() == TraceFormat.OUTCOME
                        && TraceEntry.decode(raw.tag(), raw.payload()) instanceof TraceEntry.OutcomeEntry entry) {
                    stats.outcome(entry.outcome());
                }
            }
        }
        String base = part.getFileName().toString();
        base = base.substring(0, base.length() - TraceFormat.PART_EXTENSION.length());
        if (header == null || stats == null) {
            deleteQuietly(part);
            appendSession(Instant.now() + " unknown " + base + " result=unreadable");
            return null;
        }
        String summary = summaryLine(header, Math.max(header.startMillis(), stats.lastStepMillis()), stats, "crash");
        if (stats.triggerCount() == 0) {
            deleteQuietly(part);
            appendSession(summary + " result=clean");
            return null;
        }
        long cutoff = stats.cutoff(trimAfterMillis);
        List<String> labels = new ArrayList<>(List.of(TraceHeader.LABEL_CRASHED));
        if (stats.lastStepMillis() > cutoff) {
            labels.add(TraceHeader.LABEL_TRIMMED);
        }
        long end = Math.min(stats.lastStepMillis(), cutoff);
        TraceHeader finished = header.finish(end, "crash", labels, stats.outcomes(), stats.triggers());
        Path target = inbox.resolve(base + TraceFormat.EXTENSION);
        copy(part, target, finished, cutoff);
        deleteQuietly(part);
        appendSession(summary + " result=kept file=" + target.getFileName());
        return target;
    }

    /**
     * A sessions.log line, without its result.
     */
    static String summaryLine(TraceHeader header, long endMillis, TraceStats stats, String endReason) {
        long seconds = Math.max(0L, endMillis - header.startMillis()) / 1000L;
        return Instant.ofEpochMilli(header.startMillis()) + " " + header.source() + " " + header.playerName()
                + " " + header.player() + " labels=" + String.join(",", header.labels())
                + " duration=" + (seconds / 60L) + "m" + (seconds % 60L) + "s"
                + " ticks=" + stats.ticks() + " inputs=" + stats.inputs()
                + " triggers=" + stats.triggerCount() + " end=" + endReason;
    }

    // ---------------------------------------------------------------- storage

    /**
     * Deletes kept traces older than {@code maxAgeDays}, then the oldest ones until the total fits
     * {@code maxTotalMegabytes}. 0 turns a limit off.
     */
    public void enforceCaps(int maxTotalMegabytes, int maxAgeDays) {
        submit(() -> {
            List<Stored> traces = new ArrayList<>();
            for (Path file : list(inbox, "*" + TraceFormat.EXTENSION)) {
                try {
                    traces.add(new Stored(file, Files.size(file), Files.getLastModifiedTime(file).toMillis()));
                } catch (IOException ignored) {
                    // Deleted meanwhile.
                }
            }
            traces.sort(Comparator.comparingLong(Stored::modified));
            long now = System.currentTimeMillis();
            long total = traces.stream().mapToLong(Stored::size).sum();
            long maxBytes = maxTotalMegabytes * 1024L * 1024L;
            for (Stored trace : traces) {
                boolean tooOld = maxAgeDays > 0 && now - trace.modified() > TimeUnit.DAYS.toMillis(maxAgeDays);
                boolean tooBig = maxTotalMegabytes > 0 && total > maxBytes;
                if (tooOld || tooBig) {
                    deleteQuietly(trace.file());
                    total -= trace.size();
                    logger.info("Deleted the kept trace {}: {}", trace.file().getFileName(),
                            tooOld ? "older than capture.storage.max-age-days" : "over capture.storage.max-total-mb");
                }
            }
        });
    }

    private record Stored(Path file, long size, long modified) {
    }

    /**
     * A kept trace, for listings.
     *
     * @param header {@code null} when it could not be read ({@code error} says why)
     */
    public record Listed(String name, long size, long modified, @Nullable TraceHeader header,
                         @Nullable String error) {
    }

    /**
     * The kept traces, newest first, with the header of the first {@code limit}, and the total count and size.
     */
    public CompletableFuture<Listing> list(int limit) {
        CompletableFuture<Listing> result = new CompletableFuture<>();
        boolean queued = submit(() -> {
            List<Stored> traces = new ArrayList<>();
            for (Path file : list(inbox, "*" + TraceFormat.EXTENSION)) {
                try {
                    traces.add(new Stored(file, Files.size(file), Files.getLastModifiedTime(file).toMillis()));
                } catch (IOException ignored) {
                    // Deleted meanwhile.
                }
            }
            traces.sort(Comparator.comparingLong(Stored::modified).reversed());
            long total = traces.stream().mapToLong(Stored::size).sum();
            List<Listed> listed = new ArrayList<>();
            for (Stored trace : traces.subList(0, Math.min(limit, traces.size()))) {
                TraceHeader header = null;
                String error = null;
                try {
                    header = TraceReader.readHeader(trace.file());
                } catch (IOException | RuntimeException e) {
                    error = e.getMessage();
                }
                listed.add(new Listed(trace.file().getFileName().toString(), trace.size(), trace.modified(), header,
                        error));
            }
            result.complete(new Listing(listed, traces.size(), total));
        });
        if (!queued) {
            result.complete(new Listing(List.of(), 0, 0L));
        }
        return result;
    }

    public record Listing(List<Listed> traces, int count, long totalBytes) {
    }

    /**
     * Deletes one kept trace by file name.
     *
     * @return false when there is no such trace
     */
    public CompletableFuture<Boolean> delete(String name) {
        CompletableFuture<Boolean> result = new CompletableFuture<>();
        if (!TRACE_NAME.matcher(name).matches()) {
            result.complete(false);
            return result;
        }
        boolean queued = submit(() -> {
            try {
                result.complete(Files.deleteIfExists(inbox.resolve(name)));
            } catch (IOException e) {
                result.complete(false);
            }
        });
        if (!queued) {
            result.complete(false);
        }
        return result;
    }

    // ---------------------------------------------------------------- plumbing

    /**
     * Writes what is queued, then stops the IO thread. Call after every recording ended.
     */
    public void close(long timeoutMillis) {
        submit(() -> {
            for (Path part : List.copyOf(writers.keySet())) {
                closeWriter(part);
            }
        });
        io.shutdown();
        try {
            if (!io.awaitTermination(timeoutMillis, TimeUnit.MILLISECONDS)) {
                logger.warn("Some traces were not written before shutdown; they are recovered at the next start");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private boolean submit(Runnable task) {
        try {
            io.execute(task);
            return true;
        } catch (RejectedExecutionException e) {
            return false;
        }
    }

    private void closeWriter(Path part) {
        TraceWriter writer = writers.remove(part);
        if (writer == null) {
            return;
        }
        try {
            writer.close();
        } catch (IOException e) {
            logger.warn("Could not close the trace {}: {}", part.getFileName(), e.getMessage());
        }
    }

    private void appendSession(String line) {
        try {
            Files.createDirectories(sessionsLog.getParent());
            if (Files.exists(sessionsLog) && Files.size(sessionsLog) > MAX_SESSIONS_LOG_BYTES) {
                Files.move(sessionsLog, sessionsLog.resolveSibling("sessions.log.1"),
                        StandardCopyOption.REPLACE_EXISTING);
            }
            Files.writeString(sessionsLog, line + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            logger.warn("Could not write to {}: {}", sessionsLog, e.getMessage());
        }
    }

    private List<Path> list(Path directory, String glob) {
        List<Path> files = new ArrayList<>();
        if (!Files.isDirectory(directory)) {
            return files;
        }
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(directory, glob)) {
            for (Path file : stream) {
                files.add(file);
            }
        } catch (IOException e) {
            logger.warn("Could not list {}: {}", directory, e.getMessage());
        }
        return files;
    }

    private static void deleteQuietly(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException ignored) {
            // Left for the next startup.
        }
    }
}
