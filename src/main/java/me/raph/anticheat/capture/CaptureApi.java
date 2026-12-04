package me.raph.anticheat.capture;

import me.raph.anticheat.api.AntiCheatApi;
import org.bukkit.entity.Player;
import org.jspecify.annotations.Nullable;

import java.nio.file.Path;
import java.util.Set;

/**
 * The {@link AntiCheatApi} service, backed by the flight recorder.
 */
public final class CaptureApi implements AntiCheatApi {

    private final CaptureManager capture;

    public CaptureApi(CaptureManager capture) {
        this.capture = capture;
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
}
