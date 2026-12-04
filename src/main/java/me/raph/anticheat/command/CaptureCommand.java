package me.raph.anticheat.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import me.raph.anticheat.Permissions;
import me.raph.anticheat.capture.CaptureManager;
import me.raph.anticheat.capture.Recording;
import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.capture.TraceStore;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.util.MainThread;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * The flight recorder part of {@code /ac} ({@code anticheat.record}):
 * <pre>
 * /ac sessions                    running recordings: who, since when, triggers so far
 * /ac record stop &lt;player&gt;        end a recording early (same keep rule as a quit)
 * /ac traces                      kept traces, newest first, with their triggers
 * /ac traces delete &lt;file&gt;        delete a kept trace
 * </pre>
 */
final class CaptureCommand {

    static final int LISTED_TRACES = 15;

    private final Plugin plugin;
    private final CaptureManager capture;
    private final Supplier<PluginConfig> config;

    CaptureCommand(Plugin plugin, CaptureManager capture, Supplier<PluginConfig> config) {
        this.plugin = plugin;
        this.capture = capture;
        this.config = config;
    }

    static boolean allowed(CommandSourceStack source) {
        CommandSender sender = source.getSender();
        return sender.hasPermission(Permissions.COMMAND) && sender.hasPermission(Permissions.RECORD);
    }

    List<LiteralCommandNode<CommandSourceStack>> nodes() {
        return List.of(
                Commands.literal("sessions")
                        .requires(CaptureCommand::allowed)
                        .executes(ctx -> sessions(ctx.getSource().getSender()))
                        .build(),
                Commands.literal("record")
                        .requires(CaptureCommand::allowed)
                        .then(Commands.literal("stop")
                                      .then(Commands.argument("player", ArgumentTypes.player())
                                                    .executes(ctx -> stop(ctx.getSource().getSender(), player(ctx)))))
                        .build(),
                Commands.literal("traces")
                        .requires(CaptureCommand::allowed)
                        .executes(ctx -> traces(ctx.getSource().getSender()))
                        .then(Commands.literal("delete")
                                      .then(Commands.argument("file", StringArgumentType.word())
                                                    .suggests(this::suggestTraces)
                                                    .executes(ctx -> delete(ctx.getSource().getSender(),
                                                            StringArgumentType.getString(ctx, "file")))))
                        .build());
    }

    static void help(CommandSender sender) {
        if (!sender.hasPermission(Permissions.RECORD)) {
            return;
        }
        line(sender, "/ac sessions", "Running recordings and their triggers so far");
        line(sender, "/ac record stop <player>", "End a recording now (kept only if something flagged)");
        line(sender, "/ac traces", "Kept traces, newest first");
    }

    private static void line(CommandSender sender, String usage, String description) {
        String suggestion = usage.contains("<") ? usage.substring(0, usage.indexOf('<')) : usage;
        sender.sendMessage(Component.text(" " + usage, NamedTextColor.YELLOW)
                                    .append(Component.text("  " + description, NamedTextColor.GRAY))
                                    .hoverEvent(HoverEvent.showText(Component.text("Click to type it")))
                                    .clickEvent(ClickEvent.suggestCommand(suggestion)));
    }

    private static Player player(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        List<Player> players = ctx.getArgument("player", PlayerSelectorArgumentResolver.class)
                                  .resolve(ctx.getSource());
        return players.getFirst();
    }

    private int sessions(CommandSender sender) {
        List<Recording> recordings = List.copyOf(capture.recordings());
        if (recordings.isEmpty()) {
            sender.sendMessage(Component.text(config.get().capture().sessions()
                    ? "Nobody is being recorded."
                    : "Nobody is being recorded. Session recording is off (capture.sessions).", NamedTextColor.GRAY));
            return Command.SINGLE_SUCCESS;
        }
        sender.sendMessage(Component.text("Recordings (" + recordings.size() + "):", NamedTextColor.GOLD));
        long now = System.currentTimeMillis();
        for (Recording recording : recordings) {
            TraceHeader header = recording.header();
            sender.sendMessage(Component.text(" " + recording.playerName(), NamedTextColor.YELLOW)
                    .append(Component.text(String.format(Locale.ROOT, "  %s  %s  triggers=%d  %s%s",
                            String.join(",", header.labels()), duration(now - header.startMillis()),
                            recording.triggers(), size(recording.bytes()),
                            recording.isIncomplete() ? "  INCOMPLETE" : ""), NamedTextColor.GRAY))
                    .append(Component.text(" [stop]", NamedTextColor.RED)
                                     .hoverEvent(HoverEvent.showText(Component.text(
                                             "End this recording now. Kept only if something flagged")))
                                     .clickEvent(ClickEvent.runCommand("/ac record stop " + recording.playerName()))));
        }
        return Command.SINGLE_SUCCESS;
    }

    private int stop(CommandSender sender, Player target) {
        if (!capture.stop(target.getUniqueId())) {
            sender.sendMessage(Component.text(target.getName() + " is not being recorded.", NamedTextColor.RED));
            return 0;
        }
        sender.sendMessage(Component.text("Stopped recording " + target.getName()
                + ". It is kept only if something flagged.", NamedTextColor.GREEN));
        return Command.SINGLE_SUCCESS;
    }

    private int traces(CommandSender sender) {
        capture.store().list(LISTED_TRACES).thenAccept(listing -> MainThread.run(plugin, () -> {
            if (listing.count() == 0) {
                sender.sendMessage(Component.text("No kept trace in traces/inbox.", NamedTextColor.GRAY));
                return;
            }
            sender.sendMessage(Component.text("Kept traces: " + listing.count() + ", " + size(listing.totalBytes()),
                    NamedTextColor.GOLD));
            long now = System.currentTimeMillis();
            for (TraceStore.Listed trace : listing.traces()) {
                Component line = Component.text(" " + trace.name(), NamedTextColor.YELLOW);
                String details = trace.header() == null
                        ? "  unreadable: " + trace.error()
                        : String.format(Locale.ROOT, "  %s  %s ago  %s  %d triggers",
                        String.join(",", trace.header().labels()), duration(now - trace.modified()),
                        size(trace.size()), trace.header().triggerCount());
                Component hover = trace.header() == null ? Component.text(String.valueOf(trace.error()))
                        : Component.text(trace.header().playerName() + "\n" + describe(trace.header()));
                sender.sendMessage(line.append(Component.text(details, NamedTextColor.GRAY))
                                       .hoverEvent(HoverEvent.showText(hover))
                                       .append(Component.text(" [delete]", NamedTextColor.RED)
                                                        .hoverEvent(HoverEvent.showText(Component.text(
                                                                "Click to type the delete command")))
                                                        .clickEvent(ClickEvent.suggestCommand(
                                                                "/ac traces delete " + trace.name()))));
            }
            if (listing.count() > listing.traces().size()) {
                sender.sendMessage(Component.text(" and " + (listing.count() - listing.traces().size())
                        + " older ones in " + capture.store().inbox(), NamedTextColor.DARK_GRAY));
            }
        }));
        return Command.SINGLE_SUCCESS;
    }

    private static String describe(TraceHeader header) {
        StringBuilder text = new StringBuilder();
        header.outcomes().forEach((key, count) -> text.append(key).append(" x").append(count).append('\n'));
        return text.toString().trim();
    }

    private int delete(CommandSender sender, String name) {
        capture.store().delete(name).thenAccept(deleted -> MainThread.run(plugin, () -> sender.sendMessage(deleted
                ? Component.text("Deleted " + name + ".", NamedTextColor.GREEN)
                : Component.text("No kept trace named " + name + ".", NamedTextColor.RED))));
        return Command.SINGLE_SUCCESS;
    }

    private CompletableFuture<Suggestions> suggestTraces(CommandContext<CommandSourceStack> ctx,
                                                         SuggestionsBuilder builder) {
        return capture.store().list(50).thenApply(listing -> {
            String typed = builder.getRemaining().toLowerCase(Locale.ROOT);
            for (TraceStore.Listed trace : listing.traces()) {
                if (trace.name().toLowerCase(Locale.ROOT).startsWith(typed)) {
                    builder.suggest(trace.name());
                }
            }
            return builder.build();
        });
    }

    static String duration(long millis) {
        long seconds = Math.max(0L, millis) / 1000L;
        if (seconds < 3600L) {
            return String.format(Locale.ROOT, "%dm%02ds", seconds / 60L, seconds % 60L);
        }
        if (seconds < 86_400L) {
            return String.format(Locale.ROOT, "%dh%02dm", seconds / 3600L, (seconds / 60L) % 60L);
        }
        return (seconds / 86_400L) + "d";
    }

    static String size(long bytes) {
        if (bytes < 1024L * 1024L) {
            return String.format(Locale.ROOT, "%.1f KB", bytes / 1024.0);
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
    }
}
