package me.raph.anticheat.capture;

import me.raph.anticheat.api.AntiCheatApi;
import me.raph.anticheat.api.PerformanceProfile;
import me.raph.anticheat.profile.Profiler;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Set;

/**
 * The {@link AntiCheatApi} service, backed by the flight recorder and the profiler.
 */
public final class CaptureApi implements AntiCheatApi {

    private final CaptureManager capture;
    private final Profiler profiler;

    public CaptureApi(CaptureManager capture, Profiler profiler) {
        this.capture = capture;
        this.profiler = profiler;
    }

    @Override
    public boolean isRecorded(Player player) {
        return capture.recording(player.getUniqueId()) != null;
    }

    @Override
    public @Nullable Path keptTrace(Player player) {
        return capture.keptTrace(player.getUniqueId());
    }

    @Override
    public boolean note(Player player, String kind, String text) {
        return capture.note(player.getUniqueId(), kind, text);
    }

    @Override
    public boolean label(Player player, String label) {
        return capture.label(player.getUniqueId(), label);
    }

    @Override
    public Set<String> exemptions(Player player) {
        return capture.exemptions(player.getUniqueId());
    }

    @Override
    public double takePredictionOffset(Player player) {
        return capture.takePredictionOffset(player.getUniqueId());
    }

    @Override
    public void startProfiling() {
        profiler.start();
    }

    @Override
    public @Nullable PerformanceProfile profile() {
        return profiler.snapshot();
    }
}
