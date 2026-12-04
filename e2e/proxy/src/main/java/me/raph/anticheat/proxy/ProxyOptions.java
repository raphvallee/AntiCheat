package me.raph.anticheat.proxy;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.stream.Collectors;

/**
 * The proxy's command line. Defaults suit a tester in front of the Proving Ground: listen on 25568, forward to
 * 127.0.0.1:25566, run until stopped.
 */
public record ProxyOptions(NetworkProfile profile, int listenPort, InetSocketAddress upstream, long seed,
                           Duration idleTimeout, Duration startupTimeout) {

    /**
     * The port of the user's own server, never used by the test tools.
     */
    public static final int RESERVED_PORT = 25565;

    public static final String USAGE = """
            Usage: proxy [options]
              --profile NAME            network profile: %s (default average)
              --listen PORT             port to listen on, on 127.0.0.1 (default 25568, never 25565)
              --upstream HOST:PORT      server to forward to (default 127.0.0.1:25566, the Proving Ground)
              --seed N                  seed for jitter and spikes (default random, always printed)
              --idle-timeout SECONDS    exit once connections came and went and none arrived for that long
                                        (default 0: never)
              --startup-timeout SECONDS exit with an error when no connection reached the upstream server in that
                                        time (default 0: never)
              --help                    this text
            """.formatted(NetworkProfile.ALL.stream().map(NetworkProfile::name).collect(Collectors.joining(", ")));

    public ProxyOptions {
        if (listenPort < 0 || listenPort > 65535) {
            throw new IllegalArgumentException("Invalid listen port " + listenPort);
        }
        if (listenPort == RESERVED_PORT) {
            throw new IllegalArgumentException("Port " + RESERVED_PORT + " is reserved for your own server");
        }
        if (idleTimeout.isNegative() || startupTimeout.isNegative()) {
            throw new IllegalArgumentException("Timeouts cannot be negative");
        }
    }

    /**
     * The upstream server as HOST:PORT, for the log.
     */
    public String upstreamText() {
        return upstream.getHostString() + ":" + upstream.getPort();
    }

    /**
     * Parses the command line; {@code null} when it asks for help.
     *
     * @param randomSeed the seed to use when the command line has none
     */
    public static ProxyOptions parse(String[] args, long randomSeed) {
        NetworkProfile profile = NetworkProfile.AVERAGE;
        int listen = 25568;
        InetSocketAddress upstream = new InetSocketAddress("127.0.0.1", 25566);
        long seed = randomSeed;
        Duration idle = Duration.ZERO;
        Duration startup = Duration.ZERO;
        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            if (arg.equals("--help") || arg.equals("-h")) {
                return null;
            }
            if (i + 1 >= args.length) {
                throw new IllegalArgumentException("Missing value after " + arg);
            }
            String value = args[++i];
            switch (arg) {
                case "--profile" -> profile = NetworkProfile.byName(value).orElseThrow(
                        () -> new IllegalArgumentException("Unknown profile " + value));
                case "--listen" -> listen = integer(arg, value);
                case "--upstream" -> upstream = address(value);
                case "--seed" -> seed = number(arg, value);
                case "--idle-timeout" -> idle = Duration.ofSeconds(number(arg, value));
                case "--startup-timeout" -> startup = Duration.ofSeconds(number(arg, value));
                default -> throw new IllegalArgumentException("Unknown option " + arg);
            }
        }
        return new ProxyOptions(profile, listen, upstream, seed, idle, startup);
    }

    private static InetSocketAddress address(String value) {
        int colon = value.lastIndexOf(':');
        if (colon <= 0) {
            throw new IllegalArgumentException("Expected HOST:PORT, got " + value);
        }
        return new InetSocketAddress(value.substring(0, colon), integer("--upstream", value.substring(colon + 1)));
    }

    private static int integer(String option, String value) {
        long number = number(option, value);
        if (number < 0 || number > 65535) {
            throw new IllegalArgumentException("Invalid port for " + option + ": " + value);
        }
        return (int) number;
    }

    private static long number(String option, String value) {
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Expected a number for " + option + ", got " + value);
        }
    }
}
