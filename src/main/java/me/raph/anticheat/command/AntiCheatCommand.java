package me.raph.anticheat.command;

import com.mojang.brigadier.Command;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.exceptions.DynamicCommandExceptionType;
import com.mojang.brigadier.exceptions.SimpleCommandExceptionType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import com.mojang.brigadier.tree.LiteralCommandNode;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import io.papermc.paper.command.brigadier.Commands;
import io.papermc.paper.command.brigadier.MessageComponentSerializer;
import io.papermc.paper.command.brigadier.argument.ArgumentTypes;
import io.papermc.paper.command.brigadier.argument.resolvers.selector.PlayerSelectorArgumentResolver;
import me.raph.anticheat.Permissions;
import me.raph.anticheat.capture.CaptureManager;
import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.gui.GuiManager;
import me.raph.anticheat.integration.grim.GrimStatus;
import me.raph.anticheat.violation.AlertManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.JoinConfiguration;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * The {@code /ac} command, registered through Brigadier so the client shows argument hints,
 * tooltips on suggestions and red errors while typing.
 *
 * <pre>
 * /ac                             help
 * /ac gui                         control panel menu
 * /ac checks                      menu to turn checks on and off
 * /ac alerts                      toggle your alerts
 * /ac bypass                      toggle never being punished (anticheat.bypass)
 * /ac info &lt;player&gt;               VL, buffer and state of every check
 * /ac status                      state of the integrations (Grim)
 * /ac debug                       what you are debugging right now
 * /ac debug stop-all              stop every debug stream you have
 * /ac debug &lt;player&gt;              clickable menu of that player's checks
 * /ac debug &lt;player&gt; &lt;target&gt;     toggle a check, a category, "all", or "off"
 * /ac sessions, record, traces    the flight recorder, see {@link CaptureCommand}
 * </pre>
 */
public final class AntiCheatCommand {

    public static final String PERMISSION = Permissions.COMMAND;
    public static final String LABEL = "ac";

    private static final String ALL = "all";
    private static final String OFF = "off";
    private static final String STOP_ALL = "stop-all";

    private static final SimpleCommandExceptionType NOT_TRACKED = new SimpleCommandExceptionType(
            MessageComponentSerializer.message().serialize(Component.text("That player is not tracked by the anticheat.")));
    private static final DynamicCommandExceptionType UNKNOWN_TARGET = new DynamicCommandExceptionType(input ->
            MessageComponentSerializer.message().serialize(Component.text(
                    "Unknown check or category '" + input + "'. Press tab to see the options.")));

    private final PlayerDataManager dataManager;
    private final AlertManager alerts;
    private final ConfigManager config;
    private final GuiManager gui;
    private final Supplier<GrimStatus> grim;
    private final CaptureCommand capture;

    public AntiCheatCommand(Plugin plugin, PlayerDataManager dataManager, AlertManager alerts, ConfigManager config,
                            GuiManager gui, Supplier<GrimStatus> grim, CaptureManager capture) {
        this.dataManager = dataManager;
        this.alerts = alerts;
        this.config = config;
        this.gui = gui;
        this.grim = grim;
        this.capture = new CaptureCommand(plugin, capture, config::get);
    }

    // ---------------------------------------------------------------- tree

    private static void helpLine(CommandSender sender, String usage, String description) {
        String suggestion = usage.contains("<") ? usage.substring(0, usage.indexOf('<')) : usage;
        sender.sendMessage(Component.text(" " + usage, NamedTextColor.YELLOW)
                                    .append(Component.text("  " + description, NamedTextColor.GRAY))
                                    .hoverEvent(HoverEvent.showText(Component.text("Click to type it")))
                                    .clickEvent(ClickEvent.suggestCommand(suggestion)));
    }

    /**
     * Checks selected by {@code target}: one check id, a category name, or {@code all}. Case insensitive.
     */
    static List<Check> resolveTargets(PlayerData data, String target) {
        if (target.equalsIgnoreCase(ALL)) {
            return data.checks();
        }
        Check single = data.check(target);
        if (single != null) {
            return List.of(single);
        }
        List<Check> result = new ArrayList<>();
        for (Check check : data.checks()) {
            if (categoryName(check.info().category()).equalsIgnoreCase(target)) {
                result.add(check);
            }
        }
        return result;
    }

    // ---------------------------------------------------------------- help, alerts, info, reload

    static String debugCommand(PlayerData data, String... arguments) {
        StringBuilder command = new StringBuilder("/").append(LABEL).append(" debug ").append(data.uuid());
        for (String argument : arguments) {
            command.append(' ').append(argument);
        }
        return command.toString();
    }

    private static Map<CheckCategory, List<Check>> byCategory(List<Check> checks) {
        Map<CheckCategory, List<Check>> groups = new LinkedHashMap<>();
        for (Check check : checks) {
            groups.computeIfAbsent(check.info().category(), k -> new ArrayList<>()).add(check);
        }
        return groups;
    }

    static String categoryName(CheckCategory category) {
        return category.name().toLowerCase(Locale.ROOT);
    }

    private static String stateOf(Check check) {
        return check.hasFailed() ? "failed" : check.isEnabled() ? "enabled" : "disabled in config";
    }

    private static TextComponent button(String text, NamedTextColor color, String hover, String command) {
        return Component.text("[" + text + "]", color)
                        .hoverEvent(HoverEvent.showText(Component.text(hover)))
                        .clickEvent(ClickEvent.runCommand(command));
    }

    public LiteralCommandNode<CommandSourceStack> build() {
        // anticheat.bypass alone opens /ac, but only for help and bypass.
        LiteralArgumentBuilder<CommandSourceStack> root = Commands.literal(LABEL);
        for (LiteralCommandNode<CommandSourceStack> node : capture.nodes()) {
            root.then(node);
        }
        return root
                       .requires(source -> source.getSender().hasPermission(PERMISSION)
                               || source.getSender().hasPermission(Permissions.BYPASS))
                       .executes(ctx -> help(ctx.getSource().getSender()))
                       .then(Commands.literal("help")
                                     .executes(ctx -> help(ctx.getSource().getSender())))
                       .then(Commands.literal("bypass")
                                     .requires(source -> source.getSender().hasPermission(Permissions.BYPASS))
                                     .executes(ctx -> bypass(ctx.getSource().getSender())))
                       .then(Commands.literal("gui")
                                     .requires(source -> source.getSender().hasPermission(PERMISSION))
                                     .executes(ctx -> openGui(ctx.getSource().getSender(), false)))
                       .then(Commands.literal("checks")
                                     .requires(source -> source.getSender().hasPermission(PERMISSION))
                                     .executes(ctx -> openGui(ctx.getSource().getSender(), true)))
                       .then(Commands.literal("alerts")
                                     .requires(source -> source.getSender().hasPermission(PERMISSION))
                                     .executes(ctx -> alerts(ctx.getSource().getSender())))
                       .then(Commands.literal("info")
                                     .requires(source -> source.getSender().hasPermission(PERMISSION))
                                     .then(Commands.argument("player", ArgumentTypes.player())
                                                   .executes(ctx -> info(ctx.getSource().getSender(), target(ctx)))))
                       .then(Commands.literal("debug")
                                     .requires(source -> source.getSender().hasPermission(PERMISSION)
                                             && source.getSender().hasPermission(Permissions.DEBUG))
                                     .executes(ctx -> debugStatus(ctx.getSource().getSender()))
                                     .then(Commands.literal(STOP_ALL)
                                                   .executes(ctx -> debugStopAll(ctx.getSource().getSender())))
                                     .then(Commands.argument("player", ArgumentTypes.player())
                                                   .executes(ctx -> debugMenu(ctx.getSource().getSender(), target(ctx)))
                                                   .then(Commands.argument("check", StringArgumentType.word())
                                                                 .suggests(this::suggestDebugTargets)
                                                                 .executes(ctx -> debugToggle(ctx.getSource().getSender(), target(ctx),
                                                                         StringArgumentType.getString(ctx, "check"))))))
                       .then(Commands.literal("status")
                                     .requires(source -> source.getSender().hasPermission(PERMISSION))
                                     .executes(ctx -> status(ctx.getSource().getSender())))
                       .then(Commands.literal("reload")
                                     .requires(source -> source.getSender().hasPermission(PERMISSION))
                                     .executes(ctx -> reload(ctx.getSource().getSender())))
                       .build();
    }

    // ---------------------------------------------------------------- debug

    private PlayerData target(CommandContext<CommandSourceStack> ctx) throws CommandSyntaxException {
        List<Player> players = ctx.getArgument("player", PlayerSelectorArgumentResolver.class).resolve(ctx.getSource());
        PlayerData data = players.isEmpty() ? null : dataManager.get(players.getFirst());
        if (data == null) {
            throw NOT_TRACKED.create();
        }
        return data;
    }

    private int help(CommandSender sender) {
        sender.sendMessage(Component.text("AntiCheat commands", NamedTextColor.GOLD, TextDecoration.BOLD));
        if (sender.hasPermission(Permissions.BYPASS)) {
            helpLine(sender, "/ac bypass", "Toggle never being punished (you still flag)");
        }
        if (!sender.hasPermission(PERMISSION)) {
            return Command.SINGLE_SUCCESS;
        }
        helpLine(sender, "/ac gui", "Open the control panel");
        helpLine(sender, "/ac checks", "Turn checks on and off in a menu");
        helpLine(sender, "/ac alerts", "Toggle your own alerts");
        helpLine(sender, "/ac info <player>", "VL, buffer and state of every check");
        if (sender.hasPermission(Permissions.DEBUG)) {
            helpLine(sender, "/ac debug <player>", "Pick checks to stream live values from");
            helpLine(sender, "/ac debug <player> <check|category|all|off>", "Toggle a debug stream");
            helpLine(sender, "/ac debug", "Show what you are debugging");
            helpLine(sender, "/ac debug " + STOP_ALL, "Stop all your debug streams");
        }
        CaptureCommand.help(sender);
        helpLine(sender, "/ac status", "State of the Grim integration");
        helpLine(sender, "/ac reload", "Re-read config.yml");
        return Command.SINGLE_SUCCESS;
    }

    private int status(CommandSender sender) {
        GrimStatus status = grim.get();
        NamedTextColor color = switch (status.state()) {
            case ACTIVE -> NamedTextColor.GREEN;
            case LIMITED -> NamedTextColor.GOLD;
            case OFF -> NamedTextColor.RED;
            case NOT_INSTALLED -> NamedTextColor.GRAY;
        };
        sender.sendMessage(Component.text("Grim integration: ", NamedTextColor.GOLD)
                                    .append(Component.text(status.state().name().replace('_', ' '), color,
                                            TextDecoration.BOLD)));
        sender.sendMessage(Component.text(" " + status.detail(), NamedTextColor.GRAY));
        if (status.causedByReload()) {
            sender.sendMessage(Component.text(" A server reload caused this. Restart the server, and use restarts"
                    + " instead of /reload while Grim is installed.", NamedTextColor.RED));
        }
        return Command.SINGLE_SUCCESS;
    }

    /**
     * {@code /ac gui} and {@code /ac checks}: the control panel, or its check list straight away.
     */
    private int openGui(CommandSender sender, boolean checks) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can open the menu.", NamedTextColor.RED));
            return 0;
        }
        if (checks) {
            gui.openChecks(player);
        } else {
            gui.openMain(player);
        }
        return Command.SINGLE_SUCCESS;
    }

    private int alerts(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can toggle alerts.", NamedTextColor.RED));
            return 0;
        }
        if (!player.hasPermission(AlertManager.PERMISSION)) {
            sender.sendMessage(Component.text("You need " + AlertManager.PERMISSION + " to receive alerts.", NamedTextColor.RED));
            return 0;
        }
        boolean on = alerts.toggle(player.getUniqueId());
        sender.sendMessage(Component.text("Alerts " + (on ? "enabled" : "disabled") + ".",
                on ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
        return Command.SINGLE_SUCCESS;
    }

    /**
     * {@code /ac bypass}: toggles whether the sender can be punished. Checks, alerts and logs keep running.
     * Resets on rejoin, and turns itself off if the sender loses {@code anticheat.bypass}.
     */
    private int bypass(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can bypass.", NamedTextColor.RED));
            return 0;
        }
        PlayerData data = dataManager.get(player);
        if (data == null) {
            sender.sendMessage(Component.text("You are not tracked by the anticheat.", NamedTextColor.RED));
            return 0;
        }
        boolean on = !data.isBypassing();
        data.setBypassing(on);
        sender.sendMessage(on
                ? Component.text("Bypass enabled: you will not be punished. You still flag, alert and get logged.",
                NamedTextColor.GREEN)
                : Component.text("Bypass disabled: punishments apply again.", NamedTextColor.YELLOW));
        return Command.SINGLE_SUCCESS;
    }

    private int info(CommandSender sender, PlayerData data) {
        sender.sendMessage(Component.text("Checks for " + data.name() + ":", NamedTextColor.GOLD));
        for (Check check : data.checks()) {
            String state = check.hasFailed() ? "failed" : check.isEnabled() ? "enabled" : "disabled";
            sender.sendMessage(Component.text(String.format(Locale.ROOT, " %s  vl=%.2f  buffer=%.2f  [%s]",
                    check.id(), check.vl(), check.buffer(), state), NamedTextColor.GRAY));
        }
        sender.sendMessage(Component.text(String.format(Locale.ROOT,
                " transaction ping=%dms (avg %dms)  pending=%d  entities=%d  chunks=%d  setbacks=%d",
                data.latency().pingMillis(), data.latency().averagePingMillis(), data.latency().pending(),
                data.entities().size(), data.world().trackedChunks(), data.setbacks().count()),
                NamedTextColor.DARK_GRAY));
        return Command.SINGLE_SUCCESS;
    }

    private int reload(CommandSender sender) {
        PluginConfig reloaded;
        try {
            reloaded = config.reload();
        } catch (ConfigManager.ConfigException e) {
            sender.sendMessage(Component.text("Reload failed, the previous config is still active. ", NamedTextColor.RED)
                                        .append(Component.text(e.getMessage(), NamedTextColor.GRAY)));
            return 0;
        }
        for (PlayerData data : dataManager.all()) {
            data.applyConfig(reloaded, config.yaml());
        }
        List<String> warnings = config.lastWarnings();
        if (warnings.isEmpty()) {
            sender.sendMessage(Component.text("AntiCheat config reloaded.", NamedTextColor.GREEN));
        } else {
            sender.sendMessage(Component.text("AntiCheat config reloaded with " + warnings.size()
                    + (warnings.size() == 1 ? " problem:" : " problems:"), NamedTextColor.YELLOW));
            for (String warning : warnings) {
                sender.sendMessage(Component.text(" " + warning, NamedTextColor.GRAY));
            }
        }
        return Command.SINGLE_SUCCESS;
    }

    // ---------------------------------------------------------------- suggestions

    /**
     * {@code /ac debug}: every player the sender is debugging, with a click to stop each one.
     */
    private int debugStatus(CommandSender sender) {
        List<Component> lines = new ArrayList<>();
        for (PlayerData data : dataManager.all()) {
            List<String> watched = data.debuggedBy(sender);
            if (watched.isEmpty()) {
                continue;
            }
            lines.add(Component.text(" " + data.name() + ": ", NamedTextColor.WHITE)
                               .append(Component.text(String.join(", ", watched), NamedTextColor.AQUA))
                               .append(Component.space())
                               .append(button("edit", NamedTextColor.YELLOW, "Open the check menu",
                                       debugCommand(data)))
                               .append(Component.space())
                               .append(button("stop", NamedTextColor.RED, "Stop debugging " + data.name(),
                                       debugCommand(data, OFF))));
        }
        if (lines.isEmpty()) {
            sender.sendMessage(Component.text("You are not debugging anyone. ", NamedTextColor.GRAY)
                                        .append(Component.text("Use /ac debug <player> to pick checks.", NamedTextColor.YELLOW)
                                                         .clickEvent(ClickEvent.suggestCommand("/ac debug "))
                                                         .hoverEvent(HoverEvent.showText(Component.text("Click to type it")))));
            return Command.SINGLE_SUCCESS;
        }
        sender.sendMessage(Component.text("You are debugging:", NamedTextColor.GOLD));
        lines.forEach(sender::sendMessage);
        sender.sendMessage(Component.text(" ").append(button("stop all", NamedTextColor.RED,
                "Stop every debug stream", "/" + LABEL + " debug " + STOP_ALL)));
        return Command.SINGLE_SUCCESS;
    }

    /**
     * {@code /ac debug stop-all}: stops every stream the sender has, on every player.
     */
    private int debugStopAll(CommandSender sender) {
        int stopped = 0;
        for (PlayerData data : dataManager.all()) {
            if (data.stopDebug(sender)) {
                stopped++;
            }
        }
        sender.sendMessage(stopped == 0
                ? Component.text("You were not debugging anyone.", NamedTextColor.GRAY)
                : Component.text("Stopped debugging " + stopped + (stopped == 1 ? " player." : " players."),
                NamedTextColor.YELLOW));
        return Command.SINGLE_SUCCESS;
    }

    // ---------------------------------------------------------------- helpers

    /**
     * {@code /ac debug <player>}: one clickable line per check, grouped by category.
     */
    private int debugMenu(CommandSender sender, PlayerData data) {
        List<String> watched = data.debuggedBy(sender);
        sender.sendMessage(Component.text("Debug " + data.name(), NamedTextColor.GOLD, TextDecoration.BOLD)
                                    .append(Component.text("  click a check to toggle it", NamedTextColor.DARK_GRAY)));
        for (Map.Entry<CheckCategory, List<Check>> group : byCategory(data.checks()).entrySet()) {
            String category = categoryName(group.getKey());
            sender.sendMessage(Component.text(" " + category, NamedTextColor.GRAY)
                                        .append(Component.space())
                                        .append(button("all", NamedTextColor.DARK_AQUA,
                                                "Toggle every " + category + " check",
                                                debugCommand(data, category))));
            for (Check check : group.getValue()) {
                boolean on = watched.contains(check.id());
                Component hover = Component.text(check.id(), NamedTextColor.GOLD)
                                           .appendNewline()
                                           .append(Component.text(check.info().description(), NamedTextColor.GRAY))
                                           .appendNewline()
                                           .append(Component.text(String.format(Locale.ROOT, "vl=%.2f  buffer=%.2f  %s",
                                                   check.vl(), check.buffer(), stateOf(check)), NamedTextColor.DARK_GRAY))
                                           .appendNewline()
                                           .append(Component.text(on ? "Click to stop" : "Click to start",
                                                   on ? NamedTextColor.RED : NamedTextColor.GREEN));
                sender.sendMessage(Component.text("   " + (on ? "● " : "○ "), on ? NamedTextColor.GREEN : NamedTextColor.DARK_GRAY)
                                            .append(Component.text(check.id(), on ? NamedTextColor.AQUA : NamedTextColor.WHITE))
                                            .append(Component.text("  " + check.info().description(), NamedTextColor.DARK_GRAY))
                                            .hoverEvent(HoverEvent.showText(hover))
                                            .clickEvent(ClickEvent.runCommand(debugCommand(data, check.id()))));
            }
        }
        sender.sendMessage(Component.text(" ")
                                    .append(button("all checks", NamedTextColor.GREEN, "Debug every check",
                                            debugCommand(data, ALL)))
                                    .append(Component.space())
                                    .append(button("stop", NamedTextColor.RED, "Stop debugging " + data.name(),
                                            debugCommand(data, OFF))));
        return Command.SINGLE_SUCCESS;
    }

    /**
     * {@code /ac debug <player> <target>}. A check id toggles that check. A category or {@code all}
     * starts every matching check, or stops them if they were all already on. {@code off} stops everything.
     */
    private int debugToggle(CommandSender sender, PlayerData data, String target) throws CommandSyntaxException {
        if (target.equalsIgnoreCase(OFF)) {
            boolean was = data.stopDebug(sender);
            sender.sendMessage(Component.text(was ? "Stopped debugging " + data.name() + "."
                    : "You were not debugging " + data.name() + ".", was ? NamedTextColor.YELLOW : NamedTextColor.GRAY));
            return Command.SINGLE_SUCCESS;
        }
        List<Check> selected = resolveTargets(data, target);
        if (selected.isEmpty()) {
            throw UNKNOWN_TARGET.create(target);
        }
        if (PlayerData.viewerKey(sender) == null) {
            sender.sendMessage(Component.text("Only players and the server console can debug.", NamedTextColor.RED));
            return 0;
        }
        List<String> watched = data.debuggedBy(sender);
        boolean wasDebugging = sender instanceof Player player && dataManager.isDebugViewer(player.getUniqueId());
        boolean allOn = selected.stream().allMatch(check -> watched.contains(check.id()));
        for (Check check : selected) {
            if (allOn) {
                data.stopDebug(sender, check);
            } else {
                data.startDebug(sender, check);
            }
        }
        String what = selected.size() == 1 ? selected.getFirst().id() : selected.size() + " checks";
        sender.sendMessage(Component.text(allOn ? "Stopped " : "Debugging ", allOn ? NamedTextColor.YELLOW : NamedTextColor.GREEN)
                                    .append(Component.text(what, NamedTextColor.AQUA))
                                    .append(Component.text(" on " + data.name() + ".", allOn ? NamedTextColor.YELLOW : NamedTextColor.GREEN)));
        if (!allOn && !wasDebugging && sender instanceof Player) {
            sender.sendMessage(Component.text(" You will not be punished while you are debugging.", NamedTextColor.DARK_GRAY));
        }
        sendWatching(sender, data);
        return Command.SINGLE_SUCCESS;
    }

    /**
     * One line summarising what {@code sender} now watches on {@code data}, each check clickable to remove it.
     */
    private void sendWatching(CommandSender sender, PlayerData data) {
        List<String> watched = data.debuggedBy(sender);
        if (watched.isEmpty()) {
            sender.sendMessage(Component.text(" Nothing left on " + data.name() + ". ", NamedTextColor.GRAY)
                                        .append(button("menu", NamedTextColor.YELLOW, "Open the check menu",
                                                debugCommand(data))));
            return;
        }
        List<Component> parts = new ArrayList<>();
        for (String id : watched) {
            parts.add(Component.text(id, NamedTextColor.AQUA)
                               .hoverEvent(HoverEvent.showText(Component.text("Click to stop " + id, NamedTextColor.RED)))
                               .clickEvent(ClickEvent.runCommand(debugCommand(data, id))));
        }
        sender.sendMessage(Component.text(" Watching: ", NamedTextColor.GRAY)
                                    .append(Component.join(JoinConfiguration.commas(true), parts))
                                    .append(Component.space())
                                    .append(button("menu", NamedTextColor.YELLOW, "Open the check menu",
                                            debugCommand(data)))
                                    .append(Component.space())
                                    .append(button("stop", NamedTextColor.RED, "Stop debugging " + data.name(),
                                            debugCommand(data, OFF))));
    }

    /**
     * Suggests check ids, categories, {@code all} and {@code off} for the player typed before, with a
     * tooltip saying what each one does and whether it is already on. Prefix matches first; if none,
     * anything containing the typed text, so {@code "reach"} or {@code "fly"} still find their check.
     */
    private CompletableFuture<Suggestions> suggestDebugTargets(CommandContext<CommandSourceStack> ctx,
                                                               SuggestionsBuilder builder) {
        PlayerData data = suggestionTarget(ctx);
        if (data == null) {
            return builder.buildFuture();
        }
        CommandSender sender = ctx.getSource().getSender();
        List<String> watched = data.debuggedBy(sender);

        Map<String, Component> options = new LinkedHashMap<>();
        for (Check check : data.checks()) {
            boolean on = watched.contains(check.id());
            options.put(check.id(), Component.text(check.info().description()
                    + (on ? "  (debugging, run to stop)" : "")));
        }
        for (Map.Entry<CheckCategory, List<Check>> group : byCategory(data.checks()).entrySet()) {
            options.put(categoryName(group.getKey()), Component.text("Every " + categoryName(group.getKey()) + " check: "
                    + String.join(", ", group.getValue().stream().map(Check::id).toList())));
        }
        options.put(ALL, Component.text("Every check (" + data.checks().size() + ")"));
        if (!watched.isEmpty()) {
            options.put(OFF, Component.text("Stop debugging " + data.name() + " (" + String.join(", ", watched) + ")"));
        }

        String typed = builder.getRemainingLowerCase();
        boolean anyPrefix = options.keySet().stream().anyMatch(o -> o.toLowerCase(Locale.ROOT).startsWith(typed));
        for (Map.Entry<String, Component> option : options.entrySet()) {
            String lower = option.getKey().toLowerCase(Locale.ROOT);
            if (anyPrefix ? lower.startsWith(typed) : lower.contains(typed)) {
                builder.suggest(option.getKey(), MessageComponentSerializer.message().serialize(option.getValue()));
            }
        }
        return builder.buildFuture();
    }

    /**
     * The player typed before the check argument, or {@code null} if it does not resolve (yet).
     */
    private @Nullable PlayerData suggestionTarget(CommandContext<CommandSourceStack> ctx) {
        try {
            List<Player> players = ctx.getArgument("player", PlayerSelectorArgumentResolver.class).resolve(ctx.getSource());
            return players.isEmpty() ? null : dataManager.get(players.getFirst());
        } catch (CommandSyntaxException | IllegalArgumentException e) {
            return null;
        }
    }
}
