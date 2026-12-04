package me.raph.anticheat.stage;

import io.papermc.paper.scoreboard.numbers.NumberFormat;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.entity.Player;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The sidebar: the checklist of the zone a tester stands in (coverage of every zone at the hub), and the flags so
 * far. Redrawn when something changed. Main thread.
 */
public final class Checklist {

    private final Stage stage;
    private final Map<UUID, Scoreboard> boards = new HashMap<>();

    Checklist(Stage stage) {
        this.stage = stage;
    }

    void show(Player player, Tester tester) {
        Scoreboard board = boards.computeIfAbsent(player.getUniqueId(), id -> {
            Scoreboard created = player.getServer().getScoreboardManager().getNewScoreboard();
            player.setScoreboard(created);
            return created;
        });
        Objective old = board.getObjective("pg");
        if (old != null) {
            old.unregister();
        }
        Zone zone = tester.zone;
        Component title = Component.text(zone == null || zone == stage.hub() ? "Proving Ground" : zone.name(),
                NamedTextColor.GOLD, TextDecoration.BOLD);
        Objective objective = board.registerNewObjective("pg", Criteria.DUMMY, title);
        objective.numberFormat(NumberFormat.blank());
        objective.setDisplaySlot(DisplaySlot.SIDEBAR);

        List<Component> lines = new ArrayList<>();
        if (zone == null || zone == stage.hub()) {
            int done = 0;
            int total = 0;
            for (Zone each : stage.zones()) {
                if (each.tasks().isEmpty()) {
                    continue;
                }
                int zoneDone = 0;
                for (Task task : each.tasks()) {
                    if (tester.isDone(each, task)) {
                        zoneDone++;
                    }
                }
                done += zoneDone;
                total += each.tasks().size();
                lines.add(Component.text(each.name() + " ", zoneDone == each.tasks().size() ? NamedTextColor.GREEN
                        : NamedTextColor.GRAY).append(Component.text(zoneDone + "/" + each.tasks().size(),
                        NamedTextColor.WHITE)));
            }
            lines.add(Component.empty());
            lines.add(Component.text("Coverage " + done + "/" + total, NamedTextColor.YELLOW));
        } else {
            for (Task task : zone.tasks()) {
                boolean done = tester.isDone(zone, task);
                Component line = Component.text(done ? "\u2714 " : "\u2022 ", done ? NamedTextColor.GREEN
                        : NamedTextColor.DARK_GRAY).append(Component.text(task.text(), done ? NamedTextColor.GREEN
                        : NamedTextColor.GRAY));
                if (!done && task.goal() > 1) {
                    line = line.append(Component.text(" " + tester.count(zone, task) + "/" + task.goal(),
                            NamedTextColor.WHITE));
                }
                lines.add(line);
            }
        }
        lines.add(Component.empty());
        lines.add(Component.text("Flags: " + tester.flags.size(), tester.flags.isEmpty() ? NamedTextColor.GRAY
                : NamedTextColor.RED));
        if (!tester.recorded) {
            lines.add(Component.text("Not recorded", NamedTextColor.DARK_RED));
        }

        int score = lines.size();
        for (int i = 0; i < lines.size() && i < 15; i++) {
            Score entry = objective.getScore("line" + i);
            entry.setScore(score - i);
            entry.customName(lines.get(i));
        }
        tester.boardDirty = false;
    }

    void forget(Player player) {
        boards.remove(player.getUniqueId());
        player.setScoreboard(player.getServer().getScoreboardManager().getMainScoreboard());
    }
}
