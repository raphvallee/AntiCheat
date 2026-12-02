package me.raph.anticheat.data;

import me.raph.anticheat.update.Vec3;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.jspecify.annotations.Nullable;

/**
 * Setbacks: teleporting a player back to the last position no check objected to, so a cheat gains nothing
 * even before any punishment.
 *
 * <p>Checks ask for one with {@link me.raph.anticheat.check.Check#setback(String)}. The request is carried out once
 * the current packet has gone through every check, at most once per packet. The safe position is the last one
 * that went through every movement check without a setback request. Main thread only.
 */
public final class SetbackManager {

    private @Nullable Vec3 safePosition;
    private @Nullable String pendingReason;
    private int setbacks;

    /**
     * Asks for a setback after the current packet.
     */
    public void request(String reason) {
        if (pendingReason == null) {
            pendingReason = reason;
        }
    }

    /**
     * Whether a setback was asked for during the current packet.
     */
    public boolean isRequested() {
        return pendingReason != null;
    }

    /**
     * A move went through every check. Becomes the new safe position unless a setback was asked for.
     */
    public void onMoveChecked(Vec3 position) {
        if (pendingReason == null) {
            safePosition = position;
        }
    }

    /**
     * The client arrived at a teleport destination: it is a safe position by definition.
     */
    public void onTeleported(Vec3 position) {
        safePosition = position;
    }

    /**
     * Carries out the pending setback, if any.
     *
     * @param allowed {@code false} to drop the request (setbacks disabled, or the player bypasses)
     * @return the reason of the setback carried out, {@code null} when none was
     */
    public @Nullable String apply(Player player, boolean allowed) {
        String reason = pendingReason;
        pendingReason = null;
        Vec3 target = safePosition;
        if (reason == null || !allowed || target == null || player.isInsideVehicle()) {
            return null;
        }
        Location location = player.getLocation();
        location.set(target.x(), target.y(), target.z());
        player.teleport(location, PlayerTeleportEvent.TeleportCause.PLUGIN);
        setbacks++;
        return reason;
    }

    public @Nullable Vec3 safePosition() {
        return safePosition;
    }

    /**
     * Setbacks carried out since join.
     */
    public int count() {
        return setbacks;
    }
}
