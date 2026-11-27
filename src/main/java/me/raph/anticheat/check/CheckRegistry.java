package me.raph.anticheat.check;

import me.raph.anticheat.check.impl.combat.ReachA;
import me.raph.anticheat.check.impl.movement.FlyA;
import me.raph.anticheat.check.impl.movement.SpeedA;
import me.raph.anticheat.data.PlayerData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.function.Function;

/**
 * The list of every check. Each entry builds one check instance for one player.
 */
public final class CheckRegistry {

    private final List<Function<PlayerData, Check>> factories;

    CheckRegistry(List<Function<PlayerData, Check>> factories) {
        this.factories = List.copyOf(factories);
    }

    /**
     * All checks shipped with the plugin. Add one line here per new check.
     */
    public static CheckRegistry defaults() {
        return new CheckRegistry(List.of(
                SpeedA::new,
                FlyA::new,
                ReachA::new
        ));
    }

    /**
     * Builds a fresh instance of every check for {@code data}.
     */
    public List<Check> create(PlayerData data) {
        List<Check> checks = new ArrayList<>(factories.size());
        for (Function<PlayerData, Check> factory : factories) {
            checks.add(factory.apply(data));
        }
        return Collections.unmodifiableList(checks);
    }

    public List<Function<PlayerData, Check>> factories() {
        return factories;
    }
}
