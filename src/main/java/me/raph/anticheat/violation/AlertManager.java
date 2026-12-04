package me.raph.anticheat.violation;

import me.raph.anticheat.Permissions;
import me.raph.anticheat.config.PluginConfig;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Sends violation alerts to staff. Rate limited per player and per check.
 */
public final class AlertManager {

    public static final String PERMISSION = Permissions.ALERTS;

    private static final LegacyComponentSerializer LEGACY = LegacyComponentSerializer.legacyAmpersand();

    private final Plugin plugin;
    private final Supplier<PluginConfig> config;

    // TODO(decision): alerts are on by default for anyone with the permission; this set holds who turned them off.
    private final Set<UUID> alertsOff = ConcurrentHashMap.newKeySet();
    /**
     * Suspect UUID to (check id to epoch millis of the last alert).
     */
    private final Map<UUID, Map<String, Long>> lastAlert = new ConcurrentHashMap<>();
    private volatile Function<Violation, @Nullable Component> buttons = violation -> null;

    public AlertManager(Plugin plugin, Supplier<PluginConfig> config) {
        this.plugin = plugin;
        this.config = config;
    }

    static String format(String template, Violation violation) {
        String check = violation.checkId() + (violation.experimental() ? "*" : "");
        return template
                .replace("%player%", violation.playerName())
                .replace("%check%", check)
                .replace("%vl%", formatVl(violation.vl()))
                .replace("%debug%", violation.debug());
    }

    static String formatVl(double vl) {
        return String.format(Locale.ROOT, "%.1f", vl);
    }

    /**
     * Sends the alert for {@code violation} unless it is rate limited. Main thread only.
     */
    public void alert(Violation violation) {
        PluginConfig current = config.get();
        long now = System.currentTimeMillis();
        Map<String, Long> perCheck = plugin.getServer().getPlayer(violation.playerId()) != null
                ? lastAlert.computeIfAbsent(violation.playerId(), id -> new ConcurrentHashMap<>())
                : lastAlert.get(violation.playerId());
        if (perCheck != null) {
            Long last = perCheck.get(violation.checkId());
            if (last != null && now - last < current.alertCooldownMs()) {
                return;
            }
            perCheck.put(violation.checkId(), now);
        }

        Component message = LEGACY.deserialize(format(current.alertFormat(), violation));
        Component extra = buttons.apply(violation);
        if (extra != null) {
            message = message.append(extra);
        }
        for (Player staff : plugin.getServer().getOnlinePlayers()) {
            if (staff.hasPermission(PERMISSION) && !alertsOff.contains(staff.getUniqueId())) {
                staff.sendMessage(message);
            }
        }
    }

    /**
     * Adds buttons after each alert, for example the flight recorder's {@code [FP]}; {@code null} adds nothing.
     */
    public void setButtons(Function<Violation, @Nullable Component> buttons) {
        this.buttons = buttons;
    }

    /**
     * Sends {@code message} to every staff member with alerts on, without rate limit. Main thread only.
     */
    public void notifyStaff(Component message) {
        for (Player staff : plugin.getServer().getOnlinePlayers()) {
            if (staff.hasPermission(PERMISSION) && !alertsOff.contains(staff.getUniqueId())) {
                staff.sendMessage(message);
            }
        }
    }

    /**
     * Toggles alerts for {@code staff}. Returns {@code true} when alerts are now on.
     */
    public boolean toggle(UUID staff) {
        if (alertsOff.remove(staff)) {
            return true;
        }
        alertsOff.add(staff);
        return false;
    }

    /**
     * Whether {@code staff} has alerts on. Says nothing about the permission.
     */
    public boolean isEnabled(UUID staff) {
        return !alertsOff.contains(staff);
    }

    /**
     * Drops the rate limit state of a player who left.
     */
    public void forget(UUID player) {
        lastAlert.remove(player);
    }
}
