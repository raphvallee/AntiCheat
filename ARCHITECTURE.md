# Architecture

## Rules (do not break these)

1. **Checks never register Bukkit listeners or packet listeners.** Only classes in `listener/` do that.
2. **There is one dispatch path:** listener, then update the shared tracker state *once*, then build an
   immutable update object, then `PlayerData.handleX(update)`, then the checks that implement the matching
   handler interface.
3. **Checks never receive Bukkit `Event` objects or packets.** They receive the plugin's own update records
   (`MoveUpdate`, `AttackUpdate`, ...), so the input source can change (it moved from Bukkit events to packets)
   without touching any check.
4. **Every player gets their own instance of every check.** A check keeps its state in plain instance
   fields. No `Map<UUID, ...>` inside checks.
5. **A check only detects and calls `flag(debug)`.** It never kicks, bans, broadcasts or runs commands.
   That is all `ViolationHandler`'s job.
6. **Exemptions are handled centrally** in `PlayerData` / `ExemptionManager`, never duplicated across checks.
7. **Thread safety:** trackers and checks run on the main thread only. Packet listeners run on Netty threads
   and only copy packet values into the player's `PacketInbox`; they never read the world, the player or
   `PlayerData` beyond the inbox. Check logic must be pure computation on the plugin's own data. Any Bukkit API
   call with side effects (kick, dispatch command, send message) is scheduled onto the main thread by
   `ViolationHandler` (through `util/MainThread`).
8. **Adding a new check means:** one new class annotated with `@CheckInfo`, implementing one or more handler
   interfaces, plus one line in `CheckRegistry`. Nothing else should need to change.

## Dispatch flow

```
Netty thread                                     Main thread, start of every tick
────────────                                     ────────────────────────────────
PacketCaptureListener (PacketEvents, MONITOR)    PacketInputDispatcher.tick()
  │ move with position, attack,                    │ drains each PacketInbox in arrival order
  │ teleport sent, teleport confirm                ├─ TeleportSent / TeleportConfirm ──► TeleportTracker,
  ▼                                                │    resync the movement baseline on confirm
PacketInput (record) ──► PlayerData.inbox() ──────►├─ Move ──► dropped while a teleport is pending,
                         (bounded, any thread)     │           sets the baseline after a resync, else ▼
                                                   └─ Attack ──► CombatListener (see below)

MovementListener.handleMove
                      │ exemptions().refresh(player)            (live states: game mode, flight, elytra, ...)
                      │ movement().process(to, onGround, tick)  (tracker updated once, world scanned once)
                      ▼
                    MoveUpdate (immutable record)
                      │
                      ▼
                    PlayerData.handleMove(update) ──► each active MovementHandler check (own try/catch)
                      │
                      ▼
                    exemptions().consumeMove()          (ends move limited exemptions, such as teleports)

VehicleMoveEvent ──► MovementListener ──► movement().processVehicleMove(...)   (riders send no position)

CombatListener.handleAttack            (entity id resolved on the main thread, packet only entities skipped)
                      │ combat().process(target, receivedAt, tick)
                      ▼
                    AttackUpdate ──► PlayerData.handleAttack(update) ──► each CombatHandler check

Scheduler, every tick ──► PacketInputDispatcher.tick(), then
                          PlayerDataManager.tick() ──► refresh exemptions, PlayerData.handleTick()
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
| `data.tracker`  | `MovementTracker`, `CombatTracker`, `TeleportTracker`: shared state          |
| `update`        | immutable inputs of the checks (`MoveUpdate`, `AttackUpdate`, `Vec3`, `Box`) |
| `network`       | `PacketInput` records and the per-player `PacketInbox` (Netty to main)       |
| `listener`      | the only Bukkit and packet listeners, plus `PacketInputDispatcher`           |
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

## Packet pipeline

Movement and attacks come from packets through [PacketEvents](https://github.com/retrooper/packetevents),
installed as its own plugin (`depend: [packetevents]`, not shaded). Teleports, velocity, game mode, world
changes, vehicles, join and quit stay on Bukkit events.

- **Capture, Netty thread.** `PacketCaptureListener` checks the packet type first, decodes only the packets it
  needs and copies their values into a `PacketInput` record. Wrappers never leave it, because they are tied to
  the packet buffer. Cancelled packets are skipped, since the server never sees them either.
- **Handoff.** Each `PlayerData` owns a bounded `PacketInbox` (1024 inputs). On overflow the inbox drops every
  input until the main thread recovers, so the queue never has a hole in the middle. The dispatcher then resets
  the teleport state, drops the movement baseline and exempts the next moves (`ExemptType.RESYNC`).
- **Processing, main thread.** `PacketInputDispatcher` drains each inbox at the start of the tick, before
  `PlayerDataManager.tick()`. The server handles packets between ticks, so world and player state already
  include them. A failure in tracker or listener code is logged and the baseline is reset; checks are still
  isolated by `PlayerData`.
- **Baseline.** Packets only carry the new position, so `MovementTracker` keeps the previous one. It has none
  after joining, after a teleport confirm without a position (before 26.3), after riding (riders send no
  position) or after lost packets. The next position then only becomes the baseline.
- **Teleports.** `TeleportTracker` mirrors the server: after a position packet, moves are dropped until the
  client confirms the latest teleport id. The confirm resyncs the baseline (26.3+ confirms carry the position)
  and exempts the next few moves, counted from when the client actually arrived.
- **Attacks.** Captured with their arrival time, so batch processing does not squash the delay between
  attacks. The target id is resolved on the main thread. Ids of packet only entities (NPCs of other plugins)
  and targets vanilla refuses (items, orbs, arrows, self) are skipped. The attacker eye comes from the last
  position the client reported before the attack.

To add a packet: one record in `PacketInput`, one decode branch in `PacketCaptureListener`, one case in
`PacketInputDispatcher` (the `switch` over the sealed interface does not compile without it). Checks still only
see update records: if a check needs more, add it to the record.
