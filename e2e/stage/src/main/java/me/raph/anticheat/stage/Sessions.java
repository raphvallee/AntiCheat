package me.raph.anticheat.stage;

import com.destroystokyo.paper.event.player.PlayerJumpEvent;
import io.papermc.paper.event.player.AsyncPlayerSpawnLocationEvent;
import me.raph.anticheat.api.AntiCheatApi;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * A tester's session: arrival at the hub, zone and station changes (noted in the trace), runs, pads, the sidebar,
 * and the summary written on quit.
 */
final class Sessions implements Listener {

    /**
     * Below this height (relative to the ground) a tester fell off the map and is put back at the zone entrance.
     */
    static final double VOID_Y = -40.0;

    private final Stage stage;
    private final Checklist checklist;
    private final FlagFeed feed;
    private final SessionReport report;

    Sessions(Stage stage, Checklist checklist, FlagFeed feed, SessionReport report) {
        this.stage = stage;
        this.checklist = checklist;
        this.feed = feed;
        this.report = report;
    }

    // ---------------------------------------------------------------- join and quit

    @EventHandler
    public void onSpawnLocation(AsyncPlayerSpawnLocationEvent event) {
        // Every session starts at the hub, so every recording starts the same way.
        event.setSpawnLocation(stage.hub().spawn());
    }

    /**
     * After AntiCheat created the player's data (and maybe started a recording).
     */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent event) {
        Player player = event.getPlayer();
        Tester tester = stage.join(player);
        tester.recorded = stage.api().isRecorded(player);
        tester.trace = stage.api().keptTrace(player);
        if (player.getWorld() != stage.world()) {
            player.teleport(stage.hub().spawn());
        }
        stage.giveKit(player, stage.hub());
        player.sendMessage(Component.text("Welcome to the Proving Ground.", NamedTextColor.GOLD));
        player.sendMessage(Component.text("Step on a pad to enter a zone. Its checklist shows on the right and"
                + " ticks itself as you play. Any anticheat flag shows in chat: bookmark it if it felt legit.",
                NamedTextColor.GRAY));
        player.sendMessage(Component.text("/pg summary, /pg note <text>, /pg reset, /pg kit, /pg hub",
                NamedTextColor.DARK_GRAY));
        if (!tester.recorded) {
            player.sendMessage(Component.text("You are not recorded: flags still show here, but no trace is kept."
                    + " Rejoin and confirm the dialog to be recorded.", NamedTextColor.RED));
        }
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        Tester tester = stage.quit(player);
        if (tester != null) {
            report.write(tester);
        }
        checklist.forget(player);
        feed.forget(player);
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Tester tester = stage.tester(event.getPlayer());
        Zone zone = tester == null || tester.zone == null ? stage.hub() : tester.zone;
        event.setRespawnLocation(zone.spawn());
    }

    @EventHandler(ignoreCancelled = true)
    public void onJump(PlayerJumpEvent event) {
        Tester tester = stage.tester(event.getPlayer());
        if (tester != null) {
            for (Tester.Run run : tester.runs.values()) {
                run.jumps++;
            }
        }
    }

    @EventHandler
    public void onPad(PlayerInteractEvent event) {
        if (event.getAction() != Action.PHYSICAL || event.getClickedBlock() == null) {
            return;
        }
        Pad pad = stage.padAt(event.getClickedBlock());
        Tester tester = stage.tester(event.getPlayer());
        if (pad == null || tester == null) {
            return;
        }
        if (Stage.padReady(tester, System.currentTimeMillis())) {
            pad.action().accept(event.getPlayer());
        }
    }

    // ---------------------------------------------------------------- every tick

    void tick() {
        for (Tester tester : stage.testers()) {
            Player player = stage.plugin().getServer().getPlayer(tester.id);
            if (player != null) {
                tick(tester, player);
            }
        }
    }

    private void tick(Tester tester, Player player) {
        Location location = player.getLocation();
        Zone zone = stage.zoneAt(location);
        if (zone != tester.zone) {
            tester.zone = zone;
            tester.station = null;
            tester.runs.clear();
            tester.boardDirty = true;
            if (zone != null) {
                tester.visited.add(zone.id());
            }
            stage.note(player, AntiCheatApi.NOTE_ZONE, zone == null ? "" : zone.name());
        }
        if (zone == null) {
            if (location.getWorld() == stage.world() && location.getY() < Stage.GROUND_Y + VOID_Y) {
                stage.sendToHub(player);
            }
            finish(tester, player);
            return;
        }

        Station station = zone.stationAt(location);
        if (station != tester.station) {
            tester.station = station;
            stage.note(player, AntiCheatApi.NOTE_STATION, station == null ? "" : station.name());
        }
        runs(tester, player, zone, location);
        zone.tick(tester, player);
        if (location.getY() < zone.originY() + VOID_Y) {
            player.setFallDistance(0f);
            player.teleport(zone.spawn());
        }
        finish(tester, player);
    }

    private void finish(Tester tester, Player player) {
        Location location = player.getLocation();
        tester.lastX = location.getX();
        tester.lastZ = location.getZ();
        tester.hasLast = true;
        if (tester.boardDirty) {
            checklist.show(player, tester);
        }
    }

    /**
     * Starts, follows, drops and completes the runs through the zone's stations.
     */
    private void runs(Tester tester, Player player, Zone zone, Location location) {
        double dx = tester.hasLast ? location.getX() - tester.lastX : 0.0;
        double dz = tester.hasLast ? location.getZ() - tester.lastZ : 0.0;
        boolean moving = dx * dx + dz * dz > 0.0025;
        for (Station station : zone.stations()) {
            if (!station.isRun()) {
                continue;
            }
            if (zone.inside(station.start(), location)) {
                tester.runs.put(station, new Tester.Run());
                continue;
            }
            Tester.Run run = tester.runs.get(station);
            if (run == null) {
                continue;
            }
            if (!zone.inside(station.area(), location)) {
                tester.runs.remove(station);
                continue;
            }
            run.ticks++;
            if (moving) {
                run.moving++;
                if (player.isSprinting()) {
                    run.sprinting++;
                }
                if (player.isSneaking()) {
                    run.sneaking++;
                }
            }
            if (zone.inside(station.goal(), location)) {
                tester.runs.remove(station);
                stage.runCompleted(player, zone, station, run);
            }
        }
    }

    static boolean standsOn(Player player, Block block) {
        Block below = player.getLocation().subtract(0.0, 0.05, 0.0).getBlock();
        return below.equals(block);
    }
}
