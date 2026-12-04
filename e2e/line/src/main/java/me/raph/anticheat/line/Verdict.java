package me.raph.anticheat.line;

/**
 * The verdict of one segment in one pass (section 4.4), worst first.
 */
public enum Verdict {
    /**
     * AntiCheat flagged, set back, kicked or failed a check: a false positive, the client is vanilla.
     */
    FAIL,
    /**
     * The run proves nothing: no evidence the segment happened, the next pad not reached in time, or the movement
     * was not plain vanilla by another judge (Grim, the server's own correction).
     */
    INVALID,
    /**
     * Passed, but close: a near miss, a flag suppressed by an exemption, or the checks mostly exempt.
     */
    WARN,
    PASS
}
