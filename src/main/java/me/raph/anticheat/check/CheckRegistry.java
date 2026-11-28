package me.raph.anticheat.check;

import me.raph.anticheat.check.impl.combat.ReachA;
import me.raph.anticheat.check.impl.movement.FlyA;
import me.raph.anticheat.check.impl.movement.SpeedA;
import me.raph.anticheat.data.PlayerData;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.Function;

/**
 * The list of every check. Each entry builds one check instance for one player.
 */
public final class CheckRegistry {

    private final List<Entry> entries;
    private final List<String> ids;

    CheckRegistry(List<Entry> entries) {
        this.entries = List.copyOf(entries);
        List<String> ids = new ArrayList<>(entries.size());
        Set<String> seen = new HashSet<>();
        for (Entry entry : this.entries) {
            String id = Check.idOf(entry.type());
            if (!seen.add(id.toLowerCase(Locale.ROOT))) {
                throw new IllegalStateException("Two checks share the id " + id);
            }
            ids.add(id);
        }
        this.ids = List.copyOf(ids);
    }

    /**
     * All checks shipped with the plugin. Add one line here per new check.
     */
    public static CheckRegistry defaults() {
        return new CheckRegistry(List.of(
                entry(SpeedA.class, SpeedA::new),
                entry(FlyA.class, FlyA::new),
                entry(ReachA.class, ReachA::new)
        ));
    }

    public static <T extends Check> Entry entry(Class<T> type, Function<PlayerData, T> factory) {
        return new Entry(type, factory);
    }

    /**
     * Builds a fresh instance of every check for {@code data}.
     */
    public List<Check> create(PlayerData data) {
        List<Check> checks = new ArrayList<>(entries.size());
        for (Entry entry : entries) {
            checks.add(entry.factory().apply(data));
        }
        return Collections.unmodifiableList(checks);
    }

    public List<String> ids() {
        return ids;
    }

    public List<Entry> entries() {
        return entries;
    }

    public record Entry(Class<? extends Check> type, Function<PlayerData, ? extends Check> factory) {
    }
}
