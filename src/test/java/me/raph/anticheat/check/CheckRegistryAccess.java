package me.raph.anticheat.check;

import me.raph.anticheat.data.PlayerData;

import java.util.List;

/**
 * Lets tests outside this package build a {@link CheckRegistry} from arbitrary checks.
 */
public final class CheckRegistryAccess {

    private CheckRegistryAccess() {
    }

    public static CheckRegistry of(List<CheckRegistry.Entry> entries) {
        return new CheckRegistry(entries);
    }

    public static <T extends Check> CheckRegistry.Entry entry(Class<T> type, java.util.function.Function<PlayerData, T> factory) {
        return CheckRegistry.entry(type, factory);
    }
}
