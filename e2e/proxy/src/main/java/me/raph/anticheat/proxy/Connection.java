package me.raph.anticheat.proxy;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Socket;
import java.util.Arrays;
import java.util.SplittableRandom;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;

/**
 * One proxied connection: a client socket, an upstream socket and two pumps, one per direction. Closing either side
 * (or an error on either) closes both, once the bytes already read in that direction were delivered.
 */
final class Connection {

    private static final int BUFFER = 64 * 1024;

    private final int id;
    private final Socket client;
    private final Socket upstream;
    private final Runnable onClose;
    private final AtomicBoolean closed = new AtomicBoolean();
    private final long openedNanos = System.nanoTime();
    private final Pump up;
    private final Pump down;

    Connection(int id, Socket client, Socket upstream, NetworkProfile profile, SplittableRandom random,
               Runnable onClose) throws IOException {
        this.id = id;
        this.client = client;
        this.upstream = upstream;
        this.onClose = onClose;
        long now = System.nanoTime();
        this.up = new Pump("up", client.getInputStream(), upstream.getOutputStream(),
                new DeliveryScheduler(profile, random.split(), now));
        this.down = new Pump("down", upstream.getInputStream(), client.getOutputStream(),
                new DeliveryScheduler(profile, random.split(), now));
    }

    void start() {
        up.start();
        down.start();
    }

    void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        closeQuietly(client);
        closeQuietly(upstream);
        up.stop();
        down.stop();
        double seconds = (System.nanoTime() - openedNanos) / 1e9;
        LatencyProxy.log("#%d closed after %.1f s (client to server %s, server to client %s)", id, seconds,
                size(up.bytes.get()), size(down.bytes.get()));
        onClose.run();
    }

    static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // Closing anyway.
        }
    }

    private static String size(long bytes) {
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return String.format("%.1f KiB", bytes / 1024.0);
        }
        return String.format("%.1f MiB", bytes / (1024.0 * 1024.0));
    }

    /**
     * A chunk read at some time, to write at {@code deliverAt}; {@code data == null} is the end of the stream.
     */
    private record Chunk(long deliverAt, byte[] data) {
    }

    /**
     * One direction: a reader stamps each chunk with its delivery time as it arrives, a writer delivers the chunks in
     * order, each at its time. Delivery times never decrease (see {@link DeliveryScheduler}), so a queue keeps them
     * in order.
     */
    private final class Pump {

        private final String name;
        private final InputStream in;
        private final OutputStream out;
        private final DeliveryScheduler scheduler;
        private final LinkedBlockingQueue<Chunk> queue = new LinkedBlockingQueue<>();
        private final AtomicLong bytes = new AtomicLong();
        private Thread reader;
        private Thread writer;

        Pump(String name, InputStream in, OutputStream out, DeliveryScheduler scheduler) {
            this.name = name;
            this.in = in;
            this.out = out;
            this.scheduler = scheduler;
        }

        void start() {
            reader = Thread.ofVirtual().name("proxy-" + id + "-" + name + "-read").start(this::read);
            writer = Thread.ofVirtual().name("proxy-" + id + "-" + name + "-write").start(this::write);
        }

        void stop() {
            if (reader != null) {
                reader.interrupt();
            }
            if (writer != null) {
                writer.interrupt();
            }
        }

        private void read() {
            byte[] buffer = new byte[BUFFER];
            try {
                while (true) {
                    int read = in.read(buffer);
                    long now = System.nanoTime();
                    if (read < 0) {
                        queue.add(new Chunk(scheduler.delivery(now), null));
                        return;
                    }
                    if (read > 0) {
                        queue.add(new Chunk(scheduler.delivery(now), Arrays.copyOf(buffer, read)));
                    }
                }
            } catch (IOException e) {
                // A reset or our own close: nothing more to deliver.
                close();
            }
        }

        private void write() {
            try {
                while (!closed.get()) {
                    Chunk chunk = queue.take();
                    long wait;
                    while ((wait = chunk.deliverAt - System.nanoTime()) > 0) {
                        LockSupport.parkNanos(wait);
                        if (Thread.interrupted()) {
                            return;
                        }
                    }
                    if (chunk.data == null) {
                        break;
                    }
                    out.write(chunk.data);
                    bytes.addAndGet(chunk.data.length);
                }
            } catch (InterruptedException | IOException e) {
                // Closed while waiting, or the other side went away.
            } finally {
                close();
            }
        }
    }
}
