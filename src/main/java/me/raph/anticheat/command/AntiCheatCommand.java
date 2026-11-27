package me.raph.anticheat.command;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.violation.AlertManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * {@code /ac alerts | info <player> | debug <player> <checkId|off> | reload}
 */
public final class AntiCheatCommand implements TabExecutor {

    private static final List<String> SUBCOMMANDS = List.of("alerts", "info", "debug", "reload");

    private final PlayerDataManager dataManager;
    private final AlertManager alerts;
    private final ConfigManager config;

    public AntiCheatCommand(PlayerDataManager dataManager, AlertManager alerts, ConfigManager config) {
        this.dataManager = dataManager;
        this.alerts = alerts;
        this.config = config;
    }

    private static List<String> matching(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        List<String> result = new ArrayList<>();
        for (String option : options) {
            if (option.toLowerCase(Locale.ROOT).startsWith(lower)) {
                result.add(option);
            }
        }
        return result;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            return usage(sender, label);
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "alerts" -> alerts(sender);
            case "info" -> {
                if (args.length < 2) {
                    return usage(sender, label);
                }
                info(sender, args[1]);
            }
            case "debug" -> {
                if (args.length < 3) {
                    return usage(sender, label);
                }
                debug(sender, args[1], args[2]);
            }
            case "reload" -> reload(sender);
            default -> {
                return usage(sender, label);
            }
        }
        return true;
    }

    private boolean usage(CommandSender sender, String label) {
        sender.sendMessage(Component.text("Usage: /" + label + " <alerts | info <player> | debug <player> <check|off> | reload>",
                NamedTextColor.RED));
        return true;
    }

    private void alerts(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can toggle alerts.", NamedTextColor.RED));
            return;
        }
        if (!player.hasPermission(AlertManager.PERMISSION)) {
            sender.sendMessage(Component.text("You need " + AlertManager.PERMISSION + " to receive alerts.", NamedTextColor.RED));
            return;
        }
        boolean on = alerts.toggle(player.getUniqueId());
        sender.sendMessage(Component.text("Alerts " + (on ? "enabled" : "disabled") + ".",
                on ? NamedTextColor.GREEN : NamedTextColor.YELLOW));
    }

    private void info(CommandSender sender, String targetName) {
        PlayerData data = find(sender, targetName);
        if (data == null) {
            return;
        }
        sender.sendMessage(Component.text("Checks for " + data.name() + ":", NamedTextColor.GOLD));
        for (Check check : data.checks()) {
            String state = check.hasFailed() ? "failed" : check.isEnabled() ? "enabled" : "disabled";
            sender.sendMessage(Component.text(String.format(Locale.ROOT, " %s  vl=%.2f  buffer=%.2f  [%s]",
                    check.id(), check.vl(), check.buffer(), state), NamedTextColor.GRAY));
        }
    }

    private void debug(CommandSender sender, String targetName, String checkId) {
        PlayerData data = find(sender, targetName);
        if (data == null) {
            return;
        }
        if (checkId.equalsIgnoreCase("off")) {
            data.stopDebug();
            sender.sendMessage(Component.text("Debug off for " + data.name() + ".", NamedTextColor.YELLOW));
            return;
        }
        Check check = data.check(checkId);
        if (check == null) {
            sender.sendMessage(Component.text("Unknown check " + checkId + ".", NamedTextColor.RED));
            return;
        }
        data.startDebug(sender, check.id());
        sender.sendMessage(Component.text("Debugging " + check.id() + " on " + data.name() + ".", NamedTextColor.GREEN));
    }

    private void reload(CommandSender sender) {
        PluginConfig reloaded = config.reload();
        for (PlayerData data : dataManager.all()) {
            data.applyConfig(reloaded);
        }
        sender.sendMessage(Component.text("AntiCheat config reloaded.", NamedTextColor.GREEN));
    }

    private PlayerData find(CommandSender sender, String name) {
        Player target = sender.getServer().getPlayerExact(name);
        PlayerData data = target == null ? null : dataManager.get(target);
        if (data == null) {
            sender.sendMessage(Component.text(name + " is not online.", NamedTextColor.RED));
        }
        return data;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return matching(SUBCOMMANDS, args[0]);
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length == 2 && (sub.equals("info") || sub.equals("debug"))) {
            List<String> names = new ArrayList<>();
            for (PlayerData data : dataManager.all()) {
                names.add(data.name());
            }
            return matching(names, args[1]);
        }
        if (args.length == 3 && sub.equals("debug")) {
            List<String> options = new ArrayList<>();
            options.add("off");
            Player target = sender.getServer().getPlayerExact(args[1]);
            PlayerData data = target == null ? null : dataManager.get(target);
            if (data != null) {
                for (Check check : data.checks()) {
                    options.add(check.id());
                }
            }
            return matching(options, args[2]);
        }
        return List.of();
    }
}
