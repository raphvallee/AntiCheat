package me.raph.anticheat.capture;

import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.data.PlayerDataManager;
import me.raph.anticheat.latency.TransactionTracker;
import me.raph.anticheat.listener.PacketInputDispatcher;
import me.raph.anticheat.network.PacketInput;
import me.raph.anticheat.network.ServerPacket;
import me.raph.anticheat.server.Answer;
import me.raph.anticheat.server.Answers;
import me.raph.anticheat.server.Outcome;
import me.raph.anticheat.server.ServerEvent;
import me.raph.anticheat.server.ServerView;
import me.raph.anticheat.server.Step;
import me.raph.anticheat.server.TraceSink;
import me.raph.anticheat.update.Vec3;
import org.jspecify.annotations.Nullable;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.function.Supplier;

/**
 * Builds keyframes: where the replay of a window saved from a rolling buffer starts (section 2.4 of the plan).
 *
 * <p>A replay can only start from a join, so a keyframe is a join made on the side: a throwaway {@link PlayerData}
 * is created for the player as if they had just joined, and every question it asks the server is recorded. The
 * events that bring the pipeline to its live state (VL, bypass, exemptions) and the server packets that rebuild the
 * client view (tracked entities, vehicles, attributes, cooldowns...) are then applied to it, and recorded too. A
 * replay that starts at the keyframe does exactly the same, so it asks the same questions in the same order: it is
 * strict even mid-session. What a keyframe cannot carry (a check's history, a movement in progress) is why the first
 * {@link #WARMUP_MS} of a window do not count.
 *
 * <p>Main thread only.
 */
public final class Keyframes {

    /**
     * Outcomes in the first part of a window replay are not compared: the join exemption a keyframe starts with,
     * then 2 seconds for the checks to rebuild what they remember.
     */
    public static final long WARMUP_MS = PlayerDataManager.JOIN_EXEMPT_MS + 2000L;

    private final PlayerDataManager manager;
    private final PacketInputDispatcher dispatcher;

    public Keyframes(PlayerDataManager manager, PacketInputDispatcher dispatcher) {
        this.manager = manager;
        this.dispatcher = dispatcher;
    }

    /**
     * The keyframe of {@code live} at the step that just started, as framed trace entries: a join step, what a
     * fresh data asks the server, then the restoring events and server packets.
     */
    public byte[] build(PlayerData live) throws IOException {
        ServerView source = live.server();
        Collector collector = new Collector();
        KeyframeView view = new KeyframeView(source, collector);
        view.step(Step.JOIN);
        PlayerData shadow = manager.detached(live.player(), view);
        shadow.join(PlayerDataManager.JOIN_EXEMPT_MS);
        for (ServerEvent event : live.keyframeEvents()) {
            shadow.apply(event);
        }
        long nanos = source.nanos();
        for (ServerPacket packet : live.clientState().snapshot()) {
            dispatcher.process(shadow, packet, nanos);
        }
        // What the client has not answered yet: without them, its answers in the window would be unknown pongs and
        // confirms. Transactions keep the time they left, so round trips measured in the window stay the same.
        for (TransactionTracker.InFlight sent : live.latency().inFlight()) {
            dispatcher.process(shadow, new ServerPacket.Transaction(sent.id()), sent.nanoTime());
        }
        int teleport = live.teleports().awaitedId();
        if (teleport >= 0) {
            // Only the id is used: the position comes from the client's confirm.
            dispatcher.process(shadow, new ServerPacket.Teleport(teleport, new Vec3(0.0, 0.0, 0.0), 0f, 0f, 0), nanos);
        }
        return collector.bytes();
    }

    /**
     * The view of the throwaway data: the live clock of the step that just started, answers read on the side
     * ({@link ServerView#peek}) and recorded into the keyframe. A setback is never carried out: the shadow must not
     * move the real player.
     */
    static final class KeyframeView implements ServerView {

        private final ServerView source;
        private final TraceSink sink;
        private final long millis;
        private final long nanos;
        private final int tick;

        KeyframeView(ServerView source, TraceSink sink) {
            this.source = source;
            this.sink = sink;
            this.millis = source.millis();
            this.nanos = source.nanos();
            this.tick = source.tick();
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
        public <T> T answer(Answer<T> question, @Nullable String argument, Supplier<T> live) {
            T value = question == Answers.SETBACK ? question.type().cast(Boolean.FALSE)
                    : source.peek(question, argument, live);
            sink.answer(question, argument, value);
            return value;
        }

        @Override
        public TraceSink sink() {
            return sink;
        }
    }

    /**
     * Frames every entry of the keyframe. The throwaway data's outcomes are kept too: a replay produces them at the
     * same point, inside the warm-up.
     */
    static final class Collector implements TraceSink {

        private final ByteArrayOutputStream bytes = new ByteArrayOutputStream(4096);
        private final DataOutputStream out = new DataOutputStream(bytes);
        private @Nullable IOException failure;

        private void write(TraceEntry entry) {
            if (failure != null) {
                return;
            }
            try {
                TraceFormat.writeEntry(out, entry.tag(), TraceEntry.encode(entry));
            } catch (IOException e) {
                failure = e;
            }
        }

        @Override
        public void step(Step step, long millis, long nanos, int tick) {
            write(new TraceEntry.StepEntry(step, millis, nanos, tick));
        }

        @Override
        public void input(PacketInput input, long nanos) {
            write(new TraceEntry.InputEntry(nanos, Redaction.apply(input)));
        }

        @Override
        public <T> void answer(Answer<T> question, @Nullable String argument, @Nullable T value) {
            write(new TraceEntry.AnswerEntry(question, argument, value));
        }

        @Override
        public void event(ServerEvent event) {
            write(new TraceEntry.EventEntry(event));
        }

        @Override
        public void outcome(Outcome outcome) {
            write(new TraceEntry.OutcomeEntry(outcome));
        }

        @Override
        public boolean wantsNearMisses() {
            return false;
        }

        byte[] bytes() throws IOException {
            if (failure != null) {
                throw failure;
            }
            return bytes.toByteArray();
        }
    }
}
