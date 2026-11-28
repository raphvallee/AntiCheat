# Architecture

## Rules (do not break these)

1. **Checks never register Bukkit listeners or packet listeners.** Only classes in `listener/` do that.
2. **There is one dispatch path:** listener, then update the shared tracker state *once*, then build an
   immutable update object, then `PlayerData.handleX(update)`, then the checks that implement the matching
   handler interface.
3. **Checks never receive Bukkit `Event` objects.** They receive the plugin's own update records (`MoveUpdate`,
   `AttackUpdate`, ...), so the input source can later change from Bukkit events to packets
   without touching any check.
4. **Every player gets their own instance of every check.** A check keeps its state in plain instance
   fields. No `Map<UUID, ...>` inside checks.
5. **A check only detects and calls `flag(debug)`.** It never kicks, bans, broadcasts or runs commands.
   That is all `ViolationHandler`'s job.
6. **Exemptions are handled centrally** in `PlayerData` / `ExemptionManager`, never duplicated across checks.
7. **Thread safety:** check logic must be pure computation on the plugin's own data. Any Bukkit API call with
   side effects (kick, dispatch command, send message) is scheduled onto the main thread by
   `ViolationHandler` (through `util/MainThread`).
8. **Adding a new check means:** one new class annotated with `@CheckInfo`, implementing one or more handler
   interfaces, plus one line in `CheckRegistry`. Nothing else should need to change.

## Dispatch flow

```
PlayerMoveEvent ──► MovementListener
                      │ exemptions().refresh(player)        (live states: game mode, flight, elytra, ...)
                      │ movement().process(from, to, tick)  (tracker updated once, world scanned once)
                      ▼
                    MoveUpdate (immutable record)
                      │
                      ▼
                    PlayerData.handleMove(update) ──► each active MovementHandler check (own try/catch)
                      │
                      ▼
                    exemptions().consumeMove()          (ends move limited exemptions, such as teleports)

VehicleMoveEvent ──► MovementListener ──► movement().processVehicleMove(...)   (riders get no move event)

PrePlayerAttackEntityEvent ──► CombatListener          (real attacks only, not plugin damage)
                      │ combat().process(target, now, tick)
                      ▼
                    AttackUpdate ──► PlayerData.handleAttack(update) ──► each CombatHandler check

Scheduler, every tick ──► PlayerDataManager.tick() ──► refresh exemptions, PlayerData.handleTick()
Scheduler, every 20 ticks ──► PlayerDataManager.secondTick() ──► permission cache, debug session permission,
                                                                  VL decay, saved VL pruning

Check.flag(debug)
  │ ignored if disabled, exempt for the check's category, or bypass
  ▼
Violation (record) ──► ViolationHandler.handle
                         ├─ main thread: AlertManager (rate limited, staff with alerts on)
                         ├─ main thread, next tick: PunishmentManager (commands of crossed thresholds)
                         └─ log thread:  ViolationLog (bounded queue, rotated violations.log)
```

Punishments always run on a later tick: a kick fires `PlayerQuitEvent` at once, and must not drop the player's
data while their checks are still running. Once a player quits, their `PlayerData` is marked removed: dispatch
stops and later flags are discarded.

## Player lifecycle

`PlayerDataManager.create` (join, or plugin enable for players already online) builds the data, applies the join
exemption and restores the VL saved when the player last left, minus the decay they would have had online.
`remove` (quit) marks the data removed and saves the VL. Saved VL is forgotten once fully decayed, or after
30 minutes.

## Packages

| Package         | Contents                                                                     |
|-----------------|------------------------------------------------------------------------------|
| `check`         | `Check` base class, `@CheckInfo`, `CheckCategory`, `CheckRegistry`           |
| `check.handler` | `MovementHandler`, `CombatHandler`, `TickHandler`                            |
| `check.impl`    | the checks                                                                   |
| `data`          | `PlayerData`, `PlayerDataManager`, `ExemptionManager`, `ExemptType`          |
| `data.tracker`  | `MovementTracker`, `CombatTracker`: shared state, updated once per event     |
| `update`        | immutable inputs of the checks (`MoveUpdate`, `AttackUpdate`, `Vec3`, `Box`) |
| `listener`      | the only Bukkit listeners                                                    |
| `violation`     | `Violation`, `ViolationHandler`, `AlertManager`, `PunishmentManager`         |
| `config`        | `PluginConfig`, `CheckConfig` records, `ConfigManager` (reload)              |
| `command`       | `/ac`                                                                        |
| `util`          | `MathUtil` (pure), `LocationUtil` (world queries, main thread), `MainThread` |

## Exemptions

`ExemptionManager` combines timed exemptions (join, teleport, velocity, world change, game mode change) with
live ones (creative/spectator, flying, gliding, vehicle, swimming, riptide). Live states are snapshotted on the
main thread before every move and every tick, and each keeps a short grace period after it ends.

- Teleports and respawns exempt only the next few moves (at most 1 second), so chained ender pearls do not keep a
  player exempt.
- Velocity (`PlayerVelocityEvent`, and Paper's `EntityKnockbackEvent` for explosion and wind charge knockback,
  which sends no velocity event) exempts for an estimate of how long that velocity lasts: airtime plus ground
  friction plus latency, between 250 ms and 3 s.

Each `CheckCategory` maps to a set of exemptions: movement and player checks honour all of them, combat checks
only join, teleport, world change and game mode (otherwise every hit taken would exempt the attacker).

## Error isolation

`PlayerData` calls each check in its own try/catch. A check that throws is logged once with its id and stack
trace, then turned off for that player only. The others keep running.

## Moving to packets (phase 7)

Only listeners and trackers change: a packet listener builds the same `MoveUpdate`. If a check would have to
change, the update record is missing something; fix the record instead. Packet listeners run off the main
thread, so world reads (`LocationUtil`), `ExemptionManager.refresh` and check state (`vl`, `buffer`) need
revisiting against rule 7.
