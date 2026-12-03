package me.raph.anticheat.server;

import com.github.retrooper.packetevents.protocol.item.ItemStack;
import me.raph.anticheat.update.Box;
import me.raph.anticheat.update.Vec3;
import org.bukkit.GameMode;
import org.bukkit.entity.Pose;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The answers of {@link Answers}: plain records, so they can be written to a trace and read back without a server.
 */
public final class Probes {

    private Probes() {
    }

    /**
     * The player when their data is created: what the client view starts from, before any packet tells more.
     *
     * @param gameMode  {@code null} when the server did not say
     * @param pose      {@code null} when the server did not say
     * @param effects   active potion effects
     * @param brand     client brand, {@code null} when not sent yet
     * @param inventory items of the player inventory by window slot (see
     *                  {@link me.raph.anticheat.client.ClientInventory}); empty slots are absent
     */
    public record JoinState(int entityId, @Nullable GameMode gameMode, boolean flying, boolean allowFlight,
                            float flySpeed, float walkSpeed, float health, int food, float saturation,
                            @Nullable Pose pose, boolean sneaking, boolean sprinting, boolean gliding,
                            List<Effect> effects, @Nullable String brand, int heldSlot,
                            Map<Integer, ItemStack> inventory) {

        public JoinState {
            effects = List.copyOf(effects);
            inventory = Map.copyOf(inventory);
        }
    }

    /**
     * An active potion effect.
     *
     * @param key effect key, for example {@code minecraft:speed}
     */
    public record Effect(String key, int amplifier, int durationTicks) {
    }

    /**
     * States the server knows better than the client view, refreshed every tick and before every move. Each one
     * exempts the player while it lasts (see {@link me.raph.anticheat.data.ExemptionManager}).
     */
    public record LiveState(boolean creativeOrSpectator, boolean flying, boolean gliding, boolean insideVehicle,
                            boolean swimming, boolean riptiding) {

        public static final LiveState NONE = new LiveState(false, false, false, false, false, false);
    }

    /**
     * What the server world says about a position the client moved to, for
     * {@link me.raph.anticheat.data.tracker.MovementTracker}.
     *
     * @param onGround      block or hard entity collision right under the feet
     * @param ice           ice of any kind under the feet
     * @param soulSand      soul sand or soul soil under the feet
     * @param step          stairs or slabs under or next to the player
     * @param liquid        in water, lava, a bubble column or a waterlogged block
     * @param climbable     on a ladder, vine, scaffolding or other climbable
     * @param web           in a cobweb, powder snow, a sweet berry bush or on honey
     * @param bounce        slime block or bed under the feet
     * @param headBlocked   collision right above the head
     * @param levitation    Levitation active
     * @param slowFalling   Slow Falling active
     * @param speedLevel    Speed amplifier + 1, 0 when absent
     * @param jumpLevel     Jump Boost amplifier + 1, 0 when absent
     * @param movementSpeed movement speed attribute value
     */
    public record MoveProbe(boolean onGround, boolean ice, boolean soulSand, boolean step, boolean liquid,
                            boolean climbable, boolean web, boolean bounce, boolean headBlocked, boolean levitation,
                            boolean slowFalling, int speedLevel, int jumpLevel, double movementSpeed) {
    }

    /**
     * The server side of an attack, for {@link me.raph.anticheat.listener.CombatListener}. Only built for a target
     * vanilla accepts.
     *
     * @param target         target UUID
     * @param box            target hitbox on the server
     * @param serverFeet     attacker position on the server, used while the tracker has no baseline
     * @param eyeHeight      attacker eye height
     * @param ping           attacker ping as the server measures it, in millis
     * @param reach          attacker entity interaction range attribute
     * @param insideVehicle  whether the attacker rides something
     * @param targetMovement how far the target moved recently, in blocks per tick
     */
    public record AttackProbe(UUID target, Box box, Vec3 serverFeet, double eyeHeight, int ping, double reach,
                              boolean insideVehicle, double targetMovement) {
    }

    /**
     * Hitbox size of an entity on the server.
     */
    public record EntitySize(double width, double height) {
    }
}
