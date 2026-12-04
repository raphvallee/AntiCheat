package me.raph.anticheat.proxy;

import java.io.IOException;
import java.io.PrintStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.SplittableRandom;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The latency proxy (docs/false-positive-testing.md, section 4.4): a TCP proxy on 127.0.0.1 that forwards every
 * connection to one upstream server and delays each direction by a {@link NetworkProfile}. Plain Java, no Minecraft
 * classes: it moves bytes, it never parses them.
 *
 * <p>Lifecycle, so an unattended run ends on its own:
 * <ul>
 *     <li>with an idle timeout, the proxy exits once at least one connection reached the upstream server, none is
 *     open any more, and no new one arrived for that long (the Line: the agent quits when the run is over);</li>
 *     <li>with a startup timeout, it exits with an error when no connection reached the upstream server in that time
 *     (the server never came up, or the agent never connected). A connection the upstream refused (the agent retrying
 *     while the server starts) keeps the proxy waiting but does not count as one;</li>
 *     <li>with neither (the default), it runs until stopped, for testers.</li>
 * </ul>
 *
 * <p>Randomness comes from one seed, printed at start: connection n (in accept order) gets the n-th split of the
 * seeded generator, and each of its directions a split of that. The same seed gives the same jitter and spike
 * sequences; how TCP cuts the stream into chunks still varies from run to run.
 */
public final class LatencyProxy implements AutoCloseable {

    /**
     * Why {@link #awaitEnd()} returned.
     */
    public enum End {
        /** The run is over: connections came and went, then nothing for the idle timeout. */
        IDLE,
        /** No connection reached the upstream server within the startup timeout. */
        NEVER_CONNECTED,
        /** {@link #close()} was called. */
        CLOSED
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final int CONNECT_TIMEOUT_MILLIS = 5_000;
    private static final long POLL_MILLIS = 100;

    private final ProxyOptions options;
    private final SplittableRandom random;
    private final AtomicInteger ids = new AtomicInteger();
    private final Object lock = new Object();
    private ServerSocket server;
    private long startedNanos;
    // Guarded by lock.
    private int open;
    private boolean everBridged;
    private long lastChangeNanos;
    private boolean closed;

    public LatencyProxy(ProxyOptions options) {
        this.options = options;
        this.random = new SplittableRandom(options.seed());
    }

    public static void main(String[] args) {
        ProxyOptions options;
        try {
            options = ProxyOptions.parse(args, ThreadLocalRandom.current().nextLong());
        } catch (IllegalArgumentException e) {
            System.err.println("[proxy] " + e.getMessage());
            System.err.println(ProxyOptions.USAGE);
            System.exit(2);
            return;
        }
        if (options == null) {
            System.out.println(ProxyOptions.USAGE);
            return;
        }
        try (LatencyProxy proxy = new LatencyProxy(options)) {
            proxy.start();
            End end = proxy.awaitEnd();
            if (end == End.NEVER_CONNECTED) {
                log("no connection reached %s within %d s, exiting", options.upstreamText(),
                        options.startupTimeout().toSeconds());
                System.exit(1);
            }
            log("idle for %d s after the last connection, exiting", options.idleTimeout().toSeconds());
        } catch (IOException e) {
            System.err.println("[proxy] " + e.getMessage());
            System.exit(1);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Binds the listening port on 127.0.0.1 and starts accepting connections.
     */
    public void start() throws IOException {
        server = new ServerSocket();
        server.setReuseAddress(true);
        server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), options.listenPort()));
        startedNanos = System.nanoTime();
        synchronized (lock) {
            lastChangeNanos = startedNanos;
        }
        log("profile %s, seed %d, listening on 127.0.0.1:%d, upstream %s", options.profile(), options.seed(), port(),
                options.upstreamText());
        String idle = options.idleTimeout().isZero() ? "never" : options.idleTimeout().toSeconds() + " s idle";
        String startup = options.startupTimeout().isZero() ? "never"
                : options.startupTimeout().toSeconds() + " s without a connection";
        log("exits after: %s; gives up after: %s", idle, startup);
        Thread.ofVirtual().name("proxy-accept").start(this::accept);
    }

    /**
     * The port the proxy listens on (useful with port 0).
     */
    public int port() {
        return server.getLocalPort();
    }

    /**
     * Blocks until the lifecycle says the proxy is done (see the class comment), or it is closed.
     */
    public End awaitEnd() throws InterruptedException {
        while (true) {
            synchronized (lock) {
                if (closed) {
                    return End.CLOSED;
                }
                long now = System.nanoTime();
                Duration idle = options.idleTimeout();
                if (!idle.isZero() && everBridged && open == 0 && now - lastChangeNanos >= idle.toNanos()) {
                    return End.IDLE;
                }
                Duration startup = options.startupTimeout();
                if (!startup.isZero() && !everBridged && now - startedNanos >= startup.toNanos()) {
                    return End.NEVER_CONNECTED;
                }
            }
            Thread.sleep(POLL_MILLIS);
        }
    }

    @Override
    public void close() {
        synchronized (lock) {
            closed = true;
        }
        if (server != null) {
            try {
                server.close();
            } catch (IOException ignored) {
                // Closing anyway.
            }
        }
    }

    private void accept() {
        while (!server.isClosed()) {
            Socket client;
            try {
                client = server.accept();
            } catch (IOException e) {
                if (!server.isClosed()) {
                    log("accept failed: %s", e.getMessage());
                }
                continue;
            }
            int id = ids.incrementAndGet();
            SplittableRandom connectionRandom;
            synchronized (lock) {
                open++;
                lastChangeNanos = System.nanoTime();
                connectionRandom = random.split();
            }
            Thread.ofVirtual().name("proxy-" + id + "-connect").start(() -> bridge(id, client, connectionRandom));
        }
    }

    private void bridge(int id, Socket client, SplittableRandom connectionRandom) {
        Socket upstream = new Socket();
        try {
            client.setTcpNoDelay(true);
            upstream.setTcpNoDelay(true);
            upstream.connect(options.upstream(), CONNECT_TIMEOUT_MILLIS);
        } catch (IOException e) {
            log("#%d from %s: upstream %s unreachable (%s), closing", id, client.getRemoteSocketAddress(),
                    options.upstreamText(), e.getMessage());
            Connection.closeQuietly(client);
            Connection.closeQuietly(upstream);
            closed();
            return;
        }
        synchronized (lock) {
            everBridged = true;
        }
        log("#%d open: %s to %s", id, client.getRemoteSocketAddress(), options.upstreamText());
        try {
            new Connection(id, client, upstream, options.profile(), connectionRandom, this::closed).start();
        } catch (IOException e) {
            log("#%d failed: %s", id, e.getMessage());
            Connection.closeQuietly(client);
            Connection.closeQuietly(upstream);
            closed();
        }
    }

    private void closed() {
        synchronized (lock) {
            open--;
            lastChangeNanos = System.nanoTime();
        }
    }

    static void log(String format, Object... args) {
        PrintStream out = System.out;
        out.println("[proxy " + LocalTime.now().format(TIME) + "] " + String.format(format, args));
    }
}
