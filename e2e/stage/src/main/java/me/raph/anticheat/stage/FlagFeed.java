package me.raph.anticheat.stage;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.api.OutcomeEvent;
import me.raph.anticheat.server.Outcome;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;

import java.time.Duration;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Shows testers, at once, everything the anticheat held against them, with a Bookmark button that notes the flag
 * as worth a look in the trace (docs/false-positive-testing.md, section 4.3).
 */
final class FlagFeed implements Listener {

    /**
     * At most one message per check this often; the ones in between are counted.
     */
    static final long MESSAGE_INTERVAL_MS = 1500L;

    private final Stage stage;
    private final Map<String, Long> lastMessage = new HashMap<>();
    private final Map<String, Integer> skipped = new HashMap<>();

    FlagFeed(Stage stage) {
        this.stage = stage;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOutcome(OutcomeEvent event) {
        Outcome outcome = event.outcome();
        if (outcome.kind() == Outcome.Kind.SUPPRESSED) {
            return;
        }
        Player player = event.getPlayer();
        Tester tester = stage.tester(player);
        if (tester == null) {
            return;
        }
        Tester.Flag flag = new Tester.Flag(outcome.millis(), outcome.kind().name(), outcome.checkId(),
                outcome.value(), tester.where());
        tester.flags.add(flag);
        tester.boardDirty = true;

        String key = player.getUniqueId() + "/" + outcome.summaryKey();
        long now = System.currentTimeMillis();
        Long last = lastMessage.get(key);
        if (last != null && now - last < MESSAGE_INTERVAL_MS) {
            skipped.merge(key, 1, Integer::sum);
            return;
        }
        lastMessage.put(key, now);
        int more = skipped.getOrDefault(key, 0);
        skipped.remove(key);
        player.sendMessage(message(player, tester, flag, outcome, more));
        if (outcome.kind() != Outcome.Kind.NEAR_MISS) {
            player.playSound(Sound.sound(Key.key("minecraft:block.note_block.bass"), Sound.Source.MASTER, 0.7f,
                    0.8f));
        }
    }

    private Component message(Player player, Tester tester, Tester.Flag flag, Outcome outcome, int more) {
        boolean near = outcome.kind() == Outcome.Kind.NEAR_MISS;
        NamedTextColor color = near ? NamedTextColor.GOLD : NamedTextColor.RED;
        String what = switch (outcome.kind()) {
            case FLAG -> String.format(Locale.ROOT, "Flag %s (vl %.2f)", outcome.checkId(), outcome.value());
            case NEAR_MISS -> "Near miss " + outcome.checkId();
            case SETBACK -> "Setback " + outcome.detail();
            case CHECK_FAILURE -> "Check failure " + outcome.checkId();
            case KICK -> "Kick " + outcome.detail();
            case SUPPRESSED -> "Suppressed " + outcome.checkId();
        };
        Component bookmark = Component.text("[Bookmark]", NamedTextColor.AQUA)
                .hoverEvent(HoverEvent.showText(Component.text("Mark this as worth a look in the trace")))
                .clickEvent(ClickEvent.callback(audience -> {
                    if (flag.bookmarked) {
                        return;
                    }
                    flag.bookmarked = true;
                    stage.note(player, AntiCheatApi.NOTE_BOOKMARK, flag.kind + " " + flag.check + " at "
                            + flag.where);
                    player.sendMessage(Component.text("[PG] Bookmarked. Add what you were doing with /pg note.",
                            NamedTextColor.AQUA));
                }, ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMinutes(30)).build()));
        Component note = Component.text("[Note]", NamedTextColor.GRAY)
                .hoverEvent(HoverEvent.showText(Component.text("Describe what you were doing")))
                .clickEvent(ClickEvent.suggestCommand("/pg note "));
        Component line = Component.text("[PG] ", NamedTextColor.DARK_RED)
                .append(Component.text(what, color))
                .append(Component.text(" at " + flag.where, NamedTextColor.GRAY));
        if (more > 0) {
            line = line.append(Component.text(" (+" + more + " more)", NamedTextColor.DARK_GRAY));
        }
        if (!tester.recorded) {
            line = line.append(Component.text(" not recorded", NamedTextColor.DARK_GRAY));
        }
        return line.append(Component.space()).append(bookmark).append(Component.space()).append(note);
    }

    void forget(Player player) {
        String prefix = player.getUniqueId() + "/";
        lastMessage.keySet().removeIf(key -> key.startsWith(prefix));
        skipped.keySet().removeIf(key -> key.startsWith(prefix));
    }
}
