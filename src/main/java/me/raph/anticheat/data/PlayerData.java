package me.raph.anticheat.data;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.check.handler.CombatHandler;
import me.raph.anticheat.check.handler.MovementHandler;
import me.raph.anticheat.check.handler.TickHandler;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.tracker.CombatTracker;
import me.raph.anticheat.data.tracker.MovementTracker;
import me.raph.anticheat.update.AttackUpdate;
import me.raph.anticheat.update.MoveUpdate;
import me.raph.anticheat.util.MainThread;
import me.raph.anticheat.violation.Violation;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Everything the anticheat knows about one online player: trackers, exemptions and their own instance
 * of every check. Created on join, dropped on quit.
 *
 * <p>The {@code handleX} methods are the only way updates reach checks. Each check runs inside its own
 * try/catch: a check that throws is logged once and turned off for this player, the others keep running.
 */
public final class PlayerData {

    private final Player player;
    private final UUID uuid;
    private final String name;
    private final Plugin plugin;
    private final Supplier<PluginConfig> config;
    private final Consumer<Violation> violationSink;

    private final MovementTracker movement;
    private final CombatTracker combat = new CombatTracker();
    private final ExemptionManager exemptions = new ExemptionManager();

    private final List<Check> checks;
    private final List<MovementHandler> movementHandlers;
    private final List<CombatHandler> combatHandlers;
    private final List<TickHandler> tickHandlers;

    private volatile boolean bypass;
    private volatile DebugSession debugSession;

    /**
     * @param player        the player
     * @param plugin        owning plugin, used for logging and scheduling
     * @param config        current config, read again on every use so reloads apply
     * @param violationSink receives every violation, normally {@code ViolationHandler::handle}
     * @param registry      builds this player's checks
     */
    public PlayerData(Player player, Plugin plugin, Supplier<PluginConfig> config,
                      Consumer<Violation> violationSink, CheckRegistry registry) {
        this.player = Objects.requireNonNull(player, "player");
        this.uuid = player.getUniqueId();
        this.name = player.getName();
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.config = Objects.requireNonNull(config, "config");
        this.violationSink = Objects.requireNonNull(violationSink, "violationSink");
        this.movement = new MovementTracker(player);

        this.checks = registry.create(this);
        List<MovementHandler> movement = new ArrayList<>();
        List<CombatHandler> combat = new ArrayList<>();
        List<TickHandler> tick = new ArrayList<>();
        for (Check check : checks) {
            if (check instanceof MovementHandler handler) {
                movement.add(handler);
            }
            if (check instanceof CombatHandler handler) {
                combat.add(handler);
            }
            if (check instanceof TickHandler handler) {
                tick.add(handler);
            }
        }
        this.movementHandlers = List.copyOf(movement);
        this.combatHandlers = List.copyOf(combat);
        this.tickHandlers = List.copyOf(tick);
    }

    // ---------------------------------------------------------------- dispatch

    /**
     * Sends a move to every active {@link MovementHandler}.
     */
    public void handleMove(MoveUpdate update) {
        for (MovementHandler handler : movementHandlers) {
            Check check = (Check) handler;
            if (!check.isActive()) {
                continue;
            }
            try {
                handler.handleMove(update);
            } catch (Throwable t) {
                fail(check, t);
            }
        }
    }

    /**
     * Sends an attack to every active {@link CombatHandler}.
     */
    public void handleAttack(AttackUpdate update) {
        for (CombatHandler handler : combatHandlers) {
            Check check = (Check) handler;
            if (!check.isActive()) {
                continue;
            }
            try {
                handler.handleAttack(update);
            } catch (Throwable t) {
                fail(check, t);
            }
        }
    }

    /**
     * Ticks every active {@link TickHandler}.
     */
    public void handleTick() {
        for (TickHandler handler : tickHandlers) {
            Check check = (Check) handler;
            if (!check.isActive()) {
                continue;
            }
            try {
                handler.handleTick();
            } catch (Throwable t) {
                fail(check, t);
            }
        }
    }

    private void fail(Check check, Throwable t) {
        if (t instanceof VirtualMachineError error) {
            throw error;
        }
        check.markFailed();
        plugin.getSLF4JLogger().error("Check {} threw an exception for {}, it is now disabled for this player",
                check.id(), name, t);
    }

    // ---------------------------------------------------------------- violations and debug

    /**
     * Called by {@link Check#flag(String)}.
     */
    public void reportViolation(Violation violation) {
        violationSink.accept(violation);
    }

    /**
     * Whether someone is debugging {@code check} on this player.
     */
    public boolean isDebugging(Check check) {
        DebugSession session = debugSession;
        return session != null && session.checkId().equalsIgnoreCase(check.id());
    }

    /**
     * Called by {@link Check#debug(String)}. Forwards the line if someone is debugging that check.
     */
    public void debug(Check check, String message) {
        DebugSession session = debugSession;
        if (session == null || !session.checkId().equalsIgnoreCase(check.id())) {
            return;
        }
        Component line = Component.text("[" + check.id() + " " + name + "] ", NamedTextColor.DARK_AQUA)
                                  .append(Component.text(message, NamedTextColor.GRAY));
        MainThread.run(plugin, () -> session.target().sendMessage(line));
    }

    /**
     * Streams every debug line of {@code checkId} to {@code target}. Replaces any previous session.
     */
    public void startDebug(CommandSender target, String checkId) {
        debugSession = new DebugSession(target, checkId);
    }

    public void stopDebug() {
        debugSession = null;
    }

    /**
     * Stops the debug session if {@code target} is the one receiving it (for example on quit).
     */
    public void stopDebugFor(CommandSender target) {
        DebugSession session = debugSession;
        if (session != null && session.target().equals(target)) {
            debugSession = null;
        }
    }

    /**
     * Re-reads the bypass permission. Main thread only.
     */
    public void refreshPermissions() {
        bypass = player.hasPermission("anticheat.bypass");
    }

    // ---------------------------------------------------------------- state

    /**
     * Applies a reloaded config to the existing checks without recreating them.
     */
    public void applyConfig(PluginConfig newConfig) {
        for (Check check : checks) {
            check.setEnabled(newConfig.check(check.id()).enabled());
        }
    }

    /**
     * Decays the VL of every check.
     */
    public void decay(double amount) {
        for (Check check : checks) {
            check.decayVl(amount);
        }
    }

    public boolean hasBypass() {
        return bypass;
    }

    public Player player() {
        return player;
    }

    public UUID uuid() {
        return uuid;
    }

    public String name() {
        return name;
    }

    public PluginConfig config() {
        return config.get();
    }

    public MovementTracker movement() {
        return movement;
    }

    public CombatTracker combat() {
        return combat;
    }

    public ExemptionManager exemptions() {
        return exemptions;
    }

    public List<Check> checks() {
        return checks;
    }

    /**
     * The check with this id (case insensitive), or {@code null}.
     */
    public @Nullable Check check(String checkId) {
        for (Check check : checks) {
            if (check.id().equalsIgnoreCase(checkId)) {
                return check;
            }
        }
        return null;
    }

    private record DebugSession(CommandSender target, String checkId) {
    }
}
