package me.raph.anticheat.listener;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import me.raph.anticheat.data.ExemptType;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.util.MathUtil;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.*;
import org.bukkit.util.Vector;

/**
 * Sets timed exemptions for events that move the player without them asking for it. Each one goes through
 * {@link PlayerData#apply(ServerEvent)}, with the absolute time it ends, so recordings replay it exactly.
 */
public final class ExemptionListener implements Listener {

    static final int TELEPORT_MOVES = PlayerData.TELEPORT_MOVES;
    static final long TELEPORT_MAX_MS = PlayerData.TELEPORT_MAX_MS;
    static final long VELOCITY_MIN_MS = 250L;
    static final long VELOCITY_MAX_MS = 3000L;
    private static final long GAMEMODE_MS = 1000L;
    private static final long WORLD_CHANGE_MS = 1000L;
    private static final int VELOCITY_MAX_PING_MS = 500;
    private static final int VELOCITY_SLACK_TICKS = 3;
    private static final int SIMULATION_LIMIT_TICKS = 60;
    private static final double GRAVITY = 0.08;
    private static final double VERTICAL_DRAG = 0.98;
    private static final double AIR_FRICTION = 0.91;
    private static final double GROUND_FRICTION = 0.6 * 0.91;
    private static final double HORIZONTAL_SETTLED = 0.1;

    private final PlayerDataManager dataManager;

    public ExemptionListener(PlayerDataManager dataManager) {
        this.dataManager = dataManager;
    }

    static long velocityExemptMillis(double vx, double vy, double vz, int pingMs) {
        double horizontal = MathUtil.hypot(vx, vz);
        int ticks = 0;
        if (vy > 0.0) {
            double y = 0.0;
            double motionY = vy;
            while (ticks < SIMULATION_LIMIT_TICKS) {
                y += motionY;
                motionY = (motionY - GRAVITY) * VERTICAL_DRAG;
                horizontal *= AIR_FRICTION;
                ticks++;
                if (y <= 0.0) {
                    break;
                }
            }
        }
        while (horizontal > HORIZONTAL_SETTLED && ticks < SIMULATION_LIMIT_TICKS) {
            horizontal *= GROUND_FRICTION;
            ticks++;
        }
        long millis = (ticks + VELOCITY_SLACK_TICKS) * 50L + Math.clamp(pingMs, 0, VELOCITY_MAX_PING_MS);
        return Math.clamp(millis, VELOCITY_MIN_MS, VELOCITY_MAX_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent event) {
        exemptTeleport(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onRespawn(PlayerRespawnEvent event) {
        exemptTeleport(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onVelocity(PlayerVelocityEvent event) {
        exemptVelocity(event.getPlayer(), event.getVelocity());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onKnockback(EntityKnockbackEvent event) {
        if (event.getEntity() instanceof Player player) {
            exemptVelocity(player, event.getKnockback());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onGameModeChange(PlayerGameModeChangeEvent event) {
        exempt(event.getPlayer(), ExemptType.GAMEMODE, GAMEMODE_MS);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent event) {
        exempt(event.getPlayer(), ExemptType.WORLD_CHANGE, WORLD_CHANGE_MS);
    }

    private void exemptTeleport(Player player) {
        PlayerData data = dataManager.get(player);
        if (data != null) {
            data.apply(new ServerEvent.ExemptMoves(ExemptType.TELEPORT, TELEPORT_MOVES,
                    System.currentTimeMillis() + TELEPORT_MAX_MS));
        }
    }

    private void exemptVelocity(Player player, Vector velocity) {
        exempt(player, ExemptType.VELOCITY,
                velocityExemptMillis(velocity.getX(), velocity.getY(), velocity.getZ(), player.getPing()));
    }

    private void exempt(Player player, ExemptType type, long millis) {
        PlayerData data = dataManager.get(player);
        if (data != null) {
            data.apply(new ServerEvent.Exempt(type, System.currentTimeMillis() + millis));
        }
    }
}
