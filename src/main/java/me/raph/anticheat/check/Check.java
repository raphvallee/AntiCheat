package me.raph.anticheat.check;

import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.violation.Violation;

import java.util.Objects;

/**
 * Base class of every check.
 *
 * <h2>How to write a check</h2>
 * <ol>
 *   <li>Create a {@code final} class extending {@code Check}, annotated with {@link CheckInfo}.</li>
 *   <li>Implement one or more handler interfaces ({@link me.raph.anticheat.check.handler.MovementHandler},
 *       {@link me.raph.anticheat.check.handler.CombatHandler}, {@link me.raph.anticheat.check.handler.TickHandler}).
 *       The framework finds them with {@code instanceof}, no registration needed.</li>
 *   <li>Add a public constructor taking a {@link PlayerData} and calling {@code super(data)}.</li>
 *   <li>Add one line to {@link CheckRegistry#defaults()}.</li>
 * </ol>
 *
 * <h2>Rules</h2>
 * <ul>
 *   <li>One instance exists per player, so keep per-player state in plain instance fields.
 *       Never use a {@code Map<UUID, ...>} inside a check.</li>
 *   <li>Only use the data in the update records and in {@link PlayerData}. Never call Bukkit APIs
 *       with side effects, and never register listeners.</li>
 *   <li>Only detect. Call {@link #flag(String)} when the player cheats; kicking, alerting and logging
 *       are done by the violation pipeline.</li>
 *   <li>Exemptions are handled centrally. Call {@link #isExempt()} to skip work (and avoid filling the
 *       buffer) while the player is exempt; {@link #flag(String)} also ignores flags while exempt.</li>
 *   <li>Prefer missed detections over false flags. Use the buffer for anything that can be noisy.</li>
 * </ul>
 */
public abstract class Check {

    private final PlayerData data;
    private final CheckInfo info;
    private final String id;

    // TODO(decision): vl and buffer are plain fields because all dispatch happens on the main thread: packets
    // are captured on Netty threads but processed by PacketInputDispatcher on the main thread. If checks ever run
    // on Netty threads, make them thread-confined or atomic.
    private double vl;
    private double buffer;
    private volatile boolean enabled;
    private volatile boolean failed;

    /**
     * @param data the player this instance belongs to
     * @throws IllegalStateException if the subclass has no {@link CheckInfo} annotation
     */
    protected Check(PlayerData data) {
        this.data = Objects.requireNonNull(data, "data");
        this.info = infoOf(getClass());
        this.id = info.name() + info.type();
        this.enabled = data.config().check(id).enabled();
    }

    public static String idOf(Class<? extends Check> type) {
        CheckInfo info = infoOf(type);
        return info.name() + info.type();
    }

    private static CheckInfo infoOf(Class<?> type) {
        CheckInfo annotation = type.getAnnotation(CheckInfo.class);
        if (annotation == null) {
            throw new IllegalStateException(type.getName() + " is missing the @CheckInfo annotation");
        }
        return annotation;
    }

    /**
     * Adds to the buffer, capped at {@code maxBuffer * 2}.
     *
     * @return {@code true} when the buffer is now above {@link CheckInfo#maxBuffer()}
     */
    protected final boolean increaseBuffer(double amount) {
        buffer = Math.min(info.maxBuffer() * 2.0, buffer + amount);
        return buffer > info.maxBuffer();
    }

    /**
     * Removes from the buffer, never going below zero.
     */
    protected final void decreaseBuffer(double amount) {
        buffer = Math.max(0.0, buffer - amount);
    }

    /**
     * Reports a violation. Does nothing if the check is disabled, the player is exempt for this
     * check's category, or the player has the {@code anticheat.bypass} permission. Otherwise the
     * VL goes up by one and a {@link Violation} goes to the violation pipeline.
     *
     * @param debug short explanation with the values that caused the flag, shown in alerts and logs
     */
    protected final void flag(String debug) {
        if (!enabled) {
            return;
        }
        if (isExempt()) {
            debug("flag ignored (exempt): " + debug);
            return;
        }
        if (data.hasBypass()) {
            debug("flag ignored (bypass): " + debug);
            return;
        }
        double previousVl = vl;
        vl += 1.0;
        debug("FLAG x" + vl + ": " + debug);
        data.reportViolation(new Violation(
                data.uuid(),
                data.name(),
                id,
                info.category(),
                info.experimental(),
                previousVl,
                vl,
                debug,
                System.currentTimeMillis()));
    }

    /**
     * Sends a debug line to whoever runs {@code /ac debug <player> <thisCheckId>}. Cheap when nobody
     * is debugging, but avoid building expensive strings on every update anyway.
     */
    protected final void debug(String message) {
        data.debug(this, message);
    }

    /**
     * Whether someone is debugging this check on this player. Use it to skip building debug strings.
     */
    protected final boolean isDebugging() {
        return data.isDebugging(this);
    }

    /**
     * Whether the player is currently exempt for this check's category.
     */
    protected final boolean isExempt() {
        return data.exemptions().isExempt(info.category());
    }

    /**
     * The player this check instance belongs to.
     */
    protected final PlayerData data() {
        return data;
    }

    /**
     * Lowers the VL by {@code amount}, never going below zero. Called by the decay task.
     */
    public final void decayVl(double amount) {
        vl = Math.max(0.0, vl - amount);
    }

    public final void restoreVl(double restored) {
        vl = Math.max(0.0, restored);
    }

    /**
     * {@code name + type}, for example {@code "SpeedA"}. Used as config key and in the UI.
     */
    public final String id() {
        return id;
    }

    public final CheckInfo info() {
        return info;
    }

    public final double vl() {
        return vl;
    }

    public final double buffer() {
        return buffer;
    }

    public final boolean isEnabled() {
        return enabled;
    }

    /**
     * Called on config reload.
     */
    public final void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Whether this instance was turned off after throwing an exception.
     */
    public final boolean hasFailed() {
        return failed;
    }

    /**
     * Turns this instance off for the rest of the session. Called by {@link PlayerData} after an exception.
     */
    public final void markFailed() {
        this.failed = true;
    }

    /**
     * Whether updates should be dispatched to this instance.
     */
    public final boolean isActive() {
        return enabled && !failed;
    }
}
