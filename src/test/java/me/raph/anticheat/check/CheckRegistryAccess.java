package me.raph.anticheat.check;

import me.raph.anticheat.data.PlayerData;

import java.util.List;
import java.util.function.Function;

/**
 * Lets tests outside this package build a {@link CheckRegistry} from arbitrary checks.
 */
public final class CheckRegistryAccess {

    private CheckRegistryAccess() {
    }

    public static CheckRegistry of(List<Function<PlayerData, Check>> factories) {
        return new CheckRegistry(factories);
    }
}
