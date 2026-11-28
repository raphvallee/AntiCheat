package me.raph.anticheat.violation;

import org.slf4j.Logger;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

final class ViolationLog {

    static final int MAX_QUEUED_LINES = 10_000;
    static final long MAX_FILE_BYTES = 10L * 1024L * 1024L;
    static final int KEPT_FILES = 3;

    private final Path file;
    private final Logger logger;
    private final long maxFileBytes;
    private final BlockingQueue<String> queue = new ArrayBlockingQueue<>(MAX_QUEUED_LINES);
    private final AtomicLong dropped = new AtomicLong();
    private final Thread thread;
    private volatile boolean running = true;

    private BufferedWriter writer;
    private long size;

    ViolationLog(Path file, Logger logger) {
        this(file, logger, MAX_FILE_BYTES);
    }

    ViolationLog(Path file, Logger logger, long maxFileBytes) {
        this.file = file;
        this.logger = logger;
        this.maxFileBytes = maxFileBytes;
        this.thread = new Thread(this::run, "AntiCheat-ViolationLog");
        this.thread.setDaemon(true);
        this.thread.start();
    }

    void append(String line) {
        if (!running) {
            return;
        }
        if (!queue.offer(line)) {
            dropped.incrementAndGet();
        }
    }

    void close(long timeoutMillis) {
        running = false;
        try {
            thread.join(timeoutMillis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        if (thread.isAlive()) {
            logger.warn("Some violation log lines were not written before shutdown");
        }
    }

    private void run() {
        try {
            while (running || !queue.isEmpty()) {
                String line = queue.poll(250, TimeUnit.MILLISECONDS);
                if (line == null) {
                    reportDropped();
                    continue;
                }
                write(line);
                while ((line = queue.poll()) != null) {
                    write(line);
                }
                flush();
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            reportDropped();
            closeWriter();
        }
    }

    private void write(String line) {
        try {
            if (writer == null) {
                open();
            }
            writer.write(line);
            size += line.getBytes(StandardCharsets.UTF_8).length;
            if (size >= maxFileBytes) {
                rotate();
            }
        } catch (IOException e) {
            logger.error("Could not write to {}", file, e);
            closeWriter();
        }
    }

    private void open() throws IOException {
        Files.createDirectories(file.getParent());
        writer = Files.newBufferedWriter(file, StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        size = Files.size(file);
    }

    private void rotate() throws IOException {
        closeWriter();
        for (int i = KEPT_FILES - 1; i >= 1; i--) {
            Path older = rotated(i);
            if (Files.exists(older)) {
                Files.move(older, rotated(i + 1), StandardCopyOption.REPLACE_EXISTING);
            }
        }
        Files.move(file, rotated(1), StandardCopyOption.REPLACE_EXISTING);
    }

    private Path rotated(int index) {
        return file.resolveSibling(file.getFileName() + "." + index);
    }

    private void flush() {
        if (writer == null) {
            return;
        }
        try {
            writer.flush();
        } catch (IOException e) {
            logger.error("Could not write to {}", file, e);
            closeWriter();
        }
    }

    private void closeWriter() {
        if (writer == null) {
            return;
        }
        try {
            writer.close();
        } catch (IOException e) {
            logger.error("Could not close {}", file, e);
        }
        writer = null;
    }

    private void reportDropped() {
        long count = dropped.getAndSet(0L);
        if (count > 0) {
            logger.warn("Dropped {} violation log lines: the log file could not keep up", count);
        }
    }
}
