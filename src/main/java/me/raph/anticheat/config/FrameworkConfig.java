package me.raph.anticheat.config;

/**
 * Settings of the framework itself (the {@code framework:} section of {@code config.yml}), as opposed to the
 * settings of single checks.
 *
 * @param clientWorld               keep a copy of the chunks sent to each player, so checks read the blocks the
 *                                  client sees. Costs memory (roughly what the client itself holds); when off,
 *                                  block reads fall back to the server world
 * @param setbacks                  whether checks may teleport players back ({@code Check#setback})
 * @param maxPacketsPerSecond       packets a client may send per second before it is kicked, 0 for no limit
 * @param packetLimitKickMessage    kick message of the packet limit
 * @param transactionTimeoutSeconds seconds a client may leave a transaction unanswered before it is kicked,
 *                                  0 to never kick
 * @param timeoutKickMessage        kick message of the transaction timeout
 * @param grim                      the optional Grim bridge
 */
public record FrameworkConfig(
        boolean clientWorld,
        boolean setbacks,
        int maxPacketsPerSecond,
        String packetLimitKickMessage,
        int transactionTimeoutSeconds,
        String timeoutKickMessage,
        GrimConfig grim
) {

    public static final FrameworkConfig DEFAULT = new FrameworkConfig(true, true, 1000,
            "You are sending too many packets", 60, "Timed out", GrimConfig.DEFAULT);
}
