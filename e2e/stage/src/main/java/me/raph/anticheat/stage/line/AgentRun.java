package me.raph.anticheat.stage.line;

import me.raph.anticheat.line.SegmentRun;
import me.raph.anticheat.line.Style;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.List;

/**
 * One agent of the Line: its passes and where it is in them. Main thread only.
 */
final class AgentRun {

    final String name;
    final List<Style> passes;
    @Nullable Player player;
    @Nullable Path trace;
    /**
     * Whether the agent joined the run; stays true after it leaves.
     */
    boolean joined;
    int pass;
    int index;
    @Nullable SegmentRun run;
    @Nullable Location pad;
    boolean triggered;
    int dispensed;
    double lastX = Double.NaN;
    /**
     * Whether the agent played all its passes.
     */
    boolean done;

    AgentRun(String name, List<Style> passes) {
        this.name = name;
        this.passes = passes;
    }

    /**
     * The style of the pass the agent is in.
     */
    Style style() {
        return passes.get(pass);
    }

    /**
     * Whether {@code other} is this agent's player.
     */
    boolean is(Player other) {
        return player != null && player.getUniqueId().equals(other.getUniqueId());
    }
}
