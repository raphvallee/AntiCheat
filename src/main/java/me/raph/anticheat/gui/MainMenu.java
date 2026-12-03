package me.raph.anticheat.gui;

import me.raph.anticheat.Permissions;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * {@code /ac gui}: the hub. Links to the check list, the players and the settings, plus personal toggles.
 *
 * <pre>
 * row 0          header 4
 * row 2          checks 20, players 22, settings 24
 * row 4          alerts 38, bypass 40, reload 42
 * </pre>
 */
final class MainMenu extends Menu {

    MainMenu(GuiManager gui, Player viewer) {
        super(gui, viewer, 5, "Control panel");
    }

    private static String onOff(boolean on) {
        return on ? "on" : "off";
    }

    @Override
    public boolean live() {
        return true;
    }

    @Override
    protected void draw() {
        PluginConfig config = gui.config();
        int checks = gui.registry().entries().size();
        int enabled = 0;
        for (CheckRegistry.Entry entry : gui.registry().entries()) {
            if (config.check(entry.id()).enabled()) {
                enabled++;
            }
        }
        int tracked = 0;
        int flagged = 0;
        for (PlayerData data : gui.players().all()) {
            if (data.isRemoved()) {
                continue;
            }
            tracked++;
            if (data.checks().stream().anyMatch(check -> check.vl() > 0.0)) {
                flagged++;
            }
        }
        boolean alertsOn = viewer.hasPermission(Permissions.ALERTS) && gui.alerts().isEnabled(viewer.getUniqueId());

        set(4, Icon.of(Material.SHIELD).name("AntiCheat", Icon.ACCENT).glow(true)
                   .lore("Control panel", Icon.MUTED)
                   .blank()
                   .stat("Checks enabled", enabled + " / " + checks, enabled == checks ? Icon.ON : NamedTextColor.GOLD)
                   .stat("Players tracked", String.valueOf(tracked), NamedTextColor.WHITE)
                   .stat("Players with VL", String.valueOf(flagged), flagged == 0 ? Icon.ON : NamedTextColor.GOLD)
                   .stat("Setbacks", onOff(config.framework().setbacks()), config.framework().setbacks() ? Icon.ON : Icon.OFF)
                   .stat("Your alerts", onOff(alertsOn), alertsOn ? Icon.ON : Icon.OFF));

        set(20, Icon.of(Material.COMPASS).name("Checks", Icon.ACCENT)
                    .lore("Turn detections on and off", Icon.LABEL)
                    .lore("for everyone. Saved to config.yml", Icon.LABEL)
                    .blank()
                    .stat("Enabled", enabled + " / " + checks, enabled == checks ? Icon.ON : NamedTextColor.GOLD)
                    .blank()
                    .action("Click", "to open"),
                click -> {
                    clickSound();
                    open(new ChecksMenu(gui, viewer));
                });

        set(22, Icon.of(Material.PLAYER_HEAD).head(viewer).name("Players", Icon.ACCENT)
                    .lore("VL, ping and state of everyone", Icon.LABEL)
                    .lore("online, and live debugging", Icon.LABEL)
                    .blank()
                    .stat("Tracked", String.valueOf(tracked), NamedTextColor.WHITE)
                    .stat("With VL", String.valueOf(flagged), flagged == 0 ? Icon.ON : NamedTextColor.GOLD)
                    .blank()
                    .action("Click", "to open"),
                click -> {
                    clickSound();
                    open(new PlayersMenu(gui, viewer));
                });

        set(24, Icon.of(Material.COMPARATOR).name("Settings", Icon.ACCENT)
                    .lore("Setbacks, logging, VL decay,", Icon.LABEL)
                    .lore("alert cooldown and kick limits", Icon.LABEL)
                    .blank()
                    .action("Click", "to open"),
                click -> {
                    clickSound();
                    open(new SettingsMenu(gui, viewer));
                });

        if (viewer.hasPermission(Permissions.ALERTS)) {
            set(38, Icon.of(alertsOn ? Material.BELL : Material.GRAY_DYE)
                        .name("Alerts: " + onOff(alertsOn), alertsOn ? Icon.ON : Icon.OFF)
                        .lore("Your own alert messages", Icon.LABEL)
                        .blank()
                        .action("Click", alertsOn ? "to mute them" : "to receive them"),
                    click -> {
                        viewer.performCommand("ac alerts");
                        toggleSound(!alertsOn);
                    });
        }
        if (viewer.hasPermission(Permissions.BYPASS)) {
            PlayerData self = gui.players().get(viewer);
            boolean bypassing = self != null && self.isBypassing();
            set(40, Icon.of(bypassing ? Material.TOTEM_OF_UNDYING : Material.ARMOR_STAND)
                        .name("Bypass: " + onOff(bypassing), bypassing ? Icon.ON : Icon.OFF)
                        .glow(bypassing)
                        .lore("Never be punished. You still", Icon.LABEL)
                        .lore("flag, alert and get logged", Icon.LABEL)
                        .blank()
                        .action("Click", bypassing ? "to turn it off" : "to turn it on"),
                    click -> {
                        viewer.performCommand("ac bypass");
                        toggleSound(!bypassing);
                    });
        }
        set(42, Icon.of(Material.KNOWLEDGE_BOOK).name("Reload config", Icon.ACCENT)
                    .lore("Re-read config.yml after editing", Icon.LABEL)
                    .lore("it by hand", Icon.LABEL)
                    .blank()
                    .action("Click", "to reload"),
                click -> {
                    clickSound();
                    viewer.performCommand("ac reload");
                });

        fillEmpty(Material.BLACK_STAINED_GLASS_PANE);
    }
}
