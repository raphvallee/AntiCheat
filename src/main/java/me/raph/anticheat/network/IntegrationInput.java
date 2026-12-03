package me.raph.anticheat.network;

import me.raph.anticheat.update.PredictionUpdate;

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
     * A movement simulation (prediction engine) finished one move of the player.
     *
     * @param update everything the simulation found, already copied out of the other plugin
     */
    record Prediction(PredictionUpdate update) implements IntegrationInput {
    }
}
