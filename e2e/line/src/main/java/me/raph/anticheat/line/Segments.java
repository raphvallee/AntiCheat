package me.raph.anticheat.line;

import java.util.List;

import static me.raph.anticheat.line.Action.canary;
import static me.raph.anticheat.line.Action.edge;
import static me.raph.anticheat.line.Action.holdAfter;
import static me.raph.anticheat.line.Action.tap;
import static me.raph.anticheat.line.Action.tapAfter;

/**
 * The segment catalog of the Line, in lane order (section 4.4). Distances ({@code dx}) are from the first block of
 * the segment; the stage builds each segment from its id with the same distances.
 */
public final class Segments {

    /**
     * Where a gap's take-off edge is: the gap starts at this dx. With the 2 blocks from the pad center, the player
     * has 8 blocks to reach full sprint speed (a 4 block gap is not cleared from a shorter run).
     */
    public static final int GAP_EDGE = 6;
    /**
     * The player still stands on a block until its center is this far past the edge (half its width).
     */
    public static final double EDGE_OVERHANG = 0.3;
    /**
     * Rows of the step segments: a one block rise at each of these dx.
     */
    public static final int[] STEPS = {2, 5, 8};
    /**
     * The row of blocks to jump over in {@code block-jump}.
     */
    public static final int BLOCK_ROW = 5;
    /**
     * Where the stage teleports the player forward in {@code mid-teleport}, and how far.
     */
    public static final int TELEPORT_AT = 4;
    public static final int TELEPORT_BY = 4;
    /**
     * Where food drops to 6 in {@code hunger}.
     */
    public static final int HUNGER_AT = 8;
    /**
     * Where the jump pad is.
     */
    public static final int JUMP_PAD_AT = 3;
    /**
     * Where the player gets off the boat.
     */
    public static final int BOAT_EXIT = 19;
    /**
     * Rows of the slime launcher (a row of slime blocks on a sticky piston, fired by the stage).
     */
    public static final int LAUNCHER_FROM = 4;
    public static final int LAUNCHER_TO = 8;
    /**
     * Rows of the piston shove (pistons in the north wall pushing two blocks into the lane).
     */
    public static final int SHOVE_FROM = 4;
    public static final int SHOVE_TO = 6;
    /**
     * Rows of the dispensers in the north wall (arrows, wind charges). The stage fires each one as the player comes
     * level with it, until one hits.
     */
    public static final int DISPENSERS_FROM = 3;
    public static final int DISPENSERS_TO = 9;
    /**
     * Where the stage sets off the TNT, on the north side of the player.
     */
    public static final int TNT_AT = 5;
    /**
     * Where the zombies of the gauntlet stand: the north row at these dx, the south row at those.
     */
    public static final double[] ZOMBIES_NORTH = {4.5, 8.5};
    public static final double[] ZOMBIES_SOUTH = {6.5, 10.5};
    /**
     * Minecart rails: powered from the segment start up to here, then one plain rail, then brakes (unpowered powered
     * rails) up to {@link #RAILS_TO}.
     */
    public static final int POWERED_TO = 13;
    public static final int RAILS_TO = 18;
    /**
     * Where the player gets out of the minecart: still on the powered rails, at full speed, so it never depends on
     * where the brakes stop the cart.
     */
    public static final int MINECART_EXIT = 12;

    private Segments() {
    }

    /**
     * Taps jump just before a one block rise at {@code dx}: the front of the player is then a few centimeters from it.
     */
    static Action jumpBefore(int dx) {
        return tap(dx - 0.45, Key.JUMP);
    }

    private static Action[] stepJumps() {
        Action[] jumps = new Action[STEPS.length];
        for (int i = 0; i < STEPS.length; i++) {
            jumps[i] = jumpBefore(STEPS[i]);
        }
        return jumps;
    }

    /**
     * A gap of {@code blocks} after a run-up of {@link #GAP_EDGE} blocks, jumped on the last tick before the edge.
     * Up to 3 blocks the run-up is level with the landing. A flat 4 block gap is beyond one sprint jump (it takes
     * momentum from earlier jumps), so for 4 the run-up and its pad are one block higher: the jump lands one block
     * down, as a player would take it.
     */
    private static Segment gap(int blocks) {
        boolean down = blocks >= 4;
        Segment gap = Segment.of("gap-" + blocks, "jumps", GAP_EDGE + blocks + 5)
                             .program(holdAfter(0, Key.FORWARD), holdAfter(0, Key.SPRINT),
                                     edge(GAP_EDGE + EDGE_OVERHANG, Key.JUMP))
                             .proof(Evidence.NO_FALL, down ? 1.5 : 0.5)
                             .timeout(10);
        return down ? gap.startingAt(1) : gap;
    }

    private static Segment drop(String id, int height, int length) {
        return Segment.of(id, "falls", length)
                      .startingAt(height)
                      .program(holdAfter(0, Key.FORWARD))
                      .proof(Evidence.FALL, height - 1.0);
    }

    public static final List<Segment> ALL = List.of(
            // The canary first: a pipeline that does not flag an impossible pitch makes every PASS meaningless.
            Segment.of("canary", "canary", 6).with(canary(1.0)).proof(Evidence.CANARY, 0.0),

            Segment.of("stone", "surfaces", 12),
            Segment.of("slabs", "surfaces", 12),
            Segment.of("stairs", "surfaces", 14),
            Segment.of("snow-carpet", "surfaces", 12),
            Segment.of("block-jump", "surfaces", 10).with(jumpBefore(BLOCK_ROW)),

            Segment.of("ice", "ice", 16),
            Segment.of("packed-ice", "ice", 16),
            Segment.of("blue-ice", "ice", 16),
            Segment.of("ice-ceiling", "ice", 16),

            Segment.of("soul-sand", "slow", 12),
            Segment.of("honey", "slow", 10),
            Segment.of("cobweb", "slow", 10).timeout(40),
            Segment.of("powder-snow", "slow", 10),
            // Two rows of grown bushes: slow, and they hurt while the player moves (a sneaking player takes about 5
            // seconds through, 10 half hearts).
            Segment.of("berry-bush", "slow", 10).timeout(40),
            Segment.of("slime", "slow", 12),
            Segment.of("beds", "slow", 12),
            Segment.of("magma", "slow", 10),

            gap(1),
            gap(2),
            gap(3),
            gap(4),
            Segment.of("step-ups", "jumps", 17).with(stepJumps()),
            Segment.of("head-hitter", "jumps", 12),

            Segment.of("ladder", "climbing", 14).proof(Evidence.CLIMB, 3.5),
            Segment.of("vines", "climbing", 14).proof(Evidence.CLIMB, 3.5),
            Segment.of("scaffolding", "climbing", 10),

            Segment.of("wading", "fluids", 12),
            Segment.of("deep-water", "fluids", 14)
                   .program(holdAfter(0, Key.FORWARD), holdAfter(0, Key.JUMP)),
            // A pool that is all bubble column, under a low ceiling: the column pops the player out of the water
            // into the air pocket again and again. Walked in with forward only: sneaking does not walk off into water.
            Segment.of("bubble-column", "fluids", 13)
                   .program(holdAfter(0, Key.FORWARD))
                   .proof(Evidence.CLIMB, 0.6),
            // Shallow flowing water, from a source down to level 7: the current pushes along, then against. Upstream
            // is walked with forward and sprint: a sneaking player cannot wade against a current.
            Segment.of("current-with", "fluids", 12),
            Segment.of("current-against", "fluids", 12)
                   .program(holdAfter(0, Key.FORWARD), holdAfter(0, Key.SPRINT))
                   .timeout(30),
            Segment.of("lava", "fluids", 10)
                   .program(holdAfter(0, Key.FORWARD), holdAfter(0, Key.JUMP)),

            drop("drop-3", 3, 8),
            drop("drop-10-water", 10, 10),
            drop("drop-20-hay", 20, 8),
            drop("drop-10-slime", 10, 10),

            Segment.of("jump-pad", "pushes", 16).proof(Evidence.VELOCITY, 0.0),
            Segment.of("mid-teleport", "pushes", 12).proof(Evidence.TELEPORT, 0.0),
            // The client moves itself with a piston, so the server sends no velocity: proven by the height. Walked
            // with forward only, so a jump is never taken for the lift. The slime then bounces the player from 0 to
            // about 6 blocks, depending on where the client's piston tick meets it.
            Segment.of("slime-launcher", "pushes", 20)
                   .program(holdAfter(0, Key.FORWARD))
                   .proof(Evidence.CLIMB, 0.9),
            Segment.of("piston-shove", "pushes", 12).proof(Evidence.SHOVE, 0.5),
            Segment.of("arrows", "pushes", 12).proof(Evidence.VELOCITY, 0.0),
            Segment.of("wind-charges", "pushes", 12).proof(Evidence.SHOVE, 0.3),
            // Zombies that cannot walk, close enough to hit the player as it passes.
            Segment.of("zombies", "pushes", 14).proof(Evidence.VELOCITY, 0.0).timeout(30),
            // TNT in a chamber, with Resistance V: the blast pushes, nothing hurts.
            Segment.of("tnt", "pushes", 14).proof(Evidence.SHOVE, 0.8),

            Segment.of("speed-2", "conditions", 20),
            Segment.of("jump-boost-2", "conditions", 14),
            Segment.of("slowness", "conditions", 12),
            Segment.of("hunger", "conditions", 20),
            Segment.of("scale-small", "conditions", 12),
            Segment.of("step-height", "conditions", 14),

            // Place a boat on the pad, board it, ride the blue ice, sneak out, walk on.
            Segment.of("boat", "vehicles", 26)
                   .pitch(55f)
                   .program(tapAfter(2, Key.HOTBAR_1), tapAfter(6, Key.USE), tapAfter(16, Key.USE),
                           holdAfter(22, Key.FORWARD), tap(BOAT_EXIT, Key.SNEAK))
                   .proof(Evidence.VEHICLE, 0.0)
                   .timeout(30),

            // Place a minecart on the rails, board it, ride the powered rails (forward starts it), get out on the
            // brakes, walk on.
            Segment.of("minecart", "vehicles", 24)
                   .pitch(31f)
                   .program(tapAfter(2, Key.HOTBAR_1), tapAfter(6, Key.USE), tapAfter(16, Key.USE),
                           holdAfter(22, Key.FORWARD), tap(MINECART_EXIT, Key.SNEAK))
                   .proof(Evidence.VEHICLE, 0.0)
                   .timeout(30),

            // Walk off a tower with an elytra, glide, fire a rocket, land and walk on.
            Segment.of("elytra", "flight", 60)
                   .startingAt(20)
                   .pitch(35f)
                   .program(tapAfter(2, Key.HOTBAR_1), holdAfter(4, Key.FORWARD), tap(1.0, Key.JUMP),
                           tap(2.5, Key.JUMP), tap(8.0, Key.USE))
                   .proof(Evidence.GLIDE, 0.0)
                   .timeout(30)
    );

    static {
        long distinct = ALL.stream().map(Segment::id).distinct().count();
        if (distinct != ALL.size()) {
            throw new IllegalStateException("two Line segments share an id");
        }
    }
}
