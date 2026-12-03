package me.raph.anticheat.listener;

import me.raph.anticheat.gui.GuiManager;
import me.raph.anticheat.gui.Menu;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;

/**
 * Routes clicks in the anticheat menus to {@link GuiManager}. While a menu is open no item can move, in the menu or
 * in the player's own inventory below it.
 */
public final class MenuListener implements Listener {

    private final GuiManager gui;

    public MenuListener(GuiManager gui) {
        this.gui = gui;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        if (!(top.getHolder(false) instanceof Menu menu)) {
            return;
        }
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player) || event.getRawSlot() < 0 || event.getRawSlot() >= top.getSize()) {
            return;
        }
        gui.click(menu, event.getRawSlot(), event.getClick(), System.nanoTime());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof Menu) {
            event.setCancelled(true);
        }
    }
}
