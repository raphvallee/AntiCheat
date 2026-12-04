package me.raph.anticheat.stage;

import org.bukkit.Difficulty;
import org.bukkit.GameRules;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.WorldCreator;

/**
 * The worlds of the test servers: empty (every block is placed by code), always noon, no weather, no mobs, no
 * random ticks, so a world stays exactly as built.
 */
public final class Worlds {

    private Worlds() {
    }

    /**
     * Loads the world {@code name}, or creates it empty, and applies the test rules.
     */
    public static World testWorld(Server server, String name) {
        World existing = server.getWorld(name);
        World created = existing != null ? existing : new WorldCreator(name)
                .generator(new VoidGenerator())
                .generateStructures(false)
                .createWorld();
        if (created == null) {
            throw new IllegalStateException("Could not create the world " + name);
        }
        created.setSpawnLocation(0, Stage.GROUND_Y, 0);
        created.setDifficulty(Difficulty.EASY);
        created.setTime(6000L);
        created.setStorm(false);
        created.setGameRule(GameRules.ADVANCE_TIME, false);
        created.setGameRule(GameRules.ADVANCE_WEATHER, false);
        created.setGameRule(GameRules.SPAWN_MOBS, false);
        created.setGameRule(GameRules.KEEP_INVENTORY, true);
        created.setGameRule(GameRules.IMMEDIATE_RESPAWN, true);
        created.setGameRule(GameRules.MOB_GRIEFING, false);
        // No crops, melting or fading: the map stays as built.
        created.setGameRule(GameRules.RANDOM_TICK_SPEED, 0);
        created.setGameRule(GameRules.FIRE_SPREAD_RADIUS_AROUND_PLAYER, 0);
        created.setGameRule(GameRules.SPAWN_PHANTOMS, false);
        created.setGameRule(GameRules.SPAWN_PATROLS, false);
        created.setGameRule(GameRules.SPAWN_WANDERING_TRADERS, false);
        return created;
    }
}
