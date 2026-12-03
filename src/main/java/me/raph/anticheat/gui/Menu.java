package me.raph.anticheat.gui;

import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.jspecify.annotations.Nullable;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * One chest menu shown to one player. Subclasses draw their items in {@link #draw()} with {@link #set}; the menu
 * redraws after every click, after every config change made from any menu, and every second when {@link #live()}.
 * Only slots whose item changed are sent to the client, so a redraw does not flicker.
 *
 * <p>Main thread only. Clicks reach {@link #click} through {@code listener/MenuListener}.
 */
public abstract class Menu implements InventoryHolder {

    private static final Sound CLICK = Sound.sound(Key.key("minecraft:ui.button.click"), Sound.Source.MASTER, 0.4f, 1.0f);
    private static final Sound ENABLE = Sound.sound(Key.key("minecraft:block.note_block.pling"), Sound.Source.MASTER, 0.5f, 1.6f);
    private static final Sound DISABLE = Sound.sound(Key.key("minecraft:block.note_block.pling"), Sound.Source.MASTER, 0.5f, 0.7f);
    private static final Sound DENY = Sound.sound(Key.key("minecraft:block.note_block.bass"), Sound.Source.MASTER, 0.5f, 0.6f);

    protected final GuiManager gui;
    protected final Player viewer;
    private final Component title;
    private @Nullable Inventory inventory;
    private final ItemStack[] next;
    private final Map<Integer, Action> actions = new HashMap<>();
    private boolean clicked;
    private long lastClickNanos;

    protected Menu(GuiManager gui, Player viewer, int rows, String title) {
        this.gui = gui;
        this.viewer = viewer;
        this.title = title(title);
        this.next = new ItemStack[rows * 9];
    }

    private static Component title(String page) {
        return Component.text("AntiCheat", NamedTextColor.DARK_RED, TextDecoration.BOLD)
                        .append(Component.text(" » ", NamedTextColor.DARK_GRAY).decoration(TextDecoration.BOLD, false))
                        .append(Component.text(page, NamedTextColor.DARK_GRAY).decoration(TextDecoration.BOLD, false));
    }

    /**
     * Fills the menu with {@link #set}. Called on every redraw, starting from an empty menu.
     */
    protected abstract void draw();

    /**
     * Whether the menu shows values that change on their own (VL, ping) and is redrawn every second.
     */
    public boolean live() {
        return false;
    }

    public final Player viewer() {
        return viewer;
    }

    public final int size() {
        return next.length;
    }

    @Override
    public final Inventory getInventory() {
        // Created on first use, not in the constructor, so the holder is fully built when the server sees it.
        if (inventory == null) {
            inventory = gui.plugin().getServer().createInventory(this, next.length, title);
        }
        return inventory;
    }

    /**
     * Draws the menu and shows it. Main thread, outside of an inventory event.
     */
    final void show() {
        render();
        viewer.openInventory(getInventory());
    }

    /**
     * Redraws the menu, sending only the slots that changed.
     */
    public final void render() {
        Arrays.fill(next, null);
        actions.clear();
        draw();
        Inventory inventory = getInventory();
        for (int slot = 0; slot < next.length; slot++) {
            if (!Objects.equals(inventory.getItem(slot), next[slot])) {
                inventory.setItem(slot, next[slot]);
            }
        }
    }

    /**
     * Whether a click at {@code nowNanos} is far enough from the last accepted one. Records it when it is.
     */
    final boolean acceptClick(long nowNanos, long cooldownNanos) {
        if (clicked && nowNanos - lastClickNanos < cooldownNanos) {
            return false;
        }
        clicked = true;
        lastClickNanos = nowNanos;
        return true;
    }

    final void click(int slot, ClickType click) {
        Action action = actions.get(slot);
        if (action != null) {
            action.run(click);
        }
    }

    protected final void set(int slot, ItemStack item) {
        next[slot] = item;
        actions.remove(slot);
    }

    protected final void set(int slot, ItemStack item, Action action) {
        next[slot] = item;
        actions.put(slot, action);
    }

    protected final void set(int slot, Icon icon) {
        set(slot, icon.build());
    }

    protected final void set(int slot, Icon icon, Action action) {
        set(slot, icon.build(), action);
    }

    /**
     * Puts {@code pane} in every slot that is still empty.
     */
    protected final void fillEmpty(Material pane) {
        ItemStack filler = Icon.filler(pane);
        for (int slot = 0; slot < next.length; slot++) {
            if (next[slot] == null) {
                next[slot] = filler;
            }
        }
    }

    /**
     * Puts {@code pane} in the empty slots of the outer ring of the menu.
     */
    protected final void border(Material pane) {
        ItemStack filler = Icon.filler(pane);
        int rows = next.length / 9;
        for (int slot = 0; slot < next.length; slot++) {
            int row = slot / 9;
            int column = slot % 9;
            if (next[slot] == null && (row == 0 || row == rows - 1 || column == 0 || column == 8)) {
                next[slot] = filler;
            }
        }
    }

    /**
     * Opens {@code menu} in place of this one.
     */
    protected final void open(Menu menu) {
        gui.open(menu);
    }

    /**
     * A back arrow to the menu {@code target} builds.
     */
    protected final void back(int slot, Supplier<Menu> target, String label) {
        set(slot, Icon.of(Material.ARROW).name("Back", Icon.ACCENT).lore("To " + label, Icon.MUTED),
                click -> {
                    clickSound();
                    open(target.get());
                });
    }

    protected final void clickSound() {
        viewer.playSound(CLICK);
    }

    protected final void toggleSound(boolean on) {
        viewer.playSound(on ? ENABLE : DISABLE);
    }

    protected final void denySound() {
        viewer.playSound(DENY);
    }

    /**
     * What a click on a slot does. Only left and right clicks, with or without shift, reach it.
     */
    @FunctionalInterface
    public interface Action {
        void run(ClickType click);
    }
}
