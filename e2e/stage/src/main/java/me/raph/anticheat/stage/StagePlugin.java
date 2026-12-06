package me.raph.anticheat.stage;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.stage.line.LineMode;
import me.raph.anticheat.stage.line.LineSettings;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;
import org.jspecify.annotations.Nullable;

import java.util.List;
import java.util.Locale;

/**
 * The Proving Ground stage (docs/false-positive-testing.md, module 3): a test-only plugin that applies the test
 * server profile to AntiCheat, builds the test map, runs the zone checklists and shows every flag to the tester who
 * caused it. In {@code line} mode it runs The Line for the client agents instead (section 4.4). Never install it on
 * a real server: it rewrites AntiCheat's config and replaces inventories.
 */
public final class StagePlugin extends JavaPlugin {

    static final String MODE_PROVING_GROUND = "proving-ground";
    static final String MODE_LINE = "line";

    private @Nullable Stage stage;

    /**
     * {@code proving-ground} or {@code line}: the config's {@code mode}, unless the system property
     * {@code stage.mode} says otherwise (the Line server task sets it).
     */
    private String mode() {
        return System.getProperty("stage.mode", getConfig().getString("mode", MODE_PROVING_GROUND))
                     .trim().toLowerCase(Locale.ROOT);
    }

    @Override
    public void onLoad() {
        saveDefaultConfig();
        Plugin antiCheat = getServer().getPluginManager().getPlugin("AntiCheat");
        if (antiCheat == null) {
            getSLF4JLogger().error("AntiCheat is not loaded: the profile is not applied");
            return;
        }
        boolean line = mode().equals(MODE_LINE);
        String profile = line ? Profile.LINE : getConfig().getString("profile", Profile.PROVING_GROUND);
        List<String> bots = line ? LineSettings.read(getConfig(), getSLF4JLogger()).bots() : List.of();
        Profile.apply(profile, bots, getDataFolder().getParentFile(), antiCheat, getSLF4JLogger());
    }

    @Override
    public void onEnable() {
        AntiCheatApi api = AntiCheatApi.get();
        if (api == null) {
            getSLF4JLogger().error("The AntiCheat API is not available: the stage stays off");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        String mode = mode();
        if (mode.equals(MODE_LINE)) {
            new LineMode(this, api, LineSettings.read(getConfig(), getSLF4JLogger())).start();
            return;
        }
        if (!mode.equals(MODE_PROVING_GROUND)) {
            getSLF4JLogger().warn("Unknown stage mode '{}', expected {} or {}: running the Proving Ground", mode,
                    MODE_PROVING_GROUND, MODE_LINE);
        }
        Stage stage = new Stage(this, api, getConfig().getString("world", "proving_ground"));
        this.stage = stage;
        Checklist checklist = new Checklist(stage);
        stage.setChecklist(checklist);
        stage.buildIfNeeded();

        FlagFeed feed = new FlagFeed(stage);
        Sessions sessions = new Sessions(stage, checklist, feed,
                new SessionReport(stage, getDataFolder().toPath().resolve("sessions"), getSLF4JLogger()));
        PluginManager plugins = getServer().getPluginManager();
        plugins.registerEvents(sessions, this);
        plugins.registerEvents(feed, this);
        plugins.registerEvents(new Protection(stage), this);
        getServer().getScheduler().runTaskTimer(this, sessions::tick, 1L, 1L);

        PgCommand command = new PgCommand(stage);
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS,
                event -> event.registrar().register(command.build(), "Proving Ground: summary, notes, resets"));
        getSLF4JLogger().info("Proving Ground ready in world {}", stage.world().getName());
    }

    @Override
    public @Nullable ChunkGenerator getDefaultWorldGenerator(String worldName, @Nullable String id) {
        return new VoidGenerator();
    }

    @Nullable Stage stage() {
        return stage;
    }
}
