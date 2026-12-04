package me.raph.anticheat.stage.zone;

import me.raph.anticheat.stage.Box;
import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Pad;
import me.raph.anticheat.stage.Station;
import me.raph.anticheat.stage.Task;
import me.raph.anticheat.stage.Zone;
import me.raph.anticheat.stage.Tester;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.entity.WindCharge;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerRiptideEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.List;

/**
 * Launch pad (catalog SD-04 to SD-08, SD-13): things that push the player from the server side. A slime launcher
 * and a piston that fire when you stand still on them, two jump pads (stage velocity), wind charges, a TNT bunker
 * (with Resistance) and a riptide pool.
 */
public final class LaunchZone extends Zone implements Listener {

    static final int STAND_TICKS = 20;
    static final int FIRE_COOLDOWN_TICKS = 60;
    static final int LAUNCHER_X = 10;
    static final int LAUNCHER_Z = -6;
    static final int PUSHER_X = 10;
    static final int PUSHER_Z = 0;

    private NamespacedKey tntKey;

    /**
     * Per tester: how long they stood on a launcher, and what a firing should be followed by.
     */
    static final class Launch {
        int standing;
        int cooldown;
        int watching;
        String task = "";
        double fromX;
        double fromY;
    }

    public LaunchZone() {
        super("launch", "Launch pad");
    }

    @Override
    protected void define() {
        tntKey = new NamespacedKey(stage.plugin(), "bunker-tnt");
        stations.add(Station.area("launcher", "Slime launcher", Box.of(LAUNCHER_X - 2, -1, LAUNCHER_Z - 2,
                LAUNCHER_X + 2, 30, LAUNCHER_Z + 2)));
        stations.add(Station.area("pusher", "Piston", Box.of(PUSHER_X - 1, -1, PUSHER_Z - 1, PUSHER_X + 4, 4,
                PUSHER_Z + 1)));
        stations.add(Station.area("jump-pads", "Jump pads", Box.of(8, -1, 4, 30, 30, 8)));
        stations.add(Station.area("wind", "Wind charge range", Box.of(20, -1, -8, 30, 30, -2)));
        stations.add(Station.area("bunker", "TNT bunker", Box.of(36, -1, -3, 42, 4, 3)));
        stations.add(Station.area("riptide", "Riptide pool", Box.of(46, -3, -3, 52, 40, 3)));

        pads.add(new Pad(10, 0, 6, Material.LIGHT_WEIGHTED_PRESSURE_PLATE, Material.EMERALD_BLOCK,
                "Jump pad\n(forward)", player -> {
            player.setVelocity(new Vector(1.6, 0.9, 0.0));
            stage.progress(player, this, "jump-pads", "forward");
        }));
        pads.add(new Pad(16, 0, 6, Material.LIGHT_WEIGHTED_PRESSURE_PLATE, Material.EMERALD_BLOCK,
                "Jump pad\n(up)", player -> {
            player.setVelocity(new Vector(0.0, 1.6, 0.0));
            stage.progress(player, this, "jump-pads", "up");
        }));
        pads.add(new Pad(39, 0, 0, Material.STONE_PRESSURE_PLATE, Material.OBSIDIAN, "", this::primeTnt));

        tasks.add(Task.once("slime-launch", "Ride the slime launcher"));
        tasks.add(Task.once("piston-push", "Get pushed by the piston"));
        tasks.add(Task.counted("jump-pads", "Use both jump pads", 2));
        tasks.add(Task.once("wind-jump", "Wind-charge jump"));
        tasks.add(Task.once("tnt", "Take a TNT blast (bunker)"));
        tasks.add(Task.once("riptide", "Riptide out of the pool"));
    }

    @Override
    public Box bounds() {
        return Box.of(-6, -5, -12, 58, 40, 12);
    }

    @Override
    protected void build(Build build) {
        build.fill(6, -1, -10, 56, -1, 10, Material.STONE);

        // Slime launcher: a sticky piston under a slime block flush with the floor.
        build.set(LAUNCHER_X, -2, LAUNCHER_Z, "sticky_piston[facing=up,extended=false]");
        build.set(LAUNCHER_X, -1, LAUNCHER_Z, Material.SLIME_BLOCK);
        build.sign(LAUNCHER_X - 1, 0, LAUNCHER_Z - 1, BlockFace.WEST, "Slime launcher", "Stand still on", "the slime");

        // Piston pusher: two pistons facing east, the player stands in front.
        build.set(PUSHER_X - 1, 0, PUSHER_Z, "piston[facing=east,extended=false]");
        build.set(PUSHER_X - 1, 1, PUSHER_Z, "piston[facing=east,extended=false]");
        build.set(PUSHER_X, -1, PUSHER_Z, Material.LIME_CONCRETE);
        build.sign(PUSHER_X, 0, PUSHER_Z - 1, BlockFace.WEST, "Piston", "Stand still on", "the lime block");

        build.sign(20, 0, -8, BlockFace.WEST, "Wind charges", "Throw one at", "your feet");

        // TNT bunker with Resistance from its pad.
        build.fill(36, 0, -3, 42, 4, 3, Material.OBSIDIAN);
        build.fill(37, 0, -2, 41, 3, 2, Material.AIR);
        build.fill(36, 0, 0, 36, 1, 0, Material.AIR);
        build.fill(37, -1, -2, 41, -1, 2, Material.OBSIDIAN);
        build.sign(35, 0, 1, BlockFace.WEST, "TNT bunker", "The pad gives", "Resistance V", "and TNT");

        // Riptide pool.
        build.fill(46, -4, -3, 52, -4, 3, Material.STONE);
        build.fill(46, -3, -3, 52, -1, 3, Material.WATER);
        build.sign(45, 0, -3, BlockFace.WEST, "Riptide pool", "Use the trident", "in the water");
    }

    @Override
    public List<ItemStack> kit() {
        ItemStack trident = new ItemStack(Material.TRIDENT);
        trident.addEnchantment(Enchantment.RIPTIDE, 3);
        return List.of(new ItemStack(Material.WIND_CHARGE, 16), trident);
    }

    // ---------------------------------------------------------------- launcher and pusher

    @Override
    protected void tick(Tester tester, Player player) {
        Launch launch = tester.scratch("launch", Launch::new);
        if (launch.cooldown > 0) {
            launch.cooldown--;
        }
        Location location = player.getLocation();
        if (launch.watching > 0) {
            launch.watching--;
            boolean done = switch (launch.task) {
                case "slime-launch" -> location.getY() >= launch.fromY + 3.0;
                case "piston-push" -> Math.abs(location.getX() - launch.fromX) >= 0.8;
                case "wind-jump" -> location.getY() >= launch.fromY + 2.5;
                default -> false;
            };
            if (done) {
                stage.complete(player, this, launch.task);
                launch.watching = 0;
            }
        }
        Block under = location.clone().subtract(0.0, 0.05, 0.0).getBlock();
        String standingOn = under.equals(builder().block(LAUNCHER_X, -1, LAUNCHER_Z)) ? "slime-launch"
                : under.equals(builder().block(PUSHER_X, -1, PUSHER_Z)) ? "piston-push" : null;
        if (standingOn == null) {
            launch.standing = 0;
            return;
        }
        if (++launch.standing >= STAND_TICKS && launch.cooldown == 0) {
            launch.standing = 0;
            launch.cooldown = FIRE_COOLDOWN_TICKS;
            launch.task = standingOn;
            launch.watching = 40;
            launch.fromX = location.getX();
            launch.fromY = location.getY();
            fire(standingOn.equals("slime-launch"));
        }
    }

    /**
     * Powers the launcher's or the pusher's pistons with redstone blocks, and takes them away 10 ticks later.
     */
    private void fire(boolean launcher) {
        Build build = builder();
        int[][] power = launcher ? new int[][]{{LAUNCHER_X + 1, -2, LAUNCHER_Z}}
                : new int[][]{{PUSHER_X - 2, 0, PUSHER_Z}, {PUSHER_X - 2, 1, PUSHER_Z}};
        for (int[] at : power) {
            build.updated(at[0], at[1], at[2], Material.REDSTONE_BLOCK);
        }
        stage.plugin().getServer().getScheduler().runTaskLater(stage.plugin(), () -> {
            for (int[] at : power) {
                build.updated(at[0], at[1], at[2], Material.AIR);
            }
        }, 10L);
    }

    // ---------------------------------------------------------------- wind, TNT, riptide

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLaunch(ProjectileLaunchEvent event) {
        if (!(event.getEntity() instanceof WindCharge charge) || !(charge.getShooter() instanceof Player player)
                || !contains(player.getLocation())) {
            return;
        }
        Tester tester = stage.tester(player);
        if (tester != null) {
            Launch launch = tester.scratch("launch", Launch::new);
            launch.task = "wind-jump";
            launch.watching = 40;
            launch.fromY = player.getLocation().getY();
        }
    }

    private void primeTnt(Player player) {
        player.addPotionEffect(new PotionEffect(PotionEffectType.RESISTANCE, 10 * 20, 4));
        world().spawn(at(40.5, 0, 1.5), TNTPrimed.class, tnt -> {
            tnt.setFuseTicks(60);
            tnt.setSource(player);
            tnt.getPersistentDataContainer().set(tntKey, PersistentDataType.BOOLEAN, true);
        });
        player.sendActionBar(Component.text("Resistance V on. TNT in 3 seconds.", NamedTextColor.RED));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onExplode(EntityExplodeEvent event) {
        if (!(event.getEntity() instanceof TNTPrimed tnt)
                || !tnt.getPersistentDataContainer().has(tntKey, PersistentDataType.BOOLEAN)) {
            return;
        }
        for (Player player : tnt.getLocation().getNearbyPlayers(8.0)) {
            stage.complete(player, this, "tnt");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRiptide(PlayerRiptideEvent event) {
        if (contains(event.getPlayer().getLocation())) {
            stage.complete(event.getPlayer(), this, "riptide");
        }
    }
}
