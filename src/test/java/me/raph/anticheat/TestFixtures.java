package me.raph.anticheat;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.slf4j.helpers.NOPLogger;

import java.lang.reflect.Proxy;
import java.util.UUID;

/**
 * Minimal proxied Bukkit objects, so framework code can be tested without a server.
 */
public final class TestFixtures {

    private TestFixtures() {
    }

    /**
     * A player that answers {@code getUniqueId}, {@code getName} and {@code hasPermission}; everything else returns defaults.
     */
    public static Player player(String name, boolean bypass) {
        UUID uuid = UUID.nameUUIDFromBytes(name.getBytes());
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "hasPermission" -> bypass && "anticheat.bypass".equals(args[0]);
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "TestPlayer[" + name + "]";
                    default -> defaultValue(method.getReturnType());
                });
    }

    /**
     * A disabled plugin with a no-op logger. Being disabled keeps {@code MainThread} from touching a scheduler.
     */
    public static Plugin plugin() {
        return (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getSLF4JLogger" -> NOPLogger.NOP_LOGGER;
                    case "isEnabled" -> false;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "TestPlugin";
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (!type.isPrimitive()) {
            return null;
        }
        if (type == boolean.class) {
            return false;
        }
        if (type == void.class) {
            return null;
        }
        if (type == char.class) {
            return '\0';
        }
        if (type == float.class) {
            return 0f;
        }
        if (type == double.class) {
            return 0d;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == short.class) {
            return (short) 0;
        }
        return (byte) 0;
    }
}
