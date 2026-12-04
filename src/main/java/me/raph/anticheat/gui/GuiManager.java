package me.raph.anticheat.gui;

import me.raph.anticheat.capture.CaptureManager;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.util.MainThread;
import me.raph.anticheat.violation.AlertManager;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * Entry point of the in game menus ({@code /ac gui}, {@code /ac checks}) and the services they act on.
 * Main thread only.
 */
public final class GuiManager {

    /**
     * Clicks closer together than this on one menu are ignored, so spam clicking cannot rewrite config.yml
     * every tick.
     */
    private static final long CLICK_COOLDOWN_NANOS = 150_000_000L;

    private final Plugin plugin;
    private final PlayerDataManager players;
    private final AlertManager alerts;
    private final ConfigManager config;
    private final CheckRegistry registry;
    private final CaptureManager capture;

    public GuiManager(Plugin plugin, PlayerDataManager players, AlertManager alerts, ConfigManager config,
                      CheckRegistry registry, CaptureManager capture) {
        this.plugin = plugin;
        this.players = players;
        this.alerts = alerts;
        this.config = config;
        this.registry = registry;
        this.capture = capture;
    }

    private static boolean isHandled(ClickType click) {
        return click == ClickType.LEFT || click == ClickType.RIGHT
                || click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT;
    }

    /**
     * Opens the main menu. Main thread, outside of an inventory event.
     */
    public void openMain(Player viewer) {
        new MainMenu(this, viewer).show();
    }

    /**
     * Opens the check list straight away. Main thread, outside of an inventory event.
     */
    public void openChecks(Player viewer) {
        new ChecksMenu(this, viewer).show();
    }

    /**
     * Opens {@code menu} on the next tick: opening an inventory from inside a click event is not safe.
     */
    void open(Menu menu) {
        MainThread.runNextTick(plugin, () -> {
            if (menu.viewer().isOnline()) {
                menu.show();
            }
        });
    }

    /**
     * Closes the viewer's menu on the next tick, then runs {@code then}.
     */
    void close(Player viewer, Runnable then) {
        MainThread.runNextTick(plugin, () -> {
            viewer.closeInventory();
            then.run();
        });
    }

    /**
     * A click in the top inventory of {@code menu}, from {@code listener/MenuListener}.
     */
    public void click(Menu menu, int slot, ClickType click, long nowNanos) {
        // Middle click (pick block) acts as a left click.
        if (click == ClickType.MIDDLE) {
            click = ClickType.LEFT;
        }
        if (!isHandled(click) || !menu.acceptClick(nowNanos, CLICK_COOLDOWN_NANOS)) {
            return;
        }
        menu.click(slot, click);
        if (isOpen(menu)) {
            menu.render();
        }
    }

    private boolean isOpen(Menu menu) {
        return menu.viewer().getOpenInventory().getTopInventory().getHolder(false) == menu;
    }

    /**
     * Every menu open right now.
     */
    private List<Menu> openMenus() {
        List<Menu> menus = new ArrayList<>();
        for (Player player : plugin.getServer().getOnlinePlayers()) {
            if (player.getOpenInventory().getTopInventory().getHolder(false) instanceof Menu menu) {
                menus.add(menu);
            }
        }
        return menus;
    }

    /**
     * Every second: redraws the menus showing live values.
     */
    public void tick() {
        for (Menu menu : openMenus()) {
            if (menu.live()) {
                menu.render();
            }
        }
    }

    /**
     * Redraws every open menu, so everyone sees a change made by someone else.
     */
    void refreshAll() {
        openMenus().forEach(Menu::render);
    }

    /**
     * Closes every open menu. On disable, since their items would stop working.
     */
    public void closeAll() {
        for (Menu menu : openMenus()) {
            menu.viewer().closeInventory();
        }
    }

    /**
     * Writes a change to {@code config.yml}, reloads it, applies it to every tracked player and redraws every open
     * menu. Logged to the console with who did it.
     *
     * @param what what changed, for the console, for example {@code "disabled SpeedA"}
     * @return whether the change was saved; the viewer is told why when it was not
     */
    boolean editConfig(Player viewer, String what, Consumer<ConfigurationSection> change) {
        PluginConfig reloaded;
        try {
            reloaded = config.edit(change);
        } catch (ConfigManager.ConfigException e) {
            viewer.sendMessage(Component.text("Nothing changed. ", NamedTextColor.RED)
                                        .append(Component.text(e.getMessage(), NamedTextColor.GRAY)));
            return false;
        }
        for (PlayerData data : players.all()) {
            data.applyConfig(reloaded, config.yaml());
        }
        plugin.getSLF4JLogger().info("{} {} from the menu", viewer.getName(), what);
        refreshAll();
        return true;
    }

    Plugin plugin() {
        return plugin;
    }

    PlayerDataManager players() {
        return players;
    }

    CaptureManager capture() {
        return capture;
    }

    AlertManager alerts() {
        return alerts;
    }

    PluginConfig config() {
        return config.get();
    }

    CheckRegistry registry() {
        return registry;
    }
}
