package me.raph.anticheat.client;

import com.github.retrooper.packetevents.protocol.item.ItemStack;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import me.raph.anticheat.latency.Compensated;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.network.ServerPacket;
import org.bukkit.Material;
import org.bukkit.inventory.EquipmentSlot;
import org.jspecify.annotations.Nullable;

import java.util.List;

/**
 * The player's inventory as the client sees it: held slot, open window and the content of their own inventory as
 * the server last sent it.
 *
 * <p>Slot numbers are the ones of the player inventory window: 0 crafting result, 1 to 4 crafting grid, 5 to 8
 * armor (head to feet), 9 to 35 main inventory, 36 to 44 hotbar, 45 off hand.
 *
 * <p>Limits: clicks change slots on the client before the server answers, and since 1.21.5 the click packet only
 * carries hashes of the items, so the content here is the server's view as received by the client, not the
 * client's own prediction of its clicks. The held slot and open window are exact. Main thread only.
 */
public final class ClientInventory {

    public static final int PLAYER_WINDOW = 0;
    public static final int SLOTS = 46;
    public static final int HOTBAR_START = 36;
    public static final int OFF_HAND = 45;

    private final TransactionTracker latency;
    private final @Nullable ItemStack[] slots = new ItemStack[SLOTS];
    private final org.bukkit.inventory.ItemStack[] bukkitSlots = new org.bukkit.inventory.ItemStack[SLOTS];
    private final Compensated<Integer> heldSlot;
    private final Compensated<Integer> openWindow;
    private int openMenuType = -1;
    private int stateId;
    /**
     * Empty slots are {@code null} here: {@code ItemStack.EMPTY} needs a running PacketEvents, so it is only touched
     * when a check reads a slot.
     */
    private @Nullable ItemStack carried;

    public ClientInventory(TransactionTracker latency, int initialHeldSlot) {
        this.latency = latency;
        this.heldSlot = latency.compensated(initialHeldSlot);
        this.openWindow = latency.compensated(PLAYER_WINDOW);
    }

    /**
     * Window slot of an inventory index as used by the "set player inventory" packet (0 to 8 hotbar, 9 to 35 main,
     * 36 to 39 armor feet to head, 40 off hand). -1 when out of range.
     */
    static int windowSlot(int inventoryIndex) {
        if (inventoryIndex >= 0 && inventoryIndex <= 8) {
            return HOTBAR_START + inventoryIndex;
        }
        if (inventoryIndex >= 9 && inventoryIndex <= 35) {
            return inventoryIndex;
        }
        if (inventoryIndex >= 36 && inventoryIndex <= 39) {
            return 8 - (inventoryIndex - 36);
        }
        return inventoryIndex == 40 ? OFF_HAND : -1;
    }

    // ---------------------------------------------------------------- queries

    /**
     * Selected hotbar slot, 0 to 8. The client changes it itself, so {@link Compensated#confirmed()} is exact except
     * right after the server forced a slot.
     */
    public Compensated<Integer> heldSlot() {
        return heldSlot;
    }

    /**
     * Id of the open window, 0 when none (the player's own inventory cannot be seen: the client does not tell the
     * server when it opens it).
     */
    public Compensated<Integer> openWindow() {
        return openWindow;
    }

    public boolean isContainerOpen() {
        return openWindow.confirmed() != PLAYER_WINDOW;
    }

    /**
     * Registry id of the open menu type, -1 for a horse inventory or when none is open.
     */
    public int openMenuType() {
        return openMenuType;
    }

    /**
     * Last state id the server sent for the inventory.
     */
    public int stateId() {
        return stateId;
    }

    /**
     * Item in a window slot of the player inventory, as a PacketEvents item stack (cheap).
     */
    public ItemStack rawSlot(int slot) {
        ItemStack item = slot >= 0 && slot < SLOTS ? slots[slot] : null;
        return item == null ? ItemStack.EMPTY : item;
    }

    /**
     * Item in a window slot of the player inventory, as a Bukkit item stack (converted once per change).
     */
    public org.bukkit.inventory.ItemStack slot(int slot) {
        if (slot < 0 || slot >= SLOTS) {
            return new org.bukkit.inventory.ItemStack(Material.AIR);
        }
        org.bukkit.inventory.ItemStack converted = bukkitSlots[slot];
        if (converted == null) {
            converted = convert(slots[slot]);
            bukkitSlots[slot] = converted;
        }
        return converted.clone();
    }

    /**
     * Item in the main hand (held hotbar slot) or the off hand.
     */
    public org.bukkit.inventory.ItemStack itemInHand(EquipmentSlot hand) {
        return slot(hand == EquipmentSlot.OFF_HAND ? OFF_HAND : HOTBAR_START + heldSlot.confirmed());
    }

    public Material typeInHand(EquipmentSlot hand) {
        int slot = hand == EquipmentSlot.OFF_HAND ? OFF_HAND : HOTBAR_START + heldSlot.confirmed();
        ItemStack raw = slot >= 0 && slot < SLOTS ? slots[slot] : null;
        return raw == null || raw.isEmpty() ? Material.AIR : itemInHand(hand).getType();
    }

    /**
     * Item on the cursor, as the server last sent it.
     */
    public ItemStack carried() {
        return carried == null ? ItemStack.EMPTY : carried;
    }

    private static org.bukkit.inventory.ItemStack convert(ItemStack item) {
        if (item == null || item.isEmpty()) {
            return new org.bukkit.inventory.ItemStack(Material.AIR);
        }
        try {
            return SpigotConversionUtil.toBukkitItemStack(item);
        } catch (RuntimeException e) {
            return new org.bukkit.inventory.ItemStack(Material.AIR);
        }
    }

    // ---------------------------------------------------------------- updates

    /**
     * Starts from the server inventory, for a player whose inventory packets were sent before the anticheat saw
     * them (plugin reload). Packets captured later override it.
     */
    void seed(org.bukkit.inventory.@Nullable PlayerInventory inventory) {
        if (inventory == null) {
            return;
        }
        for (int index = 0; index <= 40; index++) {
            org.bukkit.inventory.ItemStack item = inventory.getItem(index);
            if (item != null && !item.getType().isAir()) {
                try {
                    put(windowSlot(index), SpigotConversionUtil.fromBukkitItemStack(item));
                } catch (RuntimeException ignored) {
                    // Unconvertible item: the slot stays empty until the server sends it.
                }
            }
        }
    }

    void clientHeldSlot(int slot) {
        if (slot >= 0 && slot <= 8) {
            heldSlot.setNow(slot);
        }
    }

    void serverHeldSlot(int slot) {
        heldSlot.set(slot);
    }

    void clientCloseWindow() {
        openWindow.setNow(PLAYER_WINDOW);
        openMenuType = -1;
    }

    void serverOpenWindow(ServerPacket.OpenWindow packet) {
        openWindow.set(packet.windowId());
        latency.afterConfirmed(() -> openMenuType = packet.menuType());
    }

    void serverCloseWindow() {
        openWindow.set(PLAYER_WINDOW);
        latency.afterConfirmed(() -> openMenuType = -1);
    }

    void windowItems(ServerPacket.WindowItems packet) {
        if (packet.windowId() != PLAYER_WINDOW) {
            return;
        }
        List<ItemStack> items = packet.items();
        latency.afterConfirmed(() -> {
            stateId = packet.stateId();
            for (int i = 0; i < SLOTS && i < items.size(); i++) {
                put(i, items.get(i));
            }
            if (packet.carried() != null) {
                carried = packet.carried();
            }
        });
    }

    void setSlot(ServerPacket.SetSlot packet) {
        int window = packet.windowId();
        int slot = packet.slot();
        if (window == -1 && slot == -1) {
            latency.afterConfirmed(() -> carried = packet.item());
            return;
        }
        int target = window == PLAYER_WINDOW ? slot : window == -2 ? windowSlot(slot) : -1;
        if (target < 0) {
            return;
        }
        latency.afterConfirmed(() -> {
            stateId = packet.stateId();
            put(target, packet.item());
        });
    }

    void setPlayerSlot(ServerPacket.SetPlayerSlot packet) {
        int target = windowSlot(packet.slot());
        if (target >= 0) {
            latency.afterConfirmed(() -> put(target, packet.item()));
        }
    }

    void setCursor(ServerPacket.SetCursor packet) {
        latency.afterConfirmed(() -> carried = packet.item());
    }

    private void put(int slot, ItemStack item) {
        if (slot >= 0 && slot < SLOTS) {
            slots[slot] = item;
            bukkitSlots[slot] = null;
        }
    }
}
