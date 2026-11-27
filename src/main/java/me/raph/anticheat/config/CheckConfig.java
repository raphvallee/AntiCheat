package me.raph.anticheat.config;

import java.util.Collections;
import java.util.List;
import java.util.NavigableMap;
import java.util.TreeMap;

/**
 * Settings of one check, from {@code checks.<id>} in {@code config.yml}.
 *
 * @param enabled     whether the check runs
 * @param punishments VL threshold to console commands run when the threshold is crossed
 */
public record CheckConfig(boolean enabled, NavigableMap<Integer, List<String>> punishments) {

    // TODO(decision): a check with no section in config.yml is enabled and has no punishments,
    // so a newly added check works out of the box but never punishes until configured.
    public static final CheckConfig DEFAULT = new CheckConfig(true, new TreeMap<>());

    public CheckConfig {
        TreeMap<Integer, List<String>> copy = new TreeMap<>();
        punishments.forEach((vl, commands) -> copy.put(vl, List.copyOf(commands)));
        punishments = Collections.unmodifiableNavigableMap(copy);
    }
}
