package me.raph.anticheat.proxy;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

/**
 * End to end through real sockets on ephemeral ports: an echo server behind the proxy.
 */
@Timeout(60)
class LatencyProxyTest {

    private final List<AutoCloseable> resources = new ArrayList<>();

    @AfterEach
    void closeAll() throws Exception {
        for (AutoCloseable resource : resources.reversed()) {
            resource.close();
        }
    }

    @Test
    void addsTheRoundTripAndKeepsTheBytes() throws Exception {
        NetworkProfile profile = new NetworkProfile("test", 40, 0, 0, 0, 0);
        LatencyProxy proxy = proxy(profile, echoServer(), Duration.ZERO, Duration.ZERO);
        try (Socket socket = connect(proxy)) {
            OutputStream out = socket.getOutputStream();
            InputStream in = socket.getInputStream();
            // Warm up, then measure the best of a few round trips (scheduling noise only adds).
            roundTrip(out, in);
            long best = Long.MAX_VALUE;
            for (int i = 0; i < 5; i++) {
                best = Math.min(best, roundTrip(out, in));
            }
            long millis = TimeUnit.NANOSECONDS.toMillis(best);
            assertTrue(millis >= 78 && millis < 200, "round trip " + millis + " ms, expected about 80");
        }
    }

    @Test
    void manyBytesThroughJitterArriveIntactAndInOrder() throws Exception {
        LatencyProxy proxy = proxy(NetworkProfile.AVERAGE, echoServer(), Duration.ZERO, Duration.ZERO);
        byte[] data = new byte[4 * 1024 * 1024];
        new Random(1).nextBytes(data);
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<byte[]>> results = new ArrayList<>();
            for (int c = 0; c < 3; c++) {
                results.add(pool.submit(() -> {
                    try (Socket socket = connect(proxy)) {
                        Future<?> writer = pool.submit(() -> {
                            OutputStream out = socket.getOutputStream();
                            for (int i = 0; i < data.length; i += 1500) {
                                out.write(data, i, Math.min(1500, data.length - i));
                            }
                            return null;
                        });
                        byte[] back = new DataInputStream(socket.getInputStream()).readNBytes(data.length);
                        writer.get();
                        return back;
                    }
                }));
            }
            for (Future<byte[]> result : results) {
                assertArrayEquals(data, result.get());
            }
        }
    }

    @Test
    void closingOneSideClosesTheOther() throws Exception {
        ServerSocket upstream = listen();
        LatencyProxy proxy = proxy(NetworkProfile.LAN, upstream, Duration.ZERO, Duration.ZERO);
        Socket client = connect(proxy);
        try (Socket server = upstream.accept()) {
            client.getOutputStream().write(7);
            client.close();
            InputStream in = server.getInputStream();
            assertEquals(7, in.read());
            assertEquals(-1, in.read());
        }
        try (Socket other = connect(proxy)) {
            Socket server = upstream.accept();
            server.getOutputStream().write(8);
            server.close();
            InputStream in = other.getInputStream();
            assertEquals(8, in.read());
            assertEquals(-1, in.read());
        }
    }

    @Test
    void exitsWhenIdleAfterTheLastConnection() throws Exception {
        ServerSocket echo = echoServer();
        LatencyProxy proxy = proxy(NetworkProfile.LAN, echo, Duration.ofSeconds(1), Duration.ZERO);
        try (Socket socket = connect(proxy)) {
            roundTrip(socket.getOutputStream(), socket.getInputStream());
        }
        long start = System.nanoTime();
        assertEquals(LatencyProxy.End.IDLE, proxy.awaitEnd());
        long waited = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start);
        assertTrue(waited >= 800 && waited < 5_000, "exited after " + waited + " ms");
    }

    @Test
    void refusedConnectionsDoNotCountAndTheStartupTimeoutEndsIt() throws Exception {
        // A port nobody listens on: bind one, then close it.
        ServerSocket gone = listen();
        int port = gone.getLocalPort();
        gone.close();
        ProxyOptions options = new ProxyOptions(NetworkProfile.LAN, 0,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), port), 1, Duration.ofMillis(100),
                Duration.ofSeconds(2));
        LatencyProxy proxy = new LatencyProxy(options);
        resources.add(proxy);
        proxy.start();
        try (Socket socket = connect(proxy)) {
            assertEquals(-1, socket.getInputStream().read(), "the proxy closes a connection it cannot forward");
        }
        assertEquals(LatencyProxy.End.NEVER_CONNECTED, proxy.awaitEnd());
    }

    private static long roundTrip(OutputStream out, InputStream in) throws IOException {
        long start = System.nanoTime();
        out.write(42);
        assertEquals(42, in.read());
        return System.nanoTime() - start;
    }

    private LatencyProxy proxy(NetworkProfile profile, ServerSocket upstream, Duration idle, Duration startup)
            throws IOException {
        ProxyOptions options = new ProxyOptions(profile, 0,
                new InetSocketAddress(InetAddress.getLoopbackAddress(), upstream.getLocalPort()), 1, idle, startup);
        LatencyProxy proxy = new LatencyProxy(options);
        resources.add(proxy);
        proxy.start();
        return proxy;
    }

    private static Socket connect(LatencyProxy proxy) throws IOException {
        Socket socket = new Socket(InetAddress.getLoopbackAddress(), proxy.port());
        socket.setTcpNoDelay(true);
        return socket;
    }

    private ServerSocket listen() throws IOException {
        ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        resources.add(server);
        return server;
    }

    private ServerSocket echoServer() throws IOException {
        ServerSocket server = listen();
        Thread.ofVirtual().start(() -> {
            while (!server.isClosed()) {
                try {
                    Socket socket = server.accept();
                    socket.setTcpNoDelay(true);
                    Thread.ofVirtual().start(() -> {
                        try (socket) {
                            socket.getInputStream().transferTo(socket.getOutputStream());
                        } catch (IOException ignored) {
                            // The test is over.
                        }
                    });
                } catch (IOException ignored) {
                    // Closed.
                }
            }
        });
        return server;
    }
}
