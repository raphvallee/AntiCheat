package me.raph.anticheat.data;

import me.raph.anticheat.check.CheckCategory;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;

import java.util.EnumSet;
import java.util.Set;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Per-player exemptions. Lives inside {@link PlayerData}. The only place that decides whether a player is
 * exempt, so checks never duplicate this logic.
 *
 * <p>Thread safety: timed exemptions are stored atomically. Live states are snapshotted by
 * {@link #refresh(Player)}, which must run on the main thread (the move listener and the tick task call it),
 * so queries never touch Bukkit.
 */
public final class ExemptionManager {

    private static final ExemptType[] ALL = ExemptType.values();

    // TODO(decision): combat checks ignore movement related exemptions (velocity, flight, elytra, vehicle,
    // swimming, riptide). Otherwise every hit taken would exempt the attacker from reach checks.
    private static final Set<ExemptType> COMBAT = EnumSet.of(
            ExemptType.JOIN, ExemptType.TELEPORT, ExemptType.WORLD_CHANGE, ExemptType.GAMEMODE);

    /**
     * Epoch millis until which each type is exempt, indexed by ordinal.
     */
    private final AtomicLongArray expiry = new AtomicLongArray(ALL.length);

    private final AtomicIntegerArray movesLeft = new AtomicIntegerArray(ALL.length);

    /**
     * Bit set (by ordinal) of the live states seen at the last refresh.
     */
    private volatile int live;

    /**
     * Exempts the player for {@code type} during {@code millis} from now. Never shortens an existing exemption.
     */
    public void exempt(ExemptType type, long millis) {
        long until = System.currentTimeMillis() + millis;
        expiry.accumulateAndGet(type.ordinal(), until, Math::max);
    }

    public void exemptForMoves(ExemptType type, int moves, long maxMillis) {
        exempt(type, maxMillis);
        movesLeft.accumulateAndGet(type.ordinal(), moves, Math::max);
    }

    public void consumeMove() {
        for (int i = 0; i < ALL.length; i++) {
            if (movesLeft.get(i) > 0 && movesLeft.decrementAndGet(i) == 0) {
                expiry.set(i, 0L);
            }
        }
    }

    /**
     * Whether the player is exempt for at least one of {@code types}.
     */
    public boolean isExempt(ExemptType... types) {
        long now = System.currentTimeMillis();
        int liveBits = live;
        for (ExemptType type : types) {
            if (isExempt(type, now, liveBits)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the player is exempt for any reason at all.
     */
    public boolean isExemptAny() {
        return isExempt(ALL);
    }

    /**
     * Whether checks of {@code category} should ignore this player right now.
     */
    public boolean isExempt(CheckCategory category) {
        return switch (category) {
            case COMBAT -> {
                long now = System.currentTimeMillis();
                int liveBits = live;
                for (ExemptType type : COMBAT) {
                    if (isExempt(type, now, liveBits)) {
                        yield true;
                    }
                }
                yield false;
            }
            case MOVEMENT, PLAYER -> isExemptAny();
            case PACKET, EXTERNAL -> false;
        };
    }

    /**
     * Snapshots the live states (game mode, flight, gliding, vehicle, swimming, riptide). Main thread only.
     * Each active live state also refreshes its timed grace period.
     */
    public void refresh(Player player) {
        GameMode mode = player.getGameMode();
        int bits = 0;
        bits |= liveBit(ExemptType.GAMEMODE, mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR);
        bits |= liveBit(ExemptType.FLIGHT, player.isFlying());
        bits |= liveBit(ExemptType.ELYTRA, player.isGliding());
        bits |= liveBit(ExemptType.VEHICLE, player.isInsideVehicle());
        bits |= liveBit(ExemptType.SWIMMING, player.isSwimming());
        bits |= liveBit(ExemptType.RIPTIDE, player.isRiptiding());
        live = bits;
    }

    private int liveBit(ExemptType type, boolean active) {
        if (!active) {
            return 0;
        }
        exempt(type, type.liveGraceMillis());
        return 1 << type.ordinal();
    }

    private boolean isExempt(ExemptType type, long now, int liveBits) {
        return (liveBits & (1 << type.ordinal())) != 0 || expiry.get(type.ordinal()) > now;
    }
}
