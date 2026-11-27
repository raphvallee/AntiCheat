package me.raph.anticheat.violation;

import me.raph.anticheat.check.CheckCategory;

import java.util.UUID;

/**
 * One failed check, passed from {@link me.raph.anticheat.check.Check#flag(String)} to {@link ViolationHandler}.
 *
 * @param playerId     player UUID
 * @param playerName   player name at the time of the flag
 * @param checkId      check id, for example {@code "SpeedA"}
 * @param category     check category
 * @param experimental whether the check is experimental (never punished)
 * @param previousVl   VL before this flag
 * @param vl           VL after this flag
 * @param debug        check supplied details
 * @param timestamp    epoch millis
 */
public record Violation(
        UUID playerId,
        String playerName,
        String checkId,
        CheckCategory category,
        boolean experimental,
        double previousVl,
        double vl,
        String debug,
        long timestamp
) {
}
