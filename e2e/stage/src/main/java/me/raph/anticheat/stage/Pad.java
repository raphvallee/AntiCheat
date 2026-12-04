package me.raph.anticheat.stage;

import org.bukkit.Material;
import org.bukkit.entity.Player;

import java.util.function.Consumer;

/**
 * A pressure plate that does something when a tester steps on it (teleport, effect, launch).
 *
 * @param x     zone coordinates of the plate
 * @param plate the pressure plate block
 * @param base  the block under it
 */
public record Pad(int x, int y, int z, Material plate, Material base, String label, Consumer<Player> action) {
}
