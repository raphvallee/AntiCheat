package me.raph.anticheat.server;

import org.bukkit.block.data.BlockData;

import java.util.List;

/**
 * Every question the pipeline asks the server. Ids are written in traces: add new ones at the end, never reuse or
 * renumber one.
 */
public final class Answers {

    /**
     * The player as their data is created. Asked once.
     */
    public static final Answer<Probes.JoinState> JOIN = new Answer<>(1, "join", Probes.JoinState.class, false);
    /**
     * Live states for exemptions, before every move and every tick.
     */
    public static final Answer<Probes.LiveState> LIVE = new Answer<>(2, "live", Probes.LiveState.class, false);
    /**
     * Whether the player rides something, at the end of every drain.
     */
    public static final Answer<Boolean> IN_VEHICLE = new Answer<>(3, "inVehicle", Boolean.class, false);
    /**
     * The world around a move.
     */
    public static final Answer<Probes.MoveProbe> MOVE = new Answer<>(4, "move", Probes.MoveProbe.class, false);
    /**
     * The server side of an attack, {@code null} when vanilla ignores it (unknown or invalid target). Argument: the
     * target entity id.
     */
    public static final Answer<Probes.AttackProbe> ATTACK = new Answer<>(5, "attack", Probes.AttackProbe.class, true);
    /**
     * A server attribute value of the player. Argument: the attribute key.
     */
    public static final Answer<Double> ATTRIBUTE = new Answer<>(6, "attribute", Double.class, true);
    /**
     * Size of an entity on the server, {@code null} when the server does not know it. Argument: the entity id.
     */
    public static final Answer<Probes.EntitySize> ENTITY_SIZE =
            new Answer<>(7, "entitySize", Probes.EntitySize.class, true);
    /**
     * Whether a setback teleport was carried out (not while riding).
     */
    public static final Answer<Boolean> SETBACK = new Answer<>(8, "setback", Boolean.class, false);
    /**
     * Whether the item in the hand is used while the use key is held (food, bow, shield...). Argument: the hand.
     */
    public static final Answer<Boolean> USABLE_ITEM = new Answer<>(9, "usableItem", Boolean.class, true);
    /**
     * A server block, for a chunk the client view does not hold, {@code null} when not loaded. Argument: x,y,z.
     * Block data cannot be rebuilt without a server: a replay that needs it stops.
     */
    public static final Answer<BlockData> SERVER_BLOCK = new Answer<>(10, "serverBlock", BlockData.class, true);

    private static final List<Answer<?>> ALL = List.of(JOIN, LIVE, IN_VEHICLE, MOVE, ATTACK, ATTRIBUTE, ENTITY_SIZE,
            SETBACK, USABLE_ITEM, SERVER_BLOCK);

    private Answers() {
    }

    public static List<Answer<?>> all() {
        return ALL;
    }

    /**
     * The question with this id, or {@code null} for an id this build does not know.
     */
    public static Answer<?> byId(int id) {
        for (Answer<?> answer : ALL) {
            if (answer.id() == id) {
                return answer;
            }
        }
        return null;
    }
}
