package me.raph.anticheat.stage.line;

import me.raph.anticheat.line.Style;
import org.bukkit.configuration.ConfigurationSection;
import org.slf4j.Logger;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * The {@code line:} section of the stage's config.yml. The system property {@code line.passes} (comma separated
 * style ids) overrides the passes, so a launcher can run one pass without editing the file.
 *
 * @param world              the Line world (created, and built, at every start)
 * @param bot                the agent's player name; it must also be in AntiCheat's {@code capture.bots}
 * @param passes             one pass per style, in this order
 * @param joinTimeoutSeconds the run is aborted when the agent has not joined within this
 * @param shutdown           stop the server when the run is over
 */
public record LineSettings(String world, String bot, List<Style> passes, int joinTimeoutSeconds, boolean shutdown) {

    public static final String DEFAULT_BOT = "LineBot1";

    public LineSettings {
        passes = List.copyOf(passes);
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
        return new LineSettings(world, bot, passes, config.getInt("line.join-timeout-seconds", 600),
                config.getBoolean("line.shutdown", true));
    }
}
