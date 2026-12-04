package me.raph.anticheat.line;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * What happened during one segment of one pass, filled by the stage while the agent plays it, then judged
 * ({@link #judge}). Everything from the agent's arrival on the pad before the segment to its arrival on the next pad
 * belongs to the segment, so every outcome belongs to exactly one segment.
 */
public final class SegmentRun {

    /**
     * Grim's prediction offset above which a move is not plain vanilla (section 4.4).
     */
    public static final double GRIM_OFFSET_LIMIT = 0.001;
    /**
     * Share of the segment's ticks with an exemption running from which the coverage is weak.
     */
    public static final double WEAK_COVERAGE = 0.5;
    /**
     * The check the canary segment must make flag.
     */
    public static final String CANARY_CHECK = "BadPacketsA";

    /**
     * How a segment ended.
     */
    public enum End {
        /**
         * The agent reached the next pad.
         */
        REACHED,
        TIMEOUT,
        /**
         * The agent did not start moving from the pad.
         */
        NEVER_STARTED,
        /**
         * The agent left the lane (fell off the side, or the server moved it away).
         */
        LEFT_LANE,
        DIED,
        /**
         * The run stopped during the segment (the agent quit, the server stopped).
         */
        ABORTED
    }

    /**
     * An AntiCheat outcome during the segment.
     *
     * @param kind   {@code FLAG}, {@code NEAR_MISS}, {@code SUPPRESSED}, {@code SETBACK}, {@code CHECK_FAILURE} or
     *               {@code KICK}
     * @param check  the check id, empty when none
     * @param value  VL or buffer
     * @param millis epoch millis
     */
    public record Hit(String kind, String check, double value, long millis) {

        boolean fails() {
            return switch (kind) {
                case "FLAG", "SETBACK", "CHECK_FAILURE", "KICK" -> true;
                default -> false;
            };
        }

        boolean canary() {
            return kind.equals("FLAG") && check.equals(CANARY_CHECK);
        }
    }

    private final Style style;
    private final Segment segment;
    private final long arrivedMillis;
    private long startedMillis = -1L;
    private long endedMillis = -1L;
    private End end;
    private double startY = Double.NaN;
    private double minY = Double.POSITIVE_INFINITY;
    private double maxY = Double.NEGATIVE_INFINITY;
    private double lateral;
    private int stalls;
    private long stalledMillis;
    private boolean velocity;
    private boolean teleported;
    private boolean glided;
    private boolean rode;
    private final List<Hit> hits = new ArrayList<>();
    private final List<String> witnesses = new ArrayList<>();
    private int corrections;
    private double grimOffset = -1.0;
    private int ticks;
    private int exemptTicks;
    private final Set<String> exemptions = new TreeSet<>();
    private Verdict verdict;
    private final List<String> reasons = new ArrayList<>();

    public SegmentRun(Style style, Segment segment, long arrivedMillis) {
        this.style = style;
        this.segment = segment;
        this.arrivedMillis = arrivedMillis;
    }

    /**
     * The agent left the pad: the segment starts, at this height.
     */
    public void started(long millis, double y) {
        startedMillis = millis;
        startY = y;
    }

    public boolean isStarted() {
        return startedMillis >= 0;
    }

    /**
     * One server tick of the segment, once started.
     *
     * @param exempt the exemptions running for the player
     * @param offset Grim's largest offset since the last tick, -1 when none
     */
    public void tick(double y, boolean gliding, boolean riding, Set<String> exempt, double offset) {
        ticks++;
        minY = Math.min(minY, y);
        maxY = Math.max(maxY, y);
        glided |= gliding;
        rode |= riding;
        if (!exempt.isEmpty()) {
            exemptTicks++;
            exemptions.addAll(exempt);
        }
        grimOffset = Math.max(grimOffset, offset);
    }

    public void hit(Hit hit) {
        hits.add(hit);
    }

    public void witness(String text) {
        witnesses.add(text);
    }

    /**
     * The server corrected the player's position by itself (a "moved wrongly" teleport).
     */
    public void corrected() {
        corrections++;
    }

    /**
     * How far the player is off the lane's center line, sideways, this tick.
     */
    public void lateral(double distance) {
        lateral = Math.max(lateral, distance);
    }

    /**
     * The stage stalled the server this long (injected lag) during the segment.
     */
    public void stalled(long millis) {
        stalls++;
        stalledMillis += millis;
    }

    public void velocity() {
        velocity = true;
    }

    public void teleported() {
        teleported = true;
    }

    public void end(End how, long millis) {
        if (end == null) {
            end = how;
            endedMillis = millis;
        }
    }

    /**
     * Gives the verdict and its reasons. Not plain vanilla (Grim, a server correction) makes the run {@code INVALID}
     * whatever else happened, since a flag there may be right; otherwise any failing outcome is a {@code FAIL}, even
     * when the segment did not complete: the client is vanilla either way.
     */
    public Verdict judge() {
        reasons.clear();
        List<String> notVanilla = new ArrayList<>();
        if (grimOffset > GRIM_OFFSET_LIMIT) {
            notVanilla.add(String.format(Locale.ROOT, "Grim offset %.5f", grimOffset));
        }
        for (String witness : witnesses) {
            notVanilla.add("Grim flagged " + witness);
        }
        if (corrections > 0) {
            notVanilla.add(corrections + " server correction" + (corrections == 1 ? "" : "s") + " (moved wrongly)");
        }
        boolean canarySegment = segment.evidence() == Evidence.CANARY;
        List<String> failing = new ArrayList<>();
        for (Hit hit : hits) {
            if (hit.fails() && !(canarySegment && hit.canary())) {
                failing.add(hit.check().isEmpty() ? hit.kind() : hit.kind() + " " + hit.check());
            }
        }
        List<String> missing = new ArrayList<>();
        if (end != End.REACHED) {
            missing.add(end == null ? "not finished" : end.name().toLowerCase(Locale.ROOT).replace('_', ' '));
        }
        String evidence = evidence();
        if (evidence != null) {
            missing.add(evidence);
        }
        List<String> warnings = new ArrayList<>();
        for (Hit hit : hits) {
            if (hit.kind().equals("NEAR_MISS") || hit.kind().equals("SUPPRESSED")) {
                warnings.add(hit.kind() + " " + hit.check());
            }
        }
        if (ticks > 0 && exemptTicks > ticks * WEAK_COVERAGE) {
            warnings.add(String.format(Locale.ROOT, "weak coverage: exempt %d of %d ticks (%s)", exemptTicks, ticks,
                    String.join(", ", exemptions)));
        }

        if (!notVanilla.isEmpty()) {
            verdict = Verdict.INVALID;
            reasons.addAll(notVanilla);
            reasons.addAll(failing);
        } else if (!failing.isEmpty()) {
            verdict = Verdict.FAIL;
            reasons.addAll(failing);
            reasons.addAll(missing);
        } else if (!missing.isEmpty()) {
            verdict = Verdict.INVALID;
            reasons.addAll(missing);
        } else if (!warnings.isEmpty()) {
            verdict = Verdict.WARN;
        } else {
            verdict = Verdict.PASS;
        }
        reasons.addAll(warnings);
        return verdict;
    }

    /**
     * What is missing to prove the segment happened, or {@code null}.
     */
    private String evidence() {
        double amount = segment.amount();
        return switch (segment.evidence()) {
            case NONE -> null;
            case CLIMB -> maxY - startY >= amount ? null
                    : String.format(Locale.ROOT, "no climb: rose %.2f of %.2f", rise(), amount);
            case FALL -> startY - minY >= amount ? null
                    : String.format(Locale.ROOT, "no fall: fell %.2f of %.2f", drop(), amount);
            case NO_FALL -> startY - minY <= amount ? null
                    : String.format(Locale.ROOT, "fell %.2f, the jump was missed", drop());
            case SHOVE -> lateral >= amount ? null
                    : String.format(Locale.ROOT, "not shoved: %.2f of %.2f sideways", lateral, amount);
            case VELOCITY -> velocity ? null : "no velocity received";
            case TELEPORT -> teleported ? null : "not teleported";
            case GLIDE -> glided ? null : "never glided";
            case VEHICLE -> rode ? null : "never rode";
            case CANARY -> hits.stream().anyMatch(Hit::canary) ? null : CANARY_CHECK + " did not flag";
        };
    }

    private double rise() {
        return Double.isFinite(maxY) && !Double.isNaN(startY) ? maxY - startY : 0.0;
    }

    private double drop() {
        return Double.isFinite(minY) && !Double.isNaN(startY) ? startY - minY : 0.0;
    }

    /**
     * Whether the canary flagged (only meaningful for the canary segment).
     */
    public boolean canaryFlagged() {
        return hits.stream().anyMatch(Hit::canary);
    }

    public Style style() {
        return style;
    }

    public Segment segment() {
        return segment;
    }

    public long arrivedMillis() {
        return arrivedMillis;
    }

    public long startedMillis() {
        return startedMillis;
    }

    public long endedMillis() {
        return endedMillis;
    }

    public End end() {
        return end;
    }

    public double startY() {
        return startY;
    }

    public double minY() {
        return minY;
    }

    /**
     * The farthest the player got off the lane's center line, sideways.
     */
    public double lateral() {
        return lateral;
    }

    /**
     * Server stalls (injected lag) during the segment.
     */
    public int stalls() {
        return stalls;
    }

    public long stalledMillis() {
        return stalledMillis;
    }

    public double maxY() {
        return maxY;
    }

    public boolean velocityReceived() {
        return velocity;
    }

    public boolean wasTeleported() {
        return teleported;
    }

    public boolean glided() {
        return glided;
    }

    public boolean rode() {
        return rode;
    }

    public List<Hit> hits() {
        return Collections.unmodifiableList(hits);
    }

    public List<String> witnesses() {
        return Collections.unmodifiableList(witnesses);
    }

    public int corrections() {
        return corrections;
    }

    public double grimOffset() {
        return grimOffset;
    }

    public int ticks() {
        return ticks;
    }

    public int exemptTicks() {
        return exemptTicks;
    }

    public Set<String> exemptions() {
        return Collections.unmodifiableSet(exemptions);
    }

    /**
     * The verdict of the last {@link #judge}, or {@code null} before.
     */
    public Verdict verdict() {
        return verdict;
    }

    public List<String> reasons() {
        return Collections.unmodifiableList(reasons);
    }
}
