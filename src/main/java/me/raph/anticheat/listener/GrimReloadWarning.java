package me.raph.anticheat.listener;

import me.raph.anticheat.Permissions;
import me.raph.anticheat.integration.grim.GrimStatus;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Tells staff ({@code anticheat.alerts}) that a server reload limited or turned off the Grim bridge, when the
 * plugin enables and whenever one of them joins, until the server restarts. Only registered in that case.
 */
public final class GrimReloadWarning implements Listener {

    private final Component message;

    public GrimReloadWarning(GrimStatus status) {
        String what = status.state() == GrimStatus.State.OFF ? "is OFF" : "is LIMITED";
        message = Component.text("[AntiCheat] ", NamedTextColor.DARK_RED)
                           .append(Component.text("The server was reloaded: the Grim integration " + what
                                   + " until a restart. ", NamedTextColor.RED))
                           .append(Component.text("[/ac status]", NamedTextColor.YELLOW)
                                            .hoverEvent(HoverEvent.showText(Component.text(status.detail())))
                                            .clickEvent(ClickEvent.runCommand("/ac status")));
    }

    /**
     * Warns the staff already online. Main thread.
     */
    public void warnOnline(Server server) {
        for (Player player : server.getOnlinePlayers()) {
            warn(player);
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        warn(event.getPlayer());
    }

    private void warn(Player player) {
        if (player.hasPermission(Permissions.ALERTS)) {
            player.sendMessage(message);
        }
    }
}
