package me.raph.anticheat.gui;

import me.raph.anticheat.Permissions;
import me.raph.anticheat.capture.CaptureManager;
import me.raph.anticheat.capture.RollingBuffer;
import me.raph.anticheat.check.Check;
import me.raph.anticheat.data.PlayerData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * One player: their state in the header, then every check with its VL (also the stack size) and buffer.
 * Clicking a check toggles a debug stream of it, like {@code /ac debug <player> <check>}.
 *
 * <pre>
 * row 0   watch 0, teleport 2, player 4, debug all 6, vouch 7, suspected false positive 8
 * row 1-4 checks
 * row 5   back 45, pages 48-50
 * </pre>
 */
final class PlayerMenu extends PagedMenu<Check> {

    private final UUID target;
    private String lastName;

    PlayerMenu(GuiManager gui, Player viewer, UUID target) {
        super(gui, viewer, nameOf(gui, target));
        this.target = target;
        this.lastName = nameOf(gui, target);
    }

    private static String nameOf(GuiManager gui, UUID target) {
        PlayerData data = gui.players().get(target);
        return data == null ? "Player" : data.name();
    }

    private static Material material(Check check) {
        if (check.hasFailed()) {
            return Material.BARRIER;
        }
        if (!check.isEnabled()) {
            return Material.GRAY_DYE;
        }
        double vl = check.vl();
        if (vl <= 0.0) {
            return Material.LIME_DYE;
        }
        if (vl < 5.0) {
            return Material.YELLOW_DYE;
        }
        return vl < 10.0 ? Material.ORANGE_DYE : Material.RED_DYE;
    }

    @Override
    public boolean live() {
        return true;
    }

    private @Nullable PlayerData data() {
        PlayerData data = gui.players().get(target);
        if (data == null || data.isRemoved()) {
            return null;
        }
        lastName = data.name();
        return data;
    }

    private boolean canDebug() {
        return viewer.hasPermission(Permissions.DEBUG);
    }

    @Override
    protected List<Check> entries() {
        PlayerData data = data();
        return data == null ? List.of() : data.checks();
    }

    @Override
    protected Icon icon(Check check) {
        PlayerData data = data();
        boolean debugging = data != null && data.debuggedBy(viewer).contains(check.id());
        String state = check.hasFailed() ? "crashed, see console" : check.isEnabled() ? "enabled" : "disabled";
        NamedTextColor stateColor = check.hasFailed() || !check.isEnabled() ? NamedTextColor.RED : NamedTextColor.GREEN;

        Icon icon = Icon.of(material(check))
                        .amount((int) Math.ceil(check.vl()))
                        .glow(debugging)
                        .name(check.id(), check.vl() > 0.0 ? NamedTextColor.GOLD : NamedTextColor.WHITE)
                        .lore(check.info().description(), Icon.LABEL)
                        .blank()
                        .stat("VL", PlayersMenu.format(check.vl()), check.vl() > 0.0 ? NamedTextColor.GOLD : Icon.ON)
                        .stat("Buffer", PlayersMenu.format(check.buffer()) + " / "
                                + PlayersMenu.format(check.info().maxBuffer()), NamedTextColor.WHITE)
                        .stat("State", state, stateColor);
        if (debugging) {
            icon.lore("Streaming to your chat", Icon.ACCENT);
        }
        if (canDebug()) {
            icon.blank().action("Click", debugging ? "to stop debugging" : "to debug in chat");
        }
        return icon;
    }

    @Override
    protected void onClick(Check check, ClickType click) {
        debug(check.id());
    }

    private void debug(String argument) {
        PlayerData data = data();
        if (data == null || !canDebug()) {
            denySound();
            return;
        }
        clickSound();
        viewer.performCommand("ac debug " + data.uuid() + " " + argument);
    }

    @Override
    protected Icon empty() {
        return Icon.of(Material.BARRIER).name(lastName + " left the server", Icon.OFF);
    }

    @Override
    protected void drawHeader() {
        PlayerData data = data();
        if (data == null) {
            set(4, Icon.of(Material.SKELETON_SKULL).name(lastName, Icon.OFF).lore("Offline", Icon.MUTED));
            return;
        }
        Player player = data.player();
        double total = PlayersMenu.totalVl(data);
        set(4, Icon.of(Material.PLAYER_HEAD).head(player)
                   .name(data.name(), Icon.ACCENT)
                   .stat("Total VL", PlayersMenu.format(total), total > 0.0 ? NamedTextColor.GOLD : Icon.ON)
                   .stat("Ping", data.latency().pingMillis() + " ms (avg " + data.latency().averagePingMillis() + " ms)",
                           NamedTextColor.WHITE)
                   .stat("Pending transactions", String.valueOf(data.latency().pending()), NamedTextColor.WHITE)
                   .stat("Game mode", player.getGameMode().name().toLowerCase(Locale.ROOT), NamedTextColor.WHITE)
                   .stat("Entities seen", String.valueOf(data.entities().size()), NamedTextColor.WHITE)
                   .stat("Chunks tracked", String.valueOf(data.world().trackedChunks()), NamedTextColor.WHITE)
                   .stat("Setbacks", String.valueOf(data.setbacks().count()), NamedTextColor.WHITE)
                   .stat("Bypass", data.isBypassing() ? "on" : "off", data.isBypassing() ? NamedTextColor.AQUA : Icon.MUTED)
                   .stat("Recorder", recorderState(data), NamedTextColor.WHITE));

        if (viewer.hasPermission(Permissions.VOUCH)) {
            drawRecorder(data);
        }

        if (!player.equals(viewer)) {
            set(2, Icon.of(Material.ENDER_PEARL).name("Teleport", Icon.ACCENT)
                       .lore("Go to " + data.name(), Icon.LABEL)
                       .blank()
                       .action("Click", "to teleport"),
                    click -> {
                        clickSound();
                        gui.close(viewer, () -> {
                            if (player.isOnline()) {
                                viewer.teleportAsync(player.getLocation());
                                viewer.sendMessage(Component.text("Teleported to " + data.name() + ".", NamedTextColor.GRAY));
                            }
                        });
                    });
        }

        if (canDebug()) {
            List<String> watched = data.debuggedBy(viewer);
            Icon debug = Icon.of(Material.SPYGLASS).name("Debug", Icon.ACCENT).glow(!watched.isEmpty())
                             .lore("Stream check values to your chat", Icon.LABEL)
                             .lore("You are never punished meanwhile", Icon.MUTED)
                             .blank()
                             .stat("Watching", watched.isEmpty() ? "nothing" : String.join(", ", watched),
                                     watched.isEmpty() ? Icon.MUTED : NamedTextColor.AQUA)
                             .blank()
                             .action("Left-click", "to debug every check");
            if (!watched.isEmpty()) {
                debug.action("Right-click", "to stop debugging");
            }
            set(6, debug, click -> {
                if (click.isRightClick()) {
                    if (!data.debuggedBy(viewer).isEmpty()) {
                        debug("off");
                    }
                } else if (data.debuggedBy(viewer).size() < data.checks().size()) {
                    // "all" stops every check when they are all on already, which is not what this button says.
                    debug("all");
                } else {
                    clickSound();
                }
            });
        }
    }

    private String recorderState(PlayerData data) {
        CaptureManager capture = gui.capture();
        if (capture.recording(data.uuid()) != null) {
            return "recorded from the join";
        }
        RollingBuffer buffer = capture.buffer(data.uuid());
        if (buffer == null) {
            return "off";
        }
        return (buffer.isWatched() ? "watched" : "background") + ", keeps "
                + Math.round(buffer.keepMillis() / 60_000.0 * 10.0) / 10.0 + " min";
    }

    /**
     * Watch, vouch and suspected false positive: the rolling buffer of this player (section 2.8 of the plan).
     */
    private void drawRecorder(PlayerData data) {
        CaptureManager capture = gui.capture();
        RollingBuffer buffer = capture.buffer(data.uuid());
        boolean watched = buffer != null && buffer.isWatched();
        int minutes = gui.config().capture().buffers().watchMinutes();
        Icon watch = Icon.of(Material.CLOCK).name("Watch", Icon.ACCENT).glow(watched)
                         .lore("Keep their last " + minutes + " minutes in memory,", Icon.LABEL)
                         .lore("so you can vouch for them", Icon.LABEL)
                         .blank()
                         .action("Click", watched ? "to stop watching" : "to watch");
        set(0, watch, click -> run((watched ? "ac unwatch " : "ac watch ") + data.uuid()));
        Icon vouch = Icon.of(Material.EMERALD).name("Vouch legit (save)", Icon.ACCENT)
                         .lore("They play legit: save what flagged", Icon.LABEL)
                         .lore("them in the last " + minutes + " minutes", Icon.LABEL)
                         .lore("Refused if Grim or a protocol check flagged", Icon.MUTED)
                         .blank()
                         .action("Click", "to vouch");
        set(7, vouch, click -> run("ac vouch " + data.uuid()));
        Icon falsePositive = Icon.of(Material.WRITABLE_BOOK).name("Save as suspected false positive", Icon.ACCENT)
                                 .lore("Save their last " + minutes + " minutes", Icon.LABEL)
                                 .lore("for the developers", Icon.LABEL)
                                 .blank()
                                 .action("Click", "to save");
        set(8, falsePositive, click -> run("ac fp " + data.uuid()));
    }

    private void run(String command) {
        clickSound();
        viewer.performCommand(command);
    }

    @Override
    protected void describe(Icon info, List<Check> entries) {
        info.lore("Stack size is the VL", Icon.MUTED);
    }

    @Override
    protected Menu parent() {
        return new PlayersMenu(gui, viewer);
    }

    @Override
    protected String parentName() {
        return "the player list";
    }
}
