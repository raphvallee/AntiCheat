package me.raph.anticheat.replay;

import me.raph.anticheat.capture.TraceEntry;
import me.raph.anticheat.capture.TraceHeader;
import me.raph.anticheat.capture.TraceReader;
import me.raph.anticheat.check.CheckRegistry;
import me.raph.anticheat.config.ConfigManager;
import me.raph.anticheat.config.PluginConfig;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.listener.CombatListener;
import me.raph.anticheat.listener.MovementListener;
import me.raph.anticheat.listener.PacketInputDispatcher;
import me.raph.anticheat.network.ConnectionManager;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.network.PlayerConnection;
import me.raph.anticheat.profile.Profiler;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jspecify.annotations.Nullable;
import org.slf4j.helpers.NOPLogger;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Replays a trace through the real pipeline, without a server: the same {@link PlayerData}, checks, dispatcher and
 * listeners as live, fed with the recorded inputs, answers and events.
 *
 * <p>The walk mirrors what the server did:
 * <ul>
 *   <li>{@code JOIN} step: the data is created (it reads the recorded join answer), then {@link PlayerData#join};</li>
 *   <li>{@code DRAIN} step: each recorded input goes through {@link PacketInputDispatcher#process}, and the recorded
 *       {@code IN_VEHICLE} answer marks {@link PacketInputDispatcher#finishDrain};</li>
 *   <li>{@code TICK} step: {@link PlayerData#serverTick};</li>
 *   <li>events are applied where they were recorded (a config reload swaps the config first).</li>
 * </ul>
 * Only one player per trace. Not thread safe. {@link Session} walks the same replay one server tick at a time, so the
 * benchmark can run many players at once.
 */
public final class ReplayHarness {

    private ReplayHarness() {
    }

    /**
     * How closely the pipeline must ask what the trace recorded.
     */
    public enum Mode {
        /**
         * Exactly the recorded questions, in order: for the build that recorded the trace (fidelity). The warm-up
         * of a window saved from a rolling buffer is the exception: lenient, and not counted.
         */
        STRICT,
        /**
         * For traces recorded by another build, which may read the server differently: answers are matched by
         * question within each input, missing ones are filled in, unused ones skipped, and all of it is counted
         * ({@link ReplayResult#approximations()}).
         */
        LENIENT
    }

    /**
     * Replays one trace with the current build, strictly.
     */
    public static ReplayResult replay(Path trace) throws IOException {
        return replay(trace, Mode.STRICT);
    }

    public static ReplayResult replay(Path trace, Mode mode) throws IOException {
        OfflinePacketEvents.install();
        try (TraceReader reader = TraceReader.open(trace)) {
            return new Run(new TraceCursor(reader), mode == Mode.LENIENT, Profiler.NONE).run();
        }
    }

    /**
     * Collects what the replayed pipeline holds against the player.
     */
    private static final class ReplaySink implements TraceSink {

        private final List<Outcome> outcomes = new ArrayList<>();
        private final boolean nearMisses;

        ReplaySink(boolean nearMisses) {
            this.nearMisses = nearMisses;
        }

        @Override
        public void step(Step step, long millis, long nanos, int tick) {
        }

        @Override
        public void input(PacketInput input, long nanos) {
        }

        @Override
        public <T> void answer(Answer<T> question, @Nullable String argument, @Nullable T value) {
        }

        @Override
        public void event(ServerEvent event) {
        }

        @Override
        public void outcome(Outcome outcome) {
            outcomes.add(outcome);
        }

        @Override
        public boolean wantsNearMisses() {
            return nearMisses;
        }
    }

    private static final class Run {

        private final TraceCursor cursor;
        private final boolean lenient;
        private final Profiler profiler;
        private final List<Outcome> recorded = new ArrayList<>();
        private final AtomicReference<PluginConfig> config = new AtomicReference<>();
        private final CheckRegistry registry = CheckRegistry.defaults();
        private TraceHeader header;
        private ReplaySink sink;
        private ReplayServerView view;
        private PacketInputDispatcher dispatcher;
        private Plugin plugin;
        private @Nullable PlayerData data;
        private boolean inDrain;
        /**
         * In the warm-up of a window saved from a rolling buffer: lenient whatever the mode, see
         * {@link ReplayServerView}.
         */
        private boolean warmup;
        /**
         * Set by the TICK step once its tick is replayed, read by {@link #advanceTick()}.
         */
        private boolean tickWalked;
        private boolean ended;
        private @Nullable ReplayFailure failure;
        private int inputs;
        private int ticks;
        private int unused;

        Run(TraceCursor cursor, boolean lenient, Profiler profiler) {
            this.cursor = cursor;
            this.lenient = lenient;
            this.profiler = profiler;
        }

        ReplayResult run() {
            start();
            boolean more = true;
            while (more) {
                more = advanceTick();
            }
            return result();
        }

        /**
         * Everything before the first entry is walked: the header, the config, the view and the pipeline.
         */
        void start() {
            if (!(cursor.next() instanceof TraceEntry.Header first)) {
                throw new ReplayFailure(ReplayFailure.Kind.BAD_TRACE, "the trace does not start with a header");
            }
            header = first.header();
            config.set(parseConfig(header.config()));
            sink = new ReplaySink(header.nearMisses());
            view = new ReplayServerView(cursor, sink, lenient);
            plugin = plugin();
            PlayerDataManager manager = new PlayerDataManager(plugin, config::get, violation -> {
            }, registry, new ConnectionManager());
            dispatcher = new PacketInputDispatcher(manager, new MovementListener(manager),
                    new CombatListener(manager), config::get, NOPLogger.NOP_LOGGER);
            view.route(this::applyEvent, recorded::add);
        }

        /**
         * Walks the entries up to and including the next server tick. Returns true after a tick, false when the walk
         * is over: at the end entry, at the end of the trace, or at a failure, which is kept for {@link #result()}.
         */
        boolean advanceTick() {
            if (ended || failure != null) {
                return false;
            }
            try {
                TraceEntry entry;
                while (!ended && (entry = cursor.peek()) != null) {
                    if (inDrain && data != null && entry instanceof TraceEntry.AnswerEntry answer
                            && answer.question() == Answers.IN_VEHICLE) {
                        // The answer that ends a drain: finishDrain asks it, the view serves it.
                        inDrain = false;
                        dispatcher.finishDrain(data);
                    } else {
                        cursor.next();
                        ended = walk(entry, plugin);
                    }
                    ReplayFailure seen = view.failure();
                    if (seen != null) {
                        throw seen;
                    }
                    if (tickWalked) {
                        tickWalked = false;
                        return true;
                    }
                }
            } catch (ReplayFailure e) {
                failure = e;
            }
            return false;
        }

        /**
         * What was replayed so far: the whole replay once {@link #advanceTick()} returned false.
         */
        ReplayResult result() {
            return new ReplayResult(header, recorded, sink.outcomes, failure, inputs, ticks,
                    !ended && cursor.truncated(),
                    new ReplayResult.Approximations(view.reordered(), view.filled(), unused));
        }

        /**
         * @return true at the end entry
         */
        private boolean walk(TraceEntry entry, Plugin plugin) {
            switch (entry) {
                case TraceEntry.StepEntry step -> step(step, plugin);
                case TraceEntry.InputEntry input -> {
                    requireData("an input");
                    inputs++;
                    dispatcher.process(data, input.input(), input.nanos());
                }
                case TraceEntry.AnswerEntry answer -> {
                    if (warmup) {
                        break;
                    }
                    if (!lenient) {
                        throw view.fail(ReplayFailure.Kind.DESYNC, "the trace answered " + answer.question().name()
                                + " (entry " + cursor.index() + "), but the replay did not ask it");
                    }
                    unused++;
                }
                case TraceEntry.EventEntry event -> applyEvent(event.event());
                case TraceEntry.OutcomeEntry outcome -> recorded.add(outcome.outcome());
                case TraceEntry.Note ignored -> {
                }
                case TraceEntry.End ignored -> {
                    return true;
                }
                case TraceEntry.Header ignored -> throw new ReplayFailure(ReplayFailure.Kind.BAD_TRACE,
                        "a second header at entry " + cursor.index());
            }
            return false;
        }

        private void step(TraceEntry.StepEntry step, Plugin plugin) {
            view.clock(step);
            warmup = header.window() != null && step.millis() < header.warmupEndMillis();
            view.warmup(warmup);
            inDrain = false;
            switch (step.step()) {
                case JOIN -> {
                    if (data != null) {
                        throw new ReplayFailure(ReplayFailure.Kind.BAD_TRACE, "a second join at entry "
                                + cursor.index());
                    }
                    data = new PlayerData(player(header.player(), header.playerName()), plugin, config::get,
                            violation -> {
                            }, registry, new PlayerConnection(null), view);
                    data.setProfiler(profiler);
                    data.join(PlayerDataManager.JOIN_EXEMPT_MS);
                }
                case DRAIN -> {
                    requireData("a drain");
                    data.beginStep(Step.DRAIN);
                    inDrain = true;
                }
                case TICK -> {
                    requireData("a tick");
                    ticks++;
                    data.beginStep(Step.TICK);
                    data.serverTick();
                    tickWalked = true;
                }
            }
        }

        private void applyEvent(ServerEvent event) {
            requireData("an event");
            if (event instanceof ServerEvent.Config reload) {
                config.set(parseConfig(reload.yaml()));
            }
            data.apply(event);
        }

        private void requireData(String what) {
            if (data == null) {
                throw new ReplayFailure(ReplayFailure.Kind.BAD_TRACE, what + " before the join, at entry "
                        + cursor.index());
            }
        }

        private PluginConfig parseConfig(String yaml) {
            List<String> warnings = new ArrayList<>();
            try {
                return ConfigManager.parse(yaml, registry.ids(), warnings);
            } catch (ConfigManager.ConfigException e) {
                throw new ReplayFailure(ReplayFailure.Kind.BAD_TRACE, "the recorded config cannot be read: "
                        + e.getMessage());
            }
        }
    }

    /**
     * A trace decoded once, to be shared by many sessions.
     *
     * @param entries   every entry of the trace, in order
     * @param truncated whether the file ended in the middle of an entry
     */
    public record Loaded(List<TraceEntry> entries, boolean truncated) {
    }

    /**
     * A replay walked one server tick at a time, for the benchmark. Not thread safe.
     */
    public static final class Session {

        private final Run run;

        private Session(Run run) {
            this.run = run;
        }

        /**
         * Opens a replay of {@code trace}, at its start: the header is checked and the pipeline is built, but no
         * entry is walked yet. Only the first call to {@link #advanceTick()} walks the join.
         *
         * @throws ReplayFailure if the trace does not start with a header, or its config cannot be read
         */
        public static Session open(Loaded trace, Mode mode, Profiler profiler) {
            OfflinePacketEvents.install();
            Run run = new Run(new TraceCursor(trace.entries(), trace.truncated()), mode == Mode.LENIENT, profiler);
            run.start();
            return new Session(run);
        }

        /**
         * Walks the trace up to and including the next server tick.
         *
         * @return true after a tick, false once the walk is over (see {@link #result()} for why)
         */
        public boolean advanceTick() {
            return run.advanceTick();
        }

        /**
         * What was replayed so far: the whole replay once {@link #advanceTick()} returned false.
         */
        public ReplayResult result() {
            return run.result();
        }

        /**
         * Reads every entry of a trace once, for {@link #open}. Decoding needs the packet registries, so they are
         * installed here too.
         */
        public static Loaded load(Path trace) throws IOException {
            OfflinePacketEvents.install();
            List<TraceEntry> entries = new ArrayList<>();
            try (TraceReader reader = TraceReader.open(trace)) {
                TraceEntry entry;
                while ((entry = reader.next()) != null) {
                    entries.add(entry);
                }
                return new Loaded(List.copyOf(entries), reader.truncated());
            }
        }
    }

    /**
     * The recorded player: its identity, and nothing else. Any other read means the pipeline went around
     * {@link me.raph.anticheat.server.ServerView}; it fails the replay, since its live value was never recorded.
     */
    static Player player(UUID uuid, String name) {
        return (Player) Proxy.newProxyInstance(Player.class.getClassLoader(), new Class<?>[]{Player.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getUniqueId" -> uuid;
                    case "getName" -> name;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> uuid.hashCode();
                    case "toString" -> "ReplayPlayer[" + name + "]";
                    // Output only: nothing to replay.
                    case "sendMessage", "sendActionBar", "sendRichMessage", "sendPlainMessage" -> null;
                    default -> throw new ReplayFailure(ReplayFailure.Kind.UNREPLAYABLE, "Player."
                            + method.getName() + " was read outside ServerView, so its live value is not in the"
                            + " trace");
                });
    }

    /**
     * A disabled plugin with a silent logger: disabled, so nothing schedules tasks.
     */
    static Plugin plugin() {
        return (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getSLF4JLogger" -> NOPLogger.NOP_LOGGER;
                    case "getName" -> "AntiCheat";
                    case "isEnabled" -> false;
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "ReplayPlugin";
                    default -> {
                        Class<?> type = method.getReturnType();
                        if (type == boolean.class) {
                            yield false;
                        }
                        if (type == long.class) {
                            yield 0L;
                        }
                        if (type == double.class) {
                            yield 0.0;
                        }
                        if (type == float.class) {
                            yield 0f;
                        }
                        if (type == int.class) {
                            yield 0;
                        }
                        yield null;
                    }
                });
    }
}
