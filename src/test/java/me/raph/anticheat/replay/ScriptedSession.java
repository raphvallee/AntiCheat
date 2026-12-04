package me.raph.anticheat.replay;

import me.raph.anticheat.TestFixtures;
import me.raph.anticheat.capture.Recording;
import me.raph.anticheat.capture.TraceFormat;
import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.capture.TraceStore;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.listener.CombatListener;
import me.raph.anticheat.listener.MovementListener;
import me.raph.anticheat.listener.PacketInputDispatcher;
import me.raph.anticheat.network.ClientPacket;
import me.raph.anticheat.network.ConnectionManager;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.network.PlayerConnection;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Probes;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import org.bukkit.GameMode;
import org.bukkit.entity.Pose;
import org.jspecify.annotations.Nullable;
import org.slf4j.helpers.NOPLogger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A recorded session made without a server: the real pipeline (data, dispatcher, listeners, checks) fed with
 * scripted packets, and a server that answers from a script instead of Bukkit. What it records is exactly what a
 * live server would have recorded for the same answers, so replaying it must give the same outcome.
 */
final class ScriptedSession {

    static final long START = 1_700_000_000_000L;
    static final String CONFIG = "framework:\n  setbacks: true\n";

    private ScriptedSession() {
    }

    /**
     * A {@link ServerView} that answers from a script and records like the live one.
     */
    static final class ScriptedView implements ServerView {

        private final TraceSink sink;
        private long millis;
        private long nanos;
        private int tick;
        boolean onGround = true;

        ScriptedView(TraceSink sink) {
            this.sink = sink;
        }

        void clock(long millis, long nanos, int tick) {
            this.millis = millis;
            this.nanos = nanos;
            this.tick = tick;
        }

        @Override
        public long millis() {
            return millis;
        }

        @Override
        public long nanos() {
            return nanos;
        }

        @Override
        public int tick() {
            return tick;
        }

        @Override
        public void step(Step step) {
            sink.step(step, millis, nanos, tick);
        }

        @Override
        public <T> T answer(Answer<T> question, @Nullable String argument, java.util.function.Supplier<T> live) {
            T value = question.type().cast(script(question, argument));
            sink.answer(question, argument, value);
            return value;
        }

        @Override
        public <T> T peek(Answer<T> question, @Nullable String argument, java.util.function.Supplier<T> live) {
            return question.type().cast(script(question, argument));
        }

        private @Nullable Object script(Answer<?> question, @Nullable String argument) {
            if (question == Answers.JOIN) {
                return new Probes.JoinState(7, GameMode.SURVIVAL, false, false, 0.05f, 0.1f, 20f, 20, 5f,
                        Pose.STANDING, false, false, false, List.of(), "vanilla", 0, Map.of());
            }
            if (question == Answers.LIVE) {
                return Probes.LiveState.NONE;
            }
            if (question == Answers.MOVE) {
                return new Probes.MoveProbe(onGround, false, false, false, false, false, false, false, false, false,
                        false, 0, 0, 0.1);
            }
            if (question == Answers.IN_VEHICLE || question == Answers.USABLE_ITEM) {
                return false;
            }
            if (question == Answers.SETBACK) {
                return true;
            }
            if (question == Answers.ATTRIBUTE) {
                return switch (String.valueOf(argument)) {
                    case "minecraft:movement_speed" -> 0.1;
                    case "minecraft:step_height" -> 0.6;
                    case "minecraft:jump_strength" -> 0.42;
                    case "minecraft:gravity" -> 0.08;
                    case "minecraft:entity_interaction_range" -> 3.0;
                    default -> 0.0;
                };
            }
            return null;
        }

        @Override
        public TraceSink sink() {
            return sink;
        }
    }

    static TraceHeader header() {
        return new TraceHeader(TraceFormat.VERSION, "test", "test", "26.3", 775, 775, new UUID(3, 4), "Scripted",
                "vanilla", TraceHeader.SOURCE_BOT, List.of(TraceHeader.LABEL_BOT), null, "flags-and-near-misses",
                true, CONFIG, false, TraceHeader.DEFAULT_REDACTIONS, START, 0L, null, Map.of(), List.of(), null);
    }

    /**
     * The real pipeline of one scripted player, joined: what {@link #play} drives.
     */
    static final class Rig {

        final ScriptedView view;
        final PluginConfig config;
        final PlayerDataManager manager;
        final PacketInputDispatcher dispatcher;
        final PlayerData data;

        private Rig(ScriptedView view, PluginConfig config, PlayerDataManager manager,
                    PacketInputDispatcher dispatcher, PlayerData data) {
            this.view = view;
            this.config = config;
            this.manager = manager;
            this.dispatcher = dispatcher;
            this.data = data;
        }
    }

    /**
     * Joins the scripted player at {@link #START}, recording into {@code sink}.
     */
    static Rig join(TraceSink sink) throws Exception {
        CheckRegistry registry = CheckRegistry.defaults();
        PluginConfig config = ConfigManager.parse(CONFIG, registry.ids(), new ArrayList<>());
        PlayerDataManager manager = new PlayerDataManager(TestFixtures.plugin(), () -> config, violation -> {
        }, registry, new ConnectionManager());
        PacketInputDispatcher dispatcher = new PacketInputDispatcher(manager, new MovementListener(manager),
                new CombatListener(manager), () -> config, NOPLogger.NOP_LOGGER);

        ScriptedView view = new ScriptedView(sink);
        view.clock(START, 0L, 0);
        view.step(Step.JOIN);
        PlayerData data = new PlayerData(TestFixtures.player("Scripted", false), TestFixtures.plugin(),
                () -> config, violation -> {
        }, registry, new PlayerConnection(null), view);
        data.setPredictionAvailable(false);
        data.join(PlayerDataManager.JOIN_EXEMPT_MS);
        return new Rig(view, config, manager, dispatcher, data);
    }

    /**
     * Plays server ticks {@code 1} to {@code ticks}: a walk with a burst of impossible speed every 300 ticks (ticks
     * 100 to 139, 400 to 439...), a pitch beyond 90 degrees 10 ticks before each burst, transactions answered two
     * ticks later, an answer to a transaction never sent, a decay every second and a config reload.
     */
    static void play(Rig rig, int ticks) {
        ScriptedView view = rig.view;
        PlayerData data = rig.data;
        PacketInputDispatcher dispatcher = rig.dispatcher;
        double x = 0.0;
        for (int tick = 1; tick <= ticks; tick++) {
            long millis = START + tick * 50L;
            long nanos = tick * 50_000_000L;
            view.clock(millis, nanos, tick);
            data.beginStep(Step.DRAIN);
            List<PacketInput> inputs = new ArrayList<>();
            inputs.add(new ServerPacket.Transaction(PlayerConnection.transactionId(tick)));
            if (tick > 2) {
                inputs.add(new ClientPacket.Pong(PlayerConnection.transactionId(tick - 2)));
            }
            int phase = tick % 300;
            boolean burst = phase >= 100 && phase < 140;
            x += burst ? 1.2 : 0.2;
            float pitch = phase == 90 ? 95f : 10f;
            inputs.add(new ClientPacket.Flying(x, 64.0, 0.0, 0f, pitch, true, true, true, false));
            inputs.add(new ClientPacket.TickEnd());
            if (tick == 150) {
                inputs.add(new ClientPacket.Pong(PlayerConnection.transactionId(1_000_000)));
            }
            long received = nanos - 5_000_000L;
            for (PacketInput input : inputs) {
                dispatcher.process(data, input, received);
                received += 100_000L;
            }
            dispatcher.finishDrain(data);
            data.beginStep(Step.TICK);
            data.serverTick();
            if (tick % 20 == 0) {
                data.apply(new ServerEvent.Decay(0.25));
            }
            if (tick == 120) {
                data.applyConfig(rig.config, CONFIG);
            }
        }
    }

    /**
     * Records {@code ticks} server ticks of {@link #play}. Returns the kept trace.
     */
    static Path record(Path root, int ticks) throws Exception {
        TraceStore store = new TraceStore(root, NOPLogger.NOP_LOGGER);
        AtomicReference<Path> kept = new AtomicReference<>();
        Recording recording = new Recording(store, NOPLogger.NOP_LOGGER, "scripted", header(), true, 30_000L,
                ended -> {
                    try {
                        kept.set(store.finish(ended.finish()).get(10, TimeUnit.SECONDS).kept());
                    } catch (Exception e) {
                        throw new AssertionError(e);
                    }
                });
        play(join(recording), ticks);
        recording.end("quit", START + ticks * 50L);
        store.close(5000L);
        return kept.get();
    }
}
