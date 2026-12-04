package me.raph.anticheat.stage.zone;

import io.papermc.paper.event.player.PrePlayerAttackEntityEvent;
import me.raph.anticheat.stage.Box;
import me.raph.anticheat.stage.Build;
import me.raph.anticheat.stage.Station;
import me.raph.anticheat.stage.Task;
import me.raph.anticheat.stage.Zone;
import me.raph.anticheat.stage.Tester;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Zombie;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

/**
 * Arena (catalog CB-01 to CB-13): dummies that never move, with floor marks 1, 2 and 3 blocks away; a gallery of
 * mobs with odd hitboxes; a pen of moving mobs. Every mob has 1024 health and is healed after each hit.
 */
public final class ArenaZone extends Zone implements Listener {

    static final double HEALTH = 1024.0;
    static final int DUMMY_X = 12;
    static final int[] DUMMY_Z = {-6, 0, 6};
    static final Material[] MARKS = {Material.LIME_CONCRETE, Material.YELLOW_CONCRETE, Material.RED_CONCRETE};
    static final List<EntityType> GALLERY = List.of(EntityType.CHICKEN, EntityType.CAVE_SPIDER, EntityType.SPIDER,
            EntityType.HUSK, EntityType.SLIME, EntityType.IRON_GOLEM, EntityType.HORSE);
    static final int GALLERY_X = 24;

    private NamespacedKey roleKey;
    private NamespacedKey generationKey;

    public ArenaZone() {
        super("arena", "Arena");
    }

    @Override
    protected void define() {
        roleKey = new NamespacedKey(stage.plugin(), "arena-role");
        generationKey = new NamespacedKey(stage.plugin(), "arena-generation");
        stations.add(Station.area("dummies", "Dummies", Box.of(7, -1, -9, 13, 6, 9)));
        stations.add(Station.area("gallery", "Hitbox gallery", Box.of(20, -1, -11, 27, 6, 11)));
        stations.add(Station.area("pen", "Moving mobs pen", Box.of(32, -1, -8, 46, 6, 8)));
        tasks.add(Task.counted("marks", "Hit from 1, 2, 3 blocks", 3));
        tasks.add(Task.once("crit", "Land a critical hit"));
        tasks.add(Task.once("sprint-hit", "Sprint-hit a dummy"));
        tasks.add(Task.once("combo", "Hit 10 times in 10 seconds"));
        tasks.add(Task.counted("gallery", "Hit every gallery mob", GALLERY.size()));
        tasks.add(Task.counted("pen", "Hit moving mobs 5 times", 5));
    }

    @Override
    public Box bounds() {
        return Box.of(-6, -2, -13, 50, 10, 13);
    }

    @Override
    protected void build(Build build) {
        build.fill(6, -1, -12, 48, -1, 12, Material.STONE);
        for (int z : DUMMY_Z) {
            for (int distance = 1; distance <= 3; distance++) {
                build.fill(DUMMY_X - distance, -1, z - 1, DUMMY_X - distance, -1, z + 1, MARKS[distance - 1]);
            }
            build.set(DUMMY_X, -1, z, Material.POLISHED_ANDESITE);
        }
        build.sign(7, 0, -8, BlockFace.WEST, "Dummies", "Hit from lime 1,", "yellow 2, red 3", "blocks away");
        for (int i = 0; i < GALLERY.size(); i++) {
            build.set(GALLERY_X, -1, galleryZ(i), Material.POLISHED_ANDESITE);
        }
        build.sign(21, 0, -11, BlockFace.WEST, "Hitbox gallery", "Hit each mob");
        // The pen: fences all around, a gate on the west side.
        for (int x = 34; x <= 44; x++) {
            for (int z = -6; z <= 6; z++) {
                boolean edgeX = x == 34 || x == 44;
                boolean edgeZ = z == -6 || z == 6;
                if (!edgeX && !edgeZ) {
                    continue;
                }
                if (x == 34 && z == 0) {
                    build.set(x, 0, z, "oak_fence_gate[facing=east,open=false,in_wall=false]");
                    continue;
                }
                boolean north = edgeX && z > -6;
                boolean south = edgeX && z < 6;
                boolean west = edgeZ && x > 34;
                boolean east = edgeZ && x < 44;
                build.set(x, 0, z, "oak_fence[north=" + north + ",south=" + south + ",west=" + west + ",east="
                        + east + "]");
            }
        }
        build.sign(33, 0, -6, BlockFace.WEST, "Pen", "Hit the moving", "mobs");
    }

    private static int galleryZ(int index) {
        return -9 + index * 3;
    }

    // ---------------------------------------------------------------- mobs

    private int generation() {
        Integer value = world().getPersistentDataContainer().get(generationKey, PersistentDataType.INTEGER);
        return value == null ? 0 : value;
    }

    @Override
    protected void spawnEntities(Build build) {
        int generation = generation() + 1;
        world().getPersistentDataContainer().set(generationKey, PersistentDataType.INTEGER, generation);
        for (int z : DUMMY_Z) {
            spawn(EntityType.HUSK, at(DUMMY_X + 0.5, 0, z + 0.5), "dummy", generation, false);
        }
        for (int i = 0; i < GALLERY.size(); i++) {
            EntityType type = GALLERY.get(i);
            spawn(type, at(GALLERY_X + 0.5, 0, galleryZ(i) + 0.5), "gallery:" + type.name().toLowerCase(
                    java.util.Locale.ROOT), generation, false);
        }
        for (int i = 0; i < 5; i++) {
            spawn(i < 3 ? EntityType.RABBIT : EntityType.PIG, at(37.5 + i, 0, -2.5 + i), "pen", generation, true);
        }
    }

    private void spawn(EntityType type, Location location, String role, int generation, boolean moves) {
        location.setYaw(90f);
        world().spawnEntity(location, type, org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM,
                entity -> {
                    PersistentDataContainer data = entity.getPersistentDataContainer();
                    data.set(roleKey, PersistentDataType.STRING, role);
                    data.set(generationKey, PersistentDataType.INTEGER, generation);
                    entity.setPersistent(true);
                    entity.setSilent(true);
                    if (entity instanceof LivingEntity living) {
                        attribute(living, Attribute.MAX_HEALTH, HEALTH);
                        living.setHealth(HEALTH);
                        if (!moves) {
                            living.setAI(false);
                            attribute(living, Attribute.KNOCKBACK_RESISTANCE, 1.0);
                        }
                    }
                    if (entity instanceof Mob mob) {
                        mob.setCanPickupItems(false);
                    }
                    if (entity instanceof Zombie zombie) {
                        zombie.setShouldBurnInDay(false);
                        if (role.equals("gallery:husk")) {
                            zombie.setBaby();
                        }
                    }
                    if (entity instanceof Slime slime) {
                        slime.setSize(3);
                    }
                });
    }

    private static void attribute(LivingEntity living, Attribute attribute, double value) {
        AttributeInstance instance = living.getAttribute(attribute);
        if (instance != null) {
            instance.setBaseValue(value);
        }
    }

    @Override
    protected void removeEntities() {
        for (Entity entity : world().getEntities()) {
            if (role(entity) != null && contains(entity.getLocation())) {
                entity.remove();
            }
        }
    }

    private @Nullable String role(Entity entity) {
        return entity.getPersistentDataContainer().get(roleKey, PersistentDataType.STRING);
    }

    /**
     * Mobs of an older build, loaded after a rebuild that happened while their chunk was unloaded.
     */
    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (event.getWorld() != world()) {
            return;
        }
        int current = generation();
        for (Entity entity : event.getEntities()) {
            Integer generation = entity.getPersistentDataContainer().get(generationKey, PersistentDataType.INTEGER);
            if (generation != null && generation != current) {
                entity.remove();
            }
        }
    }

    /**
     * Mobs never die: a hit never takes the last point, and health is restored right after.
     */
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!(event.getEntity() instanceof LivingEntity living) || role(living) == null) {
            return;
        }
        if (!(event instanceof EntityDamageByEntityEvent byEntity && byEntity.getDamager() instanceof Player)) {
            event.setCancelled(true);
            return;
        }
        if (event.getFinalDamage() >= living.getHealth()) {
            event.setDamage(Math.max(0.0, living.getHealth() - 1.0));
        }
        stage.plugin().getServer().getScheduler().runTask(stage.plugin(), () -> {
            if (living.isValid()) {
                living.setHealth(HEALTH);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        if (event.getDamager() instanceof Player player && role(event.getEntity()) != null && event.isCritical()) {
            stage.complete(player, this, "crit");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onAttack(PrePlayerAttackEntityEvent event) {
        String role = role(event.getAttacked());
        Player player = event.getPlayer();
        if (role == null || !contains(player.getLocation())) {
            return;
        }
        if (role.equals("dummy")) {
            Material under = player.getLocation().subtract(0.0, 0.05, 0.0).getBlock().getType();
            for (int i = 0; i < MARKS.length; i++) {
                if (under == MARKS[i]) {
                    stage.progress(player, this, "marks", String.valueOf(i + 1));
                }
            }
            if (player.isSprinting()) {
                stage.complete(player, this, "sprint-hit");
            }
            combo(player);
        } else if (role.startsWith("gallery:")) {
            stage.progress(player, this, "gallery", role.substring("gallery:".length()));
        } else if (role.equals("pen")) {
            Tester tester = stage.tester(player);
            if (tester != null) {
                int[] hits = tester.scratch("pen-hits", () -> new int[1]);
                stage.progress(player, this, "pen", String.valueOf(++hits[0]));
            }
        }
    }

    private void combo(Player player) {
        Tester tester = stage.tester(player);
        if (tester == null) {
            return;
        }
        Deque<Long> hits = tester.scratch("combo", ArrayDeque::new);
        long now = System.currentTimeMillis();
        hits.addLast(now);
        while (!hits.isEmpty() && now - hits.peekFirst() > 10_000L) {
            hits.removeFirst();
        }
        if (hits.size() >= 10) {
            stage.complete(player, this, "combo");
        }
    }

    @Override
    public List<ItemStack> kit() {
        return List.of(new ItemStack(Material.DIAMOND_SWORD), new ItemStack(Material.DIAMOND_AXE));
    }
}
