package me.raph.anticheat.stage;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import me.raph.anticheat.api.AntiCheatApi;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /pg}, for testers:
 * <pre>
 * /pg summary          flags so far (where, bookmarked) and checklist coverage per zone
 * /pg note &lt;text&gt;      a note in the trace at this point
 * /pg tag &lt;key=value&gt;  a condition in the trace (net=poor, fps=30)
 * /pg reset            rebuild the zone you stand in and refill its kit
 * /pg kit              refill the kit of the zone you stand in
 * /pg zone &lt;id&gt;        go to a zone
 * /pg hub              back to the hub
 * /pg rebuild          rebuild the whole map (stage.admin)
 * </pre>
 */
final class PgCommand {

    static final long RESET_COOLDOWN_MS = 10_000L;

    private final Stage stage;

    PgCommand(Stage stage) {
        this.stage = stage;
    }

    LiteralCommandNode<CommandSourceStack> build() {
        return Commands.literal("pg")
                .requires(source -> source.getSender().hasPermission("stage.use"))
                .executes(ctx -> summary(ctx.getSource().getSender()))
                .then(Commands.literal("summary").executes(ctx -> summary(ctx.getSource().getSender())))
                .then(Commands.literal("note")
                              .then(Commands.argument("text", StringArgumentType.greedyString())
                                            .executes(ctx -> note(ctx.getSource().getSender(),
                                                    AntiCheatApi.NOTE_TEXT, StringArgumentType.getString(ctx,
                                                            "text")))))
                .then(Commands.literal("tag")
                              .then(Commands.argument("condition", StringArgumentType.greedyString())
                                            .executes(ctx -> note(ctx.getSource().getSender(),
                                                    AntiCheatApi.NOTE_TAG, StringArgumentType.getString(ctx,
                                                            "condition")))))
                .then(Commands.literal("reset").executes(ctx -> reset(ctx.getSource().getSender())))
                .then(Commands.literal("kit").executes(ctx -> kit(ctx.getSource().getSender())))
                .then(Commands.literal("hub").executes(ctx -> hub(ctx.getSource().getSender())))
                .then(Commands.literal("zone")
                              .then(Commands.argument("zone", StringArgumentType.word())
                                            .suggests((ctx, builder) -> {
                                                for (Zone zone : stage.zones()) {
                                                    if (zone.id().startsWith(builder.getRemainingLowerCase())) {
                                                        builder.suggest(zone.id());
                                                    }
                                                }
                                                return builder.buildFuture();
                                            })
                                            .executes(ctx -> zone(ctx.getSource().getSender(),
                                                    StringArgumentType.getString(ctx, "zone")))))
                .then(Commands.literal("rebuild")
                              .requires(source -> source.getSender().hasPermission("stage.admin"))
                              .executes(ctx -> rebuild(ctx.getSource().getSender())))
                .build();
    }

    private static Player player(CommandSender sender) {
        return sender instanceof Player player ? player : null;
    }

    private int summary(CommandSender sender) {
        Player player = player(sender);
        Tester tester = player == null ? null : stage.tester(player);
        if (tester == null) {
            sender.sendMessage(Component.text("Only testers have a summary.", NamedTextColor.RED));
            return 0;
        }
        sender.sendMessage(Component.text("Proving Ground session of " + tester.name, NamedTextColor.GOLD));
        if (tester.recorded && tester.trace != null) {
            String command = "./gradlew replay --args=\"" + tester.trace.toAbsolutePath() + "\"";
            sender.sendMessage(Component.text("Recorded. If anything triggers, the trace is kept as ",
                    NamedTextColor.GRAY).append(Component.text(tester.trace.getFileName().toString(),
                    NamedTextColor.WHITE)).append(Component.text(" [copy replay command]", NamedTextColor.AQUA)
                    .hoverEvent(HoverEvent.showText(Component.text(command)))
                    .clickEvent(ClickEvent.copyToClipboard(command))));
        } else {
            sender.sendMessage(Component.text("Not recorded: rejoin and confirm the dialog to be recorded.",
                    NamedTextColor.RED));
        }

        Map<String, Integer> grouped = new LinkedHashMap<>();
        Map<String, Boolean> bookmarked = new LinkedHashMap<>();
        for (Tester.Flag flag : tester.flags) {
            String key = flag.kind.toLowerCase(Locale.ROOT).replace('_', ' ') + " " + flag.check + " at "
                    + flag.where;
            grouped.merge(key, 1, Integer::sum);
            bookmarked.merge(key, flag.bookmarked, Boolean::logicalOr);
        }
        sender.sendMessage(Component.text("Flags: " + tester.flags.size() + (tester.flags.isEmpty()
                ? " (none so far)" : ", each one a false positive candidate"), tester.flags.isEmpty()
                ? NamedTextColor.GREEN : NamedTextColor.RED));
        grouped.forEach((key, count) -> sender.sendMessage(Component.text("  " + key + " x" + count
                + (bookmarked.get(key) ? "  (bookmarked)" : ""), NamedTextColor.GRAY)));

        int done = 0;
        int total = 0;
        Component line = Component.text("Coverage:", NamedTextColor.YELLOW);
        for (Zone zone : stage.zones()) {
            if (zone.tasks().isEmpty()) {
                continue;
            }
            int zoneDone = 0;
            for (Task task : zone.tasks()) {
                if (tester.isDone(zone, task)) {
                    zoneDone++;
                }
            }
            done += zoneDone;
            total += zone.tasks().size();
            line = line.append(Component.text(" " + zone.name() + " " + zoneDone + "/" + zone.tasks().size()
                    + ",", zoneDone == zone.tasks().size() ? NamedTextColor.GREEN : NamedTextColor.GRAY));
        }
        sender.sendMessage(line.append(Component.text(" total " + done + "/" + total, NamedTextColor.WHITE)));
        return 1;
    }

    private int note(CommandSender sender, String kind, String text) {
        Player player = player(sender);
        if (player == null) {
            sender.sendMessage(Component.text("Only testers can add notes.", NamedTextColor.RED));
            return 0;
        }
        if (stage.api().note(player, kind, text)) {
            sender.sendMessage(Component.text("[PG] Noted in your trace: " + text, NamedTextColor.AQUA));
            return 1;
        }
        sender.sendMessage(Component.text("[PG] You are not recorded, so the note goes nowhere.",
                NamedTextColor.RED));
        return 0;
    }

    private int reset(CommandSender sender) {
        Player player = player(sender);
        Tester tester = player == null ? null : stage.tester(player);
        if (tester == null || tester.zone == null || tester.zone == stage.hub()) {
            sender.sendMessage(Component.text("Stand in a zone to reset it.", NamedTextColor.RED));
            return 0;
        }
        long now = System.currentTimeMillis();
        if (now - tester.lastResetMillis < RESET_COOLDOWN_MS) {
            sender.sendMessage(Component.text("Wait a few seconds between resets.", NamedTextColor.RED));
            return 0;
        }
        tester.lastResetMillis = now;
        stage.reset(player, tester.zone);
        sender.sendMessage(Component.text("[PG] " + tester.zone.name() + " rebuilt, kit refilled.",
                NamedTextColor.GREEN));
        return 1;
    }

    private int kit(CommandSender sender) {
        Player player = player(sender);
        Tester tester = player == null ? null : stage.tester(player);
        if (tester == null) {
            return 0;
        }
        stage.giveKit(player, tester.zone == null ? stage.hub() : tester.zone);
        return 1;
    }

    private int hub(CommandSender sender) {
        Player player = player(sender);
        if (player == null) {
            return 0;
        }
        stage.sendToHub(player);
        stage.giveKit(player, stage.hub());
        return 1;
    }

    private int zone(CommandSender sender, String id) {
        Player player = player(sender);
        Zone zone = stage.zone(id);
        if (player == null || zone == null) {
            sender.sendMessage(Component.text("No such zone: " + id, NamedTextColor.RED));
            return 0;
        }
        stage.sendToZone(player, zone);
        return 1;
    }

    private int rebuild(CommandSender sender) {
        sender.sendMessage(Component.text("Rebuilding the whole map...", NamedTextColor.YELLOW));
        stage.rebuildAll();
        sender.sendMessage(Component.text("Done.", NamedTextColor.GREEN));
        return 1;
    }
}
