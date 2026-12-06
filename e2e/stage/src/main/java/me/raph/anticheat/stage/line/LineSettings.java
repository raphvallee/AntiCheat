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
import java.util.Objects;
import java.util.Set;

/**
 * The {@code line:} section of the stage's config.yml. The system properties {@code line.passes} (comma separated
 * style ids), {@code line.only} (comma separated segment ids), {@code line.clients}, {@code line.lag} and
 * {@code line.lag.seed} override the file, so a launcher can run one pass, a few segments, several agents or lag the
 * server, without editing it.
 *
 * @param world              the Line world (created, and built, at every start)
 * @param bots               the agents' player names, {@code LineBot1} onwards; each must also be in AntiCheat's
 *                           {@code capture.bots}
 * @param passes             the passes, in this order; a style may repeat, and its agent plays every repeat
 * @param joinTimeoutSeconds the run is aborted when an agent has not joined within this
 * @param shutdown           stop the server when the run is over
 * @param lag                server lag the stage injects
 * @param lagSeed            seed of the lag: the same seed stalls at the same ticks
 * @param only               the segments to play, every one when empty; the canary always plays
 */
public record LineSettings(String world, List<String> bots, List<Style> passes, int joinTimeoutSeconds,
                           boolean shutdown, LineLag.Profile lag, long lagSeed, Set<String> only) {

    /**
     * The first agent's name: agent {@code k} (from 1) is named {@code BOT_PREFIX + k}.
     */
    public static final String BOT_PREFIX = "LineBot";

    public LineSettings {
        bots = List.copyOf(bots);
        passes = List.copyOf(passes);
        only = Set.copyOf(only);
        if (bots.isEmpty()) {
            throw new IllegalArgumentException("The Line needs at least one agent");
        }
        if (passes.isEmpty()) {
            throw new IllegalArgumentException("The Line needs at least one pass");
        }
    }

    public static LineSettings read(ConfigurationSection config, Logger logger) {
        String world = config.getString("line.world", "line");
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
        List<String> bots = new ArrayList<>();
        int clients = clients(config, logger, distinctStyles(passes).size());
        for (int agent = 1; agent <= clients; agent++) {
            bots.add(BOT_PREFIX + agent);
        }
        return new LineSettings(world, bots, passes, config.getInt("line.join-timeout-seconds", 600),
                config.getBoolean("line.shutdown", true), lag, lagSeed, only);
    }

    /**
     * How many agents run: the system property {@code line.clients} if set, else the config's, and never more than
     * there are distinct styles, since a style is played by one agent only.
     */
    private static int clients(ConfigurationSection config, Logger logger, int styles) {
        String property = System.getProperty("line.clients");
        String value = property != null && !property.isBlank()
                ? property.trim()
                : config.getString("line.clients", "1").trim();
        int clients;
        try {
            clients = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            clients = 0;
        }
        if (clients < 1) {
            logger.warn("Ignoring the Line clients '{}': it must be a whole number of at least 1, running 1 agent",
                    value);
            clients = 1;
        }
        if (clients > styles) {
            logger.warn("Only {} distinct styles: running {} agents, not {}", styles, styles, clients);
            clients = styles;
        }
        return clients;
    }

    /**
     * The distinct styles of a pass list, in order of first appearance.
     */
    private static List<Style> distinctStyles(List<Style> passes) {
        return passes.stream().distinct().toList();
    }

    /**
     * The passes agent {@code agent} (0 based) plays, in the order of the pass list. A style belongs to one agent only:
     * the distinct styles, in order of first appearance, go to the agents in turn (distinct style {@code j} to agent
     * {@code j % agents}), so a style that repeats in the pass list is played by the same agent, every time.
     *
     * @throws IndexOutOfBoundsException when there is no such agent
     */
    public List<Style> passesOf(int agent) {
        Objects.checkIndex(agent, bots.size());
        return passes.stream().filter(style -> agentOf(style) == agent).toList();
    }

    /**
     * The agent (0 based) that plays a style, as {@link #passesOf} assigns it, or -1 when the style is not in the
     * passes.
     */
    public int agentOf(Style style) {
        int position = distinctStyles(passes).indexOf(style);
        return position < 0 ? -1 : position % bots.size();
    }

    /**
     * Whether a run plays this segment.
     */
    public boolean plays(Segment segment) {
        return only.isEmpty() || only.contains(segment.id()) || segment.evidence() == Evidence.CANARY;
    }
}
