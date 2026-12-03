package me.raph.anticheat.gui;

import me.raph.anticheat.config.PluginConfig;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * Global settings, written to {@code config.yml} and applied at once.
 *
 * <pre>
 * row 1   one setting per slot, 10 to 16
 * row 2   reload 22
 * row 3   back 27
 * </pre>
 */
final class SettingsMenu extends Menu {

    private static final List<ToggleSetting> TOGGLES = List.of(
            new ToggleSetting("framework.setbacks", "Setbacks", Material.ENDER_PEARL,
                    List.of("Teleport cheaters back to their", "last legit position"),
                    config -> config.framework().setbacks()),
            new ToggleSetting("logging.file", "Violation log", Material.WRITABLE_BOOK,
                    List.of("Append every violation to", "violations.log"),
                    PluginConfig::logToFile));

    private static final List<NumberSetting> NUMBERS = List.of(
            new NumberSetting("alerts.cooldown-ms", "Alert cooldown", Material.BELL,
                    List.of("Minimum time between two alerts", "for the same player and check"),
                    config -> (double) config.alertCooldownMs(), 100, 0, 60_000, false, "ms", null),
            new NumberSetting("violation-decay.interval-seconds", "VL decay interval", Material.CLOCK,
                    List.of("How often every VL goes down"),
                    config -> (double) config.decayIntervalSeconds(), 1, 1, 3600, false, "s", null),
            new NumberSetting("violation-decay.amount", "VL decay amount", Material.SUGAR,
                    List.of("VL removed from every check", "at each decay"),
                    PluginConfig::decayAmount, 0.05, 0, 100, true, "VL", null),
            new NumberSetting("framework.packet-limit.max-per-second", "Packet limit", Material.HOPPER,
                    List.of("Packets a client may send per", "second before it is kicked"),
                    config -> (double) config.framework().maxPacketsPerSecond(), 100, 0, 100_000, false,
                    "per second", "no limit"),
            new NumberSetting("framework.transaction-timeout.seconds", "Transaction timeout", Material.RECOVERY_COMPASS,
                    List.of("Seconds a client may leave a", "transaction unanswered before", "it is kicked"),
                    config -> (double) config.framework().transactionTimeoutSeconds(), 5, 0, 3600, false, "s",
                    "never kick"));

    SettingsMenu(GuiManager gui, Player viewer) {
        super(gui, viewer, 4, "Settings");
    }

    private static String format(double value, boolean decimal) {
        return decimal ? String.format(Locale.ROOT, "%.2f", value) : String.valueOf((long) value);
    }

    @Override
    protected void draw() {
        PluginConfig config = gui.config();
        int slot = 10;
        for (ToggleSetting toggle : TOGGLES) {
            drawToggle(slot++, toggle, config);
        }
        for (NumberSetting number : NUMBERS) {
            drawNumber(slot++, number, config);
        }

        set(22, Icon.of(Material.KNOWLEDGE_BOOK).name("Reload config", Icon.ACCENT)
                    .lore("Re-read config.yml after editing", Icon.LABEL)
                    .lore("it by hand", Icon.LABEL)
                    .blank()
                    .action("Click", "to reload"),
                click -> {
                    clickSound();
                    viewer.performCommand("ac reload");
                });
        back(27, () -> new MainMenu(gui, viewer), "the control panel");
        border(Material.BLACK_STAINED_GLASS_PANE);
        fillEmpty(Material.GRAY_STAINED_GLASS_PANE);
    }

    private void drawToggle(int slot, ToggleSetting toggle, PluginConfig config) {
        boolean on = toggle.value().test(config);
        Icon icon = Icon.of(toggle.icon()).name(toggle.name(), on ? Icon.ON : Icon.OFF).glow(on);
        toggle.description().forEach(line -> icon.lore(line, Icon.LABEL));
        icon.blank()
            .stat("Now", on ? "on" : "off", on ? Icon.ON : Icon.OFF)
            .lore(toggle.path(), Icon.MUTED)
            .blank()
            .action("Click", on ? "to turn off" : "to turn on");
        set(slot, icon, click -> {
            boolean saved = gui.editConfig(viewer, "set " + toggle.path() + " to " + !on,
                    root -> root.set(toggle.path(), !on));
            if (saved) {
                toggleSound(!on);
            } else {
                denySound();
            }
        });
    }

    private void drawNumber(int slot, NumberSetting number, PluginConfig config) {
        double value = number.value().apply(config);
        String shown = value == 0.0 && number.zero() != null
                ? number.zero()
                : format(value, number.decimal()) + " " + number.unit();
        String step = format(number.step(), number.decimal());
        String bigStep = format(number.step() * 10, number.decimal());

        Icon icon = Icon.of(number.icon()).name(number.name(), Icon.ACCENT);
        number.description().forEach(line -> icon.lore(line, Icon.LABEL));
        icon.blank()
            .stat("Now", shown, NamedTextColor.WHITE)
            .lore(number.path(), Icon.MUTED);
        if (number.zero() != null) {
            icon.lore("0: " + number.zero(), Icon.MUTED);
        }
        icon.blank()
            .action("Left-click", "+" + step)
            .action("Right-click", "-" + step)
            .action("Shift", "for x10 (" + bigStep + ")");
        set(slot, icon, click -> adjust(number, value, click));
    }

    private void adjust(NumberSetting number, double current, ClickType click) {
        double delta = number.step() * (click.isShiftClick() ? 10 : 1) * (click.isRightClick() ? -1 : 1);
        double updated = Math.clamp(current + delta, number.min(), number.max());
        if (number.decimal()) {
            updated = Math.round(updated * 100.0) / 100.0;
        }
        if (updated == current) {
            denySound();
            return;
        }
        // Whole numbers stay whole in the file: a cast through a ternary would turn them into doubles.
        Object written;
        if (number.decimal()) {
            written = updated;
        } else {
            written = (long) updated;
        }
        boolean saved = gui.editConfig(viewer, "set " + number.path() + " to " + format(updated, number.decimal()),
                root -> root.set(number.path(), written));
        if (saved) {
            clickSound();
        } else {
            denySound();
        }
    }

    /**
     * A {@code true}/{@code false} setting.
     */
    private record ToggleSetting(String path, String name, Material icon, List<String> description,
                          Predicate<PluginConfig> value) {
    }

    /**
     * A number changed by {@code step} per click, {@code step * 10} with shift.
     *
     * @param zero what 0 means, or {@code null} when 0 is a normal value
     */
    private record NumberSetting(String path, String name, Material icon, List<String> description,
                          Function<PluginConfig, Double> value, double step, double min, double max,
                          boolean decimal, String unit, @Nullable String zero) {
    }
}
