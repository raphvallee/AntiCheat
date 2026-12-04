package me.raph.anticheat.data;

import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerEvent;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicIntegerArray;
import java.util.concurrent.atomic.AtomicLongArray;
import java.util.function.LongSupplier;

/**
 * Per-player exemptions. Lives inside {@link PlayerData}. The only place that decides whether a player is
 * exempt, so checks never duplicate this logic.
 *
 * <p>Thread safety: timed exemptions are stored atomically. Live states are snapshotted by
 * {@link #refresh(Probes.LiveState)} on the main thread (the move listener and the tick task call it), so queries
 * never touch Bukkit. Time comes from the player's {@link me.raph.anticheat.server.ServerView}, so a replay sees
 * the same exemptions.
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

    private final LongSupplier clock;

    /**
     * Bit set (by ordinal) of the live states seen at the last refresh.
     */
    private volatile int live;

    /**
     * Uses the wall clock (tests).
     */
    public ExemptionManager() {
        this(System::currentTimeMillis);
    }

    /**
     * @param clock epoch millis, normally {@link me.raph.anticheat.server.ServerView#millis()}
     */
    public ExemptionManager(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Exempts the player for {@code type} during {@code millis} from now. Never shortens an existing exemption.
     */
    public void exempt(ExemptType type, long millis) {
        exemptUntil(type, clock.getAsLong() + millis);
    }

    /**
     * Exempts the player for {@code type} until {@code untilMillis} (epoch). Never shortens an existing exemption.
     */
    public void exemptUntil(ExemptType type, long untilMillis) {
        expiry.accumulateAndGet(type.ordinal(), untilMillis, Math::max);
    }

    public void exemptForMoves(ExemptType type, int moves, long maxMillis) {
        exemptForMovesUntil(type, moves, clock.getAsLong() + maxMillis);
    }

    /**
     * Exempts the player for the next {@code moves} moves, at most until {@code untilMillis} (epoch).
     */
    public void exemptForMovesUntil(ExemptType type, int moves, long untilMillis) {
        exemptUntil(type, untilMillis);
        movesLeft.accumulateAndGet(type.ordinal(), moves, Math::max);
    }

    /**
     * The exemptions running at {@code now}, as the events that start them again: what a keyframe needs so a replay
     * that begins mid-session is exempt where the live run was. Live states are left out (the next refresh brings
     * them back).
     */
    public List<ServerEvent> snapshot(long now) {
        List<ServerEvent> events = new ArrayList<>();
        for (int i = 0; i < ALL.length; i++) {
            long until = expiry.get(i);
            if (until <= now) {
                continue;
            }
            int moves = movesLeft.get(i);
            events.add(moves > 0 ? new ServerEvent.ExemptMoves(ALL[i], moves, until)
                    : new ServerEvent.Exempt(ALL[i], until));
        }
        return events;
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
        long now = clock.getAsLong();
        int liveBits = live;
        for (ExemptType type : types) {
            if (isExempt(type, now, liveBits)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every exemption running right now.
     */
    public Set<ExemptType> active() {
        long now = clock.getAsLong();
        int liveBits = live;
        Set<ExemptType> active = EnumSet.noneOf(ExemptType.class);
        for (ExemptType type : ExemptType.values()) {
            if (isExempt(type, now, liveBits)) {
                active.add(type);
            }
        }
        return active;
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
                long now = clock.getAsLong();
                int liveBits = live;
                for (ExemptType type : COMBAT) {
                    if (isExempt(type, now, liveBits)) {
                        yield true;
                    }
                }
                yield false;
            }
            case MOVEMENT, PLAYER -> isExemptAny();
            case PACKET -> false;
        };
    }

    /**
     * Takes the live states (game mode, flight, gliding, vehicle, swimming, riptide). Main thread only.
     * Each active live state also refreshes its timed grace period.
     */
    public void refresh(Probes.LiveState state) {
        int bits = 0;
        bits |= liveBit(ExemptType.GAMEMODE, state.creativeOrSpectator());
        bits |= liveBit(ExemptType.FLIGHT, state.flying());
        bits |= liveBit(ExemptType.ELYTRA, state.gliding());
        bits |= liveBit(ExemptType.VEHICLE, state.insideVehicle());
        bits |= liveBit(ExemptType.SWIMMING, state.swimming());
        bits |= liveBit(ExemptType.RIPTIDE, state.riptiding());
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
