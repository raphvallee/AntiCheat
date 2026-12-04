package me.raph.anticheat.capture;

import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.PacketInput;

/**
 * Blanks out what a player typed before it is recorded: chat, command arguments (auth plugins take passwords there:
 * {@code /login}, {@code /register}), tab completion text, book titles and anvil names. The packet, its timing and
 * the text length stay, so checks that look at lengths replay the same.
 */
public final class Redaction {

    private static final char MASK = '*';

    private Redaction() {
    }

    public static PacketInput apply(PacketInput input) {
        return switch (input) {
            case ClientPacket.Chat chat -> new ClientPacket.Chat(mask(chat.message()));
            case ClientPacket.Command command -> new ClientPacket.Command(keepFirstWord(command.command()));
            case ClientPacket.TabComplete tab -> new ClientPacket.TabComplete(tab.transactionId(),
                    keepFirstWord(tab.text()));
            case ClientPacket.NameItem name -> new ClientPacket.NameItem(mask(name.name()));
            case ClientPacket.EditBook book -> book.title() == null ? book
                    : new ClientPacket.EditBook(book.slot(), book.pages(), book.longestPage(), mask(book.title()));
            default -> input;
        };
    }

    /**
     * The command name stays (what was run matters for exemptions), its arguments are masked.
     */
    static String keepFirstWord(String text) {
        int space = text.indexOf(' ');
        if (space < 0) {
            return text;
        }
        return text.substring(0, space + 1) + mask(text.substring(space + 1));
    }

    static String mask(String text) {
        return String.valueOf(MASK).repeat(text.length());
    }
}
