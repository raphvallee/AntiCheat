package me.raph.anticheat.server;

import com.github.retrooper.packetevents.protocol.item.ItemStack;
import io.github.retrooper.packetevents.util.SpigotConversionUtil;
import me.raph.anticheat.client.ClientInventory;
import me.raph.anticheat.update.Vec3;
import me.raph.anticheat.util.LocationUtil;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The live side of {@link Answers}: every Bukkit read the pipeline makes. Main thread only. Only called from the
 * suppliers given to {@link ServerView#answer}, so a replay never runs any of it.
 */
public final class BukkitProbes {

    public static final double DEFAULT_MOVEMENT_SPEED = 0.1;

    private BukkitProbes() {
    }

    /**
     * The player as their data is created. Null safe: test players answer {@code null} or 0 to everything.
     */
    public static Probes.JoinState join(Player player) {
        GameMode mode = player.getGameMode();
        List<Probes.Effect> effects = new ArrayList<>();
        Collection<PotionEffect> active = player.getActivePotionEffects();
        if (active != null) {
            for (PotionEffect effect : active) {
                effects.add(new Probes.Effect(effect.getType().getKey().toString(), effect.getAmplifier(),
                        effect.getDuration()));
            }
        }
        PlayerInventory inventory = player.getInventory();
        return new Probes.JoinState(player.getEntityId(), mode, player.isFlying(), player.getAllowFlight(),
                player.getFlySpeed() / 2f, player.getWalkSpeed() / 2f, (float) player.getHealth(),
                player.getFoodLevel(), player.getSaturation(), player.getPose(), player.isSneaking(),
                player.isSprinting(), player.isGliding(), effects, player.getClientBrandName(),
                inventory == null ? 0 : inventory.getHeldItemSlot(), items(inventory));
    }

    private static Map<Integer, ItemStack> items(@Nullable PlayerInventory inventory) {
        Map<Integer, ItemStack> items = new HashMap<>();
        if (inventory == null) {
            return items;
        }
        for (int index = 0; index <= 40; index++) {
            org.bukkit.inventory.ItemStack item = inventory.getItem(index);
            int slot = ClientInventory.windowSlot(index);
            if (item != null && !item.getType().isAir() && slot >= 0) {
                try {
                    items.put(slot, SpigotConversionUtil.fromBukkitItemStack(item));
                } catch (RuntimeException ignored) {
                    // Unconvertible item: the slot stays empty until the server sends it.
                }
            }
        }
        return items;
    }

    public static Probes.LiveState live(Player player) {
        GameMode mode = player.getGameMode();
        return new Probes.LiveState(mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR, player.isFlying(),
                player.isGliding(), player.isInsideVehicle(), player.isSwimming(), player.isRiptiding());
    }

    /**
     * What the server world says about the player standing at {@code to}.
     */
    @SuppressWarnings("deprecation") // Entity#isInBubbleColumn, kept as a backup of the block scan.
    public static Probes.MoveProbe move(Player player, Vec3 to) {
        World world = player.getWorld();
        double width = player.getWidth();
        double height = player.getHeight();
        Location at = new Location(world, to.x(), to.y(), to.z());
        LocationUtil.Surroundings around = LocationUtil.scan(world, at, width, height);
        boolean liquid = around.liquid() || player.isInWater() || player.isInLava() || player.isInBubbleColumn();
        boolean climbable = around.climbable() || player.isClimbing();
        boolean web = around.web() || player.isInPowderedSnow();
        return new Probes.MoveProbe(
                LocationUtil.isOnGround(world, at, width),
                around.ice(), around.soulSand(), around.step(), liquid, climbable, web, around.bounce(),
                LocationUtil.isHeadBlocked(world, at, width, height),
                player.hasPotionEffect(PotionEffectType.LEVITATION),
                player.hasPotionEffect(PotionEffectType.SLOW_FALLING),
                level(player, PotionEffectType.SPEED),
                level(player, PotionEffectType.JUMP_BOOST),
                movementSpeed(player));
    }

    private static int level(Player player, PotionEffectType type) {
        PotionEffect effect = player.getPotionEffect(type);
        return effect == null ? 0 : effect.getAmplifier() + 1;
    }

    private static double movementSpeed(Player player) {
        AttributeInstance attribute = player.getAttribute(Attribute.MOVEMENT_SPEED);
        return attribute == null ? DEFAULT_MOVEMENT_SPEED : attribute.getValue();
    }

    /**
     * A server attribute value of the player by key, 0 when unknown.
     */
    public static double attribute(Player player, String key) {
        NamespacedKey namespaced = NamespacedKey.fromString(key);
        if (namespaced == null) {
            return 0.0;
        }
        Attribute attribute;
        try {
            attribute = org.bukkit.Registry.ATTRIBUTE.get(namespaced);
        } catch (RuntimeException e) {
            return 0.0;
        }
        AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
        return instance == null ? 0.0 : instance.getValue();
    }

    /**
     * Size of an entity of the player's world, {@code null} when the server does not know it.
     */
    public static Probes.@Nullable EntitySize entitySize(Player player, int entityId) {
        World world = player.getWorld();
        if (world == null) {
            return null;
        }
        Entity entity;
        try {
            entity = SpigotConversionUtil.getEntityById(world, entityId);
        } catch (RuntimeException e) {
            return null;
        }
        return entity == null ? null : new Probes.EntitySize(entity.getWidth(), entity.getHeight());
    }

    /**
     * A block of the player's world, {@code null} when its chunk is not loaded.
     */
    public static org.bukkit.block.data.@Nullable BlockData block(Player player, int x, int y, int z) {
        World world = player.getWorld();
        if (world != null && world.isChunkLoaded(x >> 4, z >> 4)) {
            return world.getBlockData(x, y, z);
        }
        return null;
    }
}
