package me.raph.anticheat.gui;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.config.CheckConfig;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.data.PlayerData;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code /ac checks}: every check, click one to turn it on or off for everyone. Changes are written to
 * {@code checks.<id>.enabled} in {@code config.yml} and apply at once.
 *
 * <pre>
 * row 0   category tabs: all 2, then one per category from 3
 * row 1-4 checks
 * row 5   back 45, enable shown 47, pages 48-50, disable shown 51
 * </pre>
 */
final class ChecksMenu extends PagedMenu<CheckRegistry.Entry> {

    private static final int MAX_COMMAND_LENGTH = 34;

    private @Nullable CheckCategory filter;

    ChecksMenu(GuiManager gui, Player viewer) {
        super(gui, viewer, "Checks");
    }

    static String label(CheckCategory category) {
        String name = category.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(name.charAt(0)) + name.substring(1);
    }

    static Material icon(CheckCategory category) {
        return switch (category) {
            case MOVEMENT -> Material.FEATHER;
            case COMBAT -> Material.BOW;
            case PLAYER -> Material.LEATHER_CHESTPLATE;
            case PACKET -> Material.OBSERVER;
        };
    }

    private static String shorten(String text) {
        return text.length() <= MAX_COMMAND_LENGTH ? text : text.substring(0, MAX_COMMAND_LENGTH - 3) + "...";
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.1f", value);
    }

    @Override
    public boolean live() {
        return true;
    }

    private boolean enabled(CheckRegistry.Entry entry) {
        return gui.config().check(entry.id()).enabled();
    }

    private List<CheckRegistry.Entry> inCategory(@Nullable CheckCategory category) {
        return gui.registry().entries().stream()
                  .filter(entry -> category == null || entry.info().category() == category)
                  .toList();
    }

    @Override
    protected List<CheckRegistry.Entry> entries() {
        return inCategory(filter);
    }

    @Override
    protected Icon icon(CheckRegistry.Entry entry) {
        CheckInfo info = entry.info();
        CheckConfig config = gui.config().check(entry.id());
        boolean on = config.enabled();

        Icon icon = Icon.of(on ? Material.LIME_DYE : Material.GRAY_DYE)
                        .name(entry.id(), on ? Icon.ON : Icon.OFF)
                        .lore(info.description(), Icon.LABEL)
                        .blank()
                        .stat("Status", on ? "enabled" : "disabled", on ? Icon.ON : Icon.OFF)
                        .stat("Category", label(info.category()), NamedTextColor.WHITE);
        if (info.experimental()) {
            icon.lore("Experimental: alerts only, never punishes", NamedTextColor.GOLD);
        }

        if (config.punishments().isEmpty()) {
            icon.stat("Punishments", "none", Icon.MUTED);
        } else {
            icon.lore("Punishments:", Icon.LABEL);
            for (Map.Entry<Integer, List<String>> step : config.punishments().entrySet()) {
                for (String command : step.getValue()) {
                    icon.lore("  VL " + step.getKey() + ": " + shorten(command), Icon.MUTED);
                }
            }
        }

        int flagging = 0;
        int failed = 0;
        String top = null;
        double topVl = 0.0;
        for (PlayerData data : gui.players().all()) {
            Check check = data.check(entry.id());
            if (check == null || data.isRemoved()) {
                continue;
            }
            if (check.hasFailed()) {
                failed++;
            }
            if (check.vl() > 0.0) {
                flagging++;
                if (check.vl() > topVl) {
                    topVl = check.vl();
                    top = data.name();
                }
            }
        }
        icon.blank().stat("Players with VL", String.valueOf(flagging), flagging == 0 ? Icon.ON : NamedTextColor.GOLD);
        if (top != null) {
            icon.stat("Highest", top + " (" + format(topVl) + ")", NamedTextColor.GOLD);
        }
        if (failed > 0) {
            icon.stat("Crashed for", failed + (failed == 1 ? " player" : " players") + ", see console", Icon.OFF);
        }
        return icon.blank().action("Click", on ? "to disable for everyone" : "to enable for everyone");
    }

    @Override
    protected void onClick(CheckRegistry.Entry entry, ClickType click) {
        setEnabled(List.of(entry), !enabled(entry));
    }

    @Override
    protected Icon empty() {
        return Icon.of(Material.BARRIER).name("No check in this category", Icon.OFF);
    }

    @Override
    protected void drawHeader() {
        tab(2, null);
        int slot = 3;
        for (CheckCategory category : CheckCategory.values()) {
            tab(slot++, category);
        }
    }

    private void tab(int slot, @Nullable CheckCategory category) {
        List<CheckRegistry.Entry> entries = inCategory(category);
        long on = entries.stream().filter(this::enabled).count();
        boolean selected = filter == category;
        boolean allOn = on == entries.size();
        String name = category == null ? "All checks" : label(category);

        Icon icon = Icon.of(category == null ? Material.NETHER_STAR : icon(category))
                        .name(name, selected ? Icon.ACCENT : NamedTextColor.WHITE)
                        .glow(selected)
                        .stat("Enabled", on + " / " + entries.size(), allOn ? Icon.ON : NamedTextColor.GOLD)
                        .blank();
        if (selected) {
            icon.lore("Showing", Icon.ACCENT);
        } else {
            icon.action("Left-click", "to show");
        }
        if (!entries.isEmpty()) {
            icon.action("Right-click", allOn ? "to disable all" : "to enable all");
        }
        set(slot, icon, click -> {
            if (click.isRightClick()) {
                if (!entries.isEmpty()) {
                    setEnabled(entries, !allOn);
                }
                return;
            }
            filter = category;
            clickSound();
        });
    }

    @Override
    protected void describe(Icon info, List<CheckRegistry.Entry> entries) {
        long on = entries.stream().filter(this::enabled).count();
        info.stat("Shown", String.valueOf(entries.size()), NamedTextColor.WHITE)
            .stat("Enabled", on + " / " + entries.size(), on == entries.size() ? Icon.ON : NamedTextColor.GOLD);
    }

    @Override
    protected void drawFooter() {
        List<CheckRegistry.Entry> shown = entries();
        if (shown.isEmpty()) {
            return;
        }
        set(FOOTER + 2, Icon.of(Material.LIME_CONCRETE).name("Enable all shown", Icon.ON)
                            .lore(shown.size() + (shown.size() == 1 ? " check" : " checks"), Icon.MUTED),
                click -> setEnabled(shown, true));
        set(FOOTER + 6, Icon.of(Material.RED_CONCRETE).name("Disable all shown", Icon.OFF)
                            .lore(shown.size() + (shown.size() == 1 ? " check" : " checks"), Icon.MUTED),
                click -> setEnabled(shown, false));
    }

    @Override
    protected Menu parent() {
        return new MainMenu(gui, viewer);
    }

    @Override
    protected String parentName() {
        return "the control panel";
    }

    /**
     * Writes {@code checks.<id>.enabled} for every entry that is not already in that state.
     */
    private void setEnabled(List<CheckRegistry.Entry> entries, boolean on) {
        List<String> ids = entries.stream().filter(entry -> enabled(entry) != on).map(CheckRegistry.Entry::id).toList();
        if (ids.isEmpty()) {
            clickSound();
            return;
        }
        String what = (on ? "enabled " : "disabled ") + String.join(", ", ids);
        boolean saved = gui.editConfig(viewer, what, root -> {
            for (String id : ids) {
                root.set(ConfigManager.checkPath(root, id) + ".enabled", on);
            }
        });
        if (saved) {
            toggleSound(on);
        } else {
            denySound();
        }
    }
}
