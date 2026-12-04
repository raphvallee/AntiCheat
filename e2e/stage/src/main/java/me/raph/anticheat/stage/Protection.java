package me.raph.anticheat.stage;

import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerBucketFillEvent;
import org.bukkit.event.player.PlayerInteractEvent;

/**
 * Keeps the map as built: testers place and break blocks only where a zone allows it (the build yard), use buckets
 * only where a zone allows it, and cannot change blocks that are part of a course (trapdoors, beds, detectors).
 * Cancelled actions are ordinary server behaviour, the same as any protection plugin. Admins in creative mode can
 * edit anything.
 */
final class Protection implements Listener {

    private final Stage stage;

    Protection(Stage stage) {
        this.stage = stage;
    }

    private boolean editor(Player player) {
        return player.getGameMode() == GameMode.CREATIVE && player.hasPermission("stage.admin");
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        if (block.getWorld() != stage.world() || editor(event.getPlayer())) {
            return;
        }
        Zone zone = stage.zoneAt(block.getLocation().add(0.5, 0.5, 0.5));
        if (zone == null || !zone.allowsBreaking(block.getX(), block.getY(), block.getZ())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        Block block = event.getBlock();
        if (block.getWorld() != stage.world() || editor(event.getPlayer())) {
            return;
        }
        Zone zone = stage.zoneAt(block.getLocation().add(0.5, 0.5, 0.5));
        if (zone == null || !zone.allowsPlacing(block.getX(), block.getY(), block.getZ())) {
            event.setCancelled(true);
        }
    }

    /**
     * Jumping on farmland would turn the surfaces lane into dirt.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onTrample(PlayerInteractEvent event) {
        if (event.getAction() == Action.PHYSICAL && event.getClickedBlock() != null
                && event.getClickedBlock().getType() == Material.FARMLAND
                && event.getClickedBlock().getWorld() == stage.world()) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucket(PlayerBucketEmptyEvent event) {
        if (!bucketsAllowed(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        if (!bucketsAllowed(event.getPlayer(), event.getBlock())) {
            event.setCancelled(true);
        }
    }

    private boolean bucketsAllowed(Player player, Block block) {
        if (block.getWorld() != stage.world() || editor(player)) {
            return true;
        }
        Zone zone = stage.zoneAt(block.getLocation().add(0.5, 0.5, 0.5));
        return zone != null && zone.allowsBuckets();
    }

    /**
     * Right clicks that would change a course: opening trapdoors and gates, sleeping, flipping detectors.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent event) {
        Block block = event.getClickedBlock();
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || block == null || block.getWorld() != stage.world()
                || editor(event.getPlayer())) {
            return;
        }
        Material type = block.getType();
        if (Tag.TRAPDOORS.isTagged(type) || Tag.BEDS.isTagged(type) || type == Material.DAYLIGHT_DETECTOR
                || Tag.DOORS.isTagged(type) || type == Material.CAKE || type == Material.COMPARATOR
                || type == Material.REPEATER || Tag.FLOWER_POTS.isTagged(type)) {
            event.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
        }
    }

    /**
     * Explosions (the TNT bunker, wind charges) push players but never break the map.
     */
    @EventHandler(priority = EventPriority.LOW)
    public void onExplode(EntityExplodeEvent event) {
        if (event.getEntity().getWorld() == stage.world()) {
            event.blockList().clear();
        }
    }
}
