package me.raph.anticheat.replay;

/**
 * Why a replay could not go on. Thrown into the pipeline where it happened, and kept by the harness: the pipeline
 * catches exceptions in places (a failing check, a failing input), so the harness never relies on it reaching
 * the top.
 */
public final class ReplayFailure extends RuntimeException {

    public enum Kind {
        /**
         * The pipeline asked something the trace did not record at that point: it took another path than live.
         * Either the code changed in a way that reads the server differently, or the harness misses an input.
         */
        DESYNC,
        /**
         * The trace needs something a replay cannot give: a server block, or a Bukkit read outside
         * {@link me.raph.anticheat.server.ServerView}.
         */
        UNREPLAYABLE,
        /**
         * The trace itself is broken (unreadable entry, missing header).
         */
        BAD_TRACE
    }

    private final Kind kind;

    public ReplayFailure(Kind kind, String message) {
        super(message, null, false, false);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }

    @Override
    public String toString() {
        return kind + ": " + getMessage();
    }
}
