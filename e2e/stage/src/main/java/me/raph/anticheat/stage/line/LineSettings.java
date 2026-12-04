package me.raph.anticheat.stage.line;

import me.raph.anticheat.line.Evidence;
import me.raph.anticheat.line.LineLag;
import me.raph.anticheat.line.Segment;
import me.raph.anticheat.line.Segments;
import me.raph.anticheat.line.Style;
import org.bukkit.configuration.ConfigurationSection;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The {@code line:} section of the stage's config.yml. The system properties {@code line.passes} (comma separated
 * style ids), {@code line.only} (comma separated segment ids), {@code line.lag} and {@code line.lag.seed} override
 * the file, so a launcher can run one pass, a few segments, or lag the server, without editing it.
 *
 * @param world              the Line world (created, and built, at every start)
 * @param bot                the agent's player name; it must also be in AntiCheat's {@code capture.bots}
 * @param passes             one pass per style, in this order
 * @param joinTimeoutSeconds the run is aborted when the agent has not joined within this
 * @param shutdown           stop the server when the run is over
 * @param lag                server lag the stage injects
 * @param lagSeed            seed of the lag: the same seed stalls at the same ticks
 * @param only               the segments to play, every one when empty; the canary always plays
 */
public record LineSettings(String world, String bot, List<Style> passes, int joinTimeoutSeconds, boolean shutdown,
                           LineLag.Profile lag, long lagSeed, Set<String> only) {

    public static final String DEFAULT_BOT = "LineBot1";

    public LineSettings {
        passes = List.copyOf(passes);
        only = Set.copyOf(only);
        if (passes.isEmpty()) {
            throw new IllegalArgumentException("The Line needs at least one pass");
        }
    }

    public static LineSettings read(ConfigurationSection config, Logger logger) {
        String world = config.getString("line.world", "line");
        String bot = config.getString("line.bot", DEFAULT_BOT);
        String property = System.getProperty("line.passes");
        List<String> ids = property != null && !property.isBlank()
                ? Arrays.asList(property.split(","))
                : config.getStringList("line.passes");
        List<Style> passes = new ArrayList<>();
        for (String id : ids) {
            try {
                passes.add(Style.of(id));
            } catch (IllegalArgumentException e) {
                logger.warn("Ignoring the unknown Line pass '{}' (styles: {})", id,
                        Arrays.stream(Style.values()).map(Style::id).toList());
            }
        }
        if (passes.isEmpty()) {
            passes.addAll(Arrays.asList(Style.values()));
        }
        String lagId = System.getProperty("line.lag", config.getString("line.lag", "none"));
        LineLag.Profile lag;
        try {
            lag = lagId.isBlank() ? LineLag.Profile.NONE : LineLag.Profile.of(lagId);
        } catch (IllegalArgumentException e) {
            logger.warn("Unknown Line lag '{}', running without lag (profiles: {})", lagId,
                    Arrays.stream(LineLag.Profile.values()).map(LineLag.Profile::id).toList());
            lag = LineLag.Profile.NONE;
        }
        long lagSeed = config.getLong("line.lag-seed", 1L);
        String seedProperty = System.getProperty("line.lag.seed");
        if (seedProperty != null && !seedProperty.isBlank()) {
            try {
                lagSeed = Long.parseLong(seedProperty.trim());
            } catch (NumberFormatException e) {
                logger.warn("Ignoring the Line lag seed '{}': not a number", seedProperty);
            }
        }
        String onlyProperty = System.getProperty("line.only");
        List<String> onlyIds = onlyProperty != null && !onlyProperty.isBlank()
                ? Arrays.asList(onlyProperty.split(","))
                : config.getStringList("line.only");
        Set<String> only = new HashSet<>();
        for (String id : onlyIds) {
            String trimmed = id.trim();
            if (Segments.ALL.stream().anyMatch(segment -> segment.id().equals(trimmed))) {
                only.add(trimmed);
            } else if (!trimmed.isEmpty()) {
                logger.warn("Ignoring the unknown Line segment '{}'", trimmed);
            }
        }
        return new LineSettings(world, bot, passes, config.getInt("line.join-timeout-seconds", 600),
                config.getBoolean("line.shutdown", true), lag, lagSeed, only);
    }

    /**
     * Whether a run plays this segment.
     */
    public boolean plays(Segment segment) {
        return only.isEmpty() || only.contains(segment.id()) || segment.evidence() == Evidence.CANARY;
    }
}
