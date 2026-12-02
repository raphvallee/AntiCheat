package me.raph.anticheat.network;

/**
 * An input that comes from another plugin instead of the network, queued in the player's {@link PacketInbox} so the
 * main thread processes it in order with the packets around it.
 *
 * <p>Other plugins call their listeners on Netty threads, where nothing but the inbox may be touched: a bridge
 * copies what it needs into one of these records and offers it to the inbox, like the capture listener does for
 * packets. Pure data on purpose, no type of the other plugin, so nothing outside the bridge depends on it.
 */
public sealed interface IntegrationInput extends PacketInput {

    /**
     * A movement simulation (prediction engine) finished one movement tick of the player.
     *
     * @param source name of the plugin that simulated it, for example {@code "Grim"}
     * @param offset distance in blocks between the movement the client sent and the closest movement the engine
     *               found possible. 0 for a movement it fully explains
     */
    record Prediction(String source, double offset) implements IntegrationInput {
    }

    /**
     * Another anticheat flagged the player.
     *
     * @param source    name of the plugin that flagged, for example {@code "Grim"}
     * @param checkName name of its check
     * @param vl        its violation level for that check after this flag
     * @param verbose   its details, possibly empty
     */
    record ExternalFlag(String source, String checkName, double vl, String verbose) implements IntegrationInput {
    }
}
