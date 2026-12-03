package me.raph.anticheat;

/**
 * Tells whether this enable is a server reload ({@code /bukkit:reload}) rather than the first start of the server.
 *
 * <p>A reload loads every plugin again in new class loaders, so nothing of the plugin itself survives it. A JVM
 * system property does: the first enable sets it, and any later enable in the same JVM finds it.
 */
public final class ServerReload {

    static final String PROPERTY = "me.raph.anticheat.enabledBefore";

    private ServerReload() {
    }

    /**
     * Whether the plugin was already enabled once in this JVM, then marks it enabled. Main thread, on enable.
     */
    public static boolean detect() {
        boolean before = Boolean.getBoolean(PROPERTY);
        System.setProperty(PROPERTY, "true");
        return before;
    }
}
