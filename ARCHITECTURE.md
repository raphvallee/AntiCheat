# Architecture

## Rules (do not break these)

1. **Checks never register Bukkit listeners or packet listeners.** Only classes in `listener/` do that.
2. **There is one dispatch path:** packet captured, then processed in network order on the main thread: the
   framework updates the shared state *once* (trackers and client view), builds immutable update records, then
   `PlayerData.handleX(update)` calls the checks that implement the matching handler interface.
3. **Checks never receive Bukkit `Event` objects or PacketEvents wrappers.** They receive the plugin's own records
   (`ClientPacket`, `ServerPacket`, `MoveUpdate`, `RotationUpdate`, `AttackUpdate`, ...), so the input source can
   change without touching any check.
4. **Every player gets their own instance of every check.** A check keeps its state in plain instance fields.
   No `Map<UUID, ...>` inside checks.
5. **A check only detects, then calls `flag(debug)` and optionally `setback(reason)`.** It never kicks, bans,
   teleports, broadcasts or runs commands itself. That is the job of `ViolationHandler` and the dispatcher.
6. **Exemptions are handled centrally** in `PlayerData` / `ExemptionManager`, never duplicated across checks.
7. **Thread safety:** checks, trackers and the client view run on the main thread only. Packet listeners run on
   Netty threads and only touch the player's `PlayerConnection` (inbox, transaction sending, packet limiter);
   they never read the world, the player or `PlayerData`. Any Bukkit API call with side effects (kick, dispatch
   command, send message) is scheduled onto the main thread (through `util/MainThread`).
8. **Judge the client against what it sees.** Server driven state goes through latency compensation
   (`Compensated<T>`, `TransactionTracker`); checks read the client view, not the live server state.
9. **Adding a new check means:** one new class annotated with `@CheckInfo`, implementing one or more handler
   interfaces, plus one line in `CheckRegistry`. Nothing else should need to change.

## Dispatch flow

```
Netty thread (per player)                       Main thread, start of every tick
─────────────────────────                       ────────────────────────────────
PacketLimiterListener (LOWEST)                  PacketInputDispatcher.tick()
  │ cancels and kicks floods                      │ drains each inbox in network order
GrimBridge (optional, supported Grim only)       │
  │ every move Grim simulated, as a record        │
PacketCaptureListener (MONITOR)                   │
  │ every play packet, both directions            ├─ ClientPacket
  │ decoded into a record                         │    1. ClientPacketHandler checks  (state before the packet)
  │ + a transaction after packets that            │    2. ClientStateProcessor.applyClient   (client view)
  │   change what the client may do               │    3. derived updates:
  ▼                                               │         Flying ─► RotationUpdate ─► RotationHandler
PacketInput ─► PlayerConnection.inbox() ─────────►│                   MoveUpdate     ─► MovementHandler
               (bounded, stamped with nanoTime)   │         TickEnd ─► ClientTickUpdate ─► ClientTickHandler
                                                  │         Attack  ─► AttackUpdate   ─► CombatHandler
                                                  │         Pong    ─► TransactionTracker runs confirmed tasks
                                                  │                    ─► TransactionUpdate ─► TransactionHandler
                                                  │    4. setback asked for by a check, if any
                                                  │
                                                  ├─ ServerPacket
                                                  │    1. Transaction / Teleport ─► TransactionTracker, TeleportTracker
                                                  │    2. ClientStateProcessor.applyServer  (latency compensated)
                                                  │    3. ServerPacketHandler checks
                                                  │
                                                  └─ IntegrationInput (Grim bridge only)
                                                       Prediction ─► PredictionUpdate ─► PredictionHandler

ServerTickEndEvent ──► one transaction per player (TransactionListener)
Velocity confirmed by a transaction ──► VelocityUpdate ──► VelocityHandler
Scheduler, every tick ──► PacketInputDispatcher.tick(), then
                          PlayerDataManager.tick() ──► refresh exemptions, TickHandler checks
Scheduler, every 20 ticks ──► permissions, VL decay, saved VL pruning, transaction timeout kicks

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

## Latency compensation

The client applies a server packet one network trip after the server sent it. Reading the live server state
(Bukkit) for a check is therefore wrong by up to a round trip, which is where most false positives of naive
anticheats come from.

The framework sends **transactions**: ping packets with ids below -32768, which the client answers (pong) only after
processing everything sent before them. One goes out at the end of every server tick (`TransactionListener`), and
one right after every packet that changes what the client may do (`PacketCaptureListener.needsTransaction`:
teleports, velocity, abilities, game mode, health, effects, attributes, metadata, passengers, windows).

Ids stay out of the `short` range on purpose: Grim sends its own pings with ids `0` to `-32767` and cancels their
answers. Only a ping the connection itself sent counts as a transaction (`PlayerConnection.claimSent`); another
plugin's ping is recorded as `Other`, and its answer is `FOREIGN`, so it never waits in the tracker.

Because client and server packets share one queue per player, the main thread sees them in network order. A server
packet sent between transactions `N` and `N + 1` is:

- certainly not applied before the client answers `N`;
- possibly applied between the answers to `N` and `N + 1`;
- certainly applied once the client answers `N + 1`.

`TransactionTracker` numbers the transactions and runs tasks when they are answered:

| API                                          | Meaning                                                                |
|----------------------------------------------|------------------------------------------------------------------------|
| `latency().afterConfirmed(task)`             | run once the client certainly processed everything sent so far         |
| `latency().whenPossiblyReceived(task)`       | run once the client may have processed it                              |
| `latency().compensated(initial)`             | a new `Compensated<T>` value                                           |
| `latency().pingMillis()` / `averagePing...`  | round trip time measured with transactions (harder to fake)            |
| `latency().pending()`, `oldestPendingNanos`  | unanswered transactions, for timeout and "blink" checks                |

`Compensated<T>` holds a value through that window: `confirmed()`, `possible()`, `latest()`, plus
`allMatch` / `anyMatch`. A check that must never false flag flags only when **every** value the client may have
forbids the action. Changes the client makes itself (flight toggle, held slot, closing a window) use `setNow`.

## The client view

Everything below is updated only by `ClientStateProcessor`, from packets, with latency compensation. Checks read it
through `PlayerData` or the shortcuts on `Check`.

| Accessor        | Class             | Contents                                                                              |
|-----------------|-------------------|---------------------------------------------------------------------------------------|
| `self()`        | `ClientPlayer`    | game mode, abilities, flying, health and food, effects, attributes, vehicle, camera, flags, pose, world border, cooldowns, pending velocities, input, sprint, sneak, glide, item use, position and rotation, settings, brand |
| `entities()`    | `ClientEntities`  | every entity the client knows, `TrackedEntity` with compensated positions, interpolation and riding aware `possibleBox` |
| `world()`       | `ClientWorld`     | a copy of the chunks and block changes sent; `possibleBlockData` around a change; falls back to the server world for untracked chunks |
| `inventory()`   | `ClientInventory` | held slot, open window, player inventory content as last sent by the server           |

Known limits, accepted on purpose:

- Inventory clicks are predicted by the client and only carry item hashes since 1.21.5: the inventory content is the
  server's view as received by the client, not the client's own prediction of its clicks.
- Blocks the client changes itself (breaking, placing) appear once the server's block update is confirmed.
- Entity sizes come from the server entity; entities that only exist in packets get a generous default size.
- There is no movement simulation (prediction engine). Movement checks reason on deltas and the client view.
  With the supported GrimAC release installed, the optional bridge passes Grim's simulation of every move to
  `PredictionHandler` checks (see [Grim bridge](#grim-bridge)).

## Packet pipeline

PacketEvents is bundled in the plugin jar and relocated to `me.raph.anticheat.libs.packetevents` (`shadowJar`).
`AntiCheatPlugin` builds its own instance in `onLoad`, initialises it in `onEnable` and terminates it in
`onDisable`: no other plugin's copy (the PacketEvents plugin, Grim's) is ever shared, and their versions do not
matter. Each copy injects its own handler into the Netty pipeline.

- **Connection.** `ConnectionManager` creates a `PlayerConnection` on the first play packet of a channel, before
  the player joins, so login packets (join game, abilities, first chunks, inventory) are not missed. `PlayerData`
  takes it over on join. A connection belongs to one PacketEvents `User`, so a late packet of an old channel never
  reaches a new session.
- **Capture, Netty thread.** `PacketCaptureListener` decodes the packets the framework uses into `ClientPacket` /
  `ServerPacket` records and records every other one as `Other(typeName)`. Wrappers never leave it, because they are
  tied to the packet buffer. Cancelled packets are skipped, since they never crossed the network. Chunks are
  decoded only when `framework.client-world` is on.
- **Limiter.** `PacketLimiterListener` runs first (`LOWEST`), counts packets per second and, over the limit,
  cancels them and kicks the player once.
- **Handoff.** The inbox is bounded (131072 inputs). On overflow it drops every input until the main thread
  recovers, so the queue never has a hole in the middle. The dispatcher then resets the teleport state, the movement
  baseline and the client view, treats every transaction as answered, and exempts the next moves
  (`ExemptType.RESYNC`).
- **Processing, main thread.** `PacketInputDispatcher` drains each inbox at the start of the tick, before
  `PlayerDataManager.tick()`. A failure in tracker or listener code is logged and the baseline is reset; checks are
  still isolated by `PlayerData`.
- **Teleports.** `TeleportTracker` mirrors the server: after a position packet, movement is dropped until the client
  confirms the latest teleport id (raw packet handlers still see it). The confirm resyncs the baseline (26.3+
  confirms carry the position), resets the rotation baseline and exempts the next few moves.
- **Setbacks.** `Check.setback(reason)` asks for one; the dispatcher carries it out after the current packet,
  teleporting to the last position that went through every movement check without a request
  (`SetbackManager`). Skipped when `framework.setbacks` is off and for players with `/ac bypass`.

To add a packet: one record in `ClientPacket` or `ServerPacket` and one decode branch in `PacketCaptureListener`.
If it changes the client view, one case in `ClientStateProcessor`.

## Grim bridge

Optional, and parallel to Grim: Grim keeps every check, flag, punishment and setback of its own, the bridge never
cancels or changes anything of Grim's. It only reads Grim's movement simulation so this plugin can build checks
Grim does not have. Never use it to flag what Grim's own checks (Simulation above all) already catch.

- **Supported builds only.** The bridge reads Grim's internals (`GrimPlayer`), which change without notice, even
  between builds of one version. So it runs only with an official release it was written and tested against:
  `GrimBuild` holds each supported version (from Grim's `plugin.yml`) with the SHA-512 of its official jar
  (Modrinth). Today: `2.3.74`. Grim's dev builds (`2.3.75-f319e16`), self compiled jars and any other release
  leave it off, with a warning in the console: `PredictionHandler` checks then receive nothing.
- **Loading.** GrimAC is a soft dependency, so it enables first. `GrimIntegration` names no Grim type: it checks
  the build, and only then loads `GrimBridge` (Grim's API) and `GrimInternals` (Grim's internals). Without the
  supported Grim no Grim class is ever loaded. The build compiles against that exact Grim jar (`grimac` in
  `gradle/libs.versions.toml`, from Modrinth's Maven, `compileOnly`, never bundled).
- **Reading.** `GrimBridge` listens to `CompletePredictionEvent` at `MONITOR` and returns its cancelled state
  unchanged. Grim fires it once per movement packet it simulated (none for a tick without one, none while it does
  not simulate the player: dead, spectator, flying with abilities, a mob it cannot predict, its exempt
  permission). In the handler `GrimInternals` casts the `GrimUser` to `GrimPlayer` and copies the move into a
  `PredictionUpdate`: positions, actual and predicted movement, velocity, the vector type chain (`MotionType`),
  on ground flags, pose and fluid state, and whether it is a vehicle move (then positions and movement are the
  vehicle's). In 2.3.74 the event fires before Grim moves `x/y/z` into `lastX/Y/Z`, so `from`/`to` are the move's
  ends. Checked live with a real 26.3 client (walking, jumping, sprint jumping, sneaking, swimming, knockback, wind
  charge explosion, boat, riptide, elytra): every move explained (offset 0), no Grim alert, `to` matching the
  packet, and the update queued before its packet for 227 of 228 moves.
- **Threads and order.** The event fires on the player's Netty thread, while Grim handles the packet. The bridge
  follows rule 7: it only offers the record to the player's inbox, like the capture listener. Grim runs its own
  copy of PacketEvents, so which plugin reads a packet first follows the order of their handlers in the Netty
  pipeline, not listener priorities. Observed: the update is usually queued just **before** the capture of its
  packet, but after a teleport it can come after. `PredictionUpdate.to()` identifies the move; never pair by order.
- **Grim's own setbacks.** Around them Grim sends several updates for one move, and while one is pending it
  reports an offset of 0 whatever the move. Grim handles those moves itself.
- **Reloads.** Tested with `/bukkit:reload confirm`, `/grim reload` and `/ac reload` on 26.3 with Grim 2.3.74.
  This plugin reloads cleanly: its own PacketEvents instance re-injects, the old instance stops completely, and the
  bridge subscribes again to the new Grim. `/grim reload` keeps the subscription, and `/ac reload` applies
  `framework.grim.enabled` at once. Two limits come from Grim, not this plugin: Grim does not simulate players who
  were online during a `/bukkit:reload` until they rejoin (so no `PredictionUpdate` for them either), and with
  ViaVersion installed a `/bukkit:reload` breaks Grim's packet handling until restart (also without this plugin).
  In 26.3, `/reload` alone is the vanilla datapack reload.
  `ServerReload` detects the reload (a JVM system property survives it, the plugin's classes do not), and
  `GrimIntegration` then reports it in `GrimStatus`: `LIMITED` (bridge running, `hasPrediction()` false for the
  players who were online until they rejoin) or `OFF` with ViaVersion. `AntiCheatPlugin` prints a console banner,
  `GrimReloadWarning` tells staff (`anticheat.alerts`) now and whenever one joins, and `/ac status` shows it, until
  a restart.
- **Testing.** `./gradlew runServer -PwithGrim` adds the supported GrimAC, ViaVersion and ViaBackwards to the dev
  server.
- **Transactions.** Grim sends its own pings (ids `0` to `-32767`) and cancels their answers. The framework's ids
  stay below `-32768`, and only pings a connection sent itself are tracked (see
  [Latency compensation](#latency-compensation)), so neither plugin mistakes the other's pings for its own.
- **License.** Grim is GPL-3.0, and so is this plugin (it also bundles PacketEvents, GPL-3.0).

## Player lifecycle

`PlayerDataManager.create` (join, or plugin enable for players already online) attaches the connection, builds the
data, seeds the client view from the server where packets were missed (brand, inventory), applies the join
exemption and restores the VL saved when the player last left, minus the decay they would have had online.
`remove` (quit) marks the data removed and saves the VL. Saved VL is forgotten once fully decayed, or after
30 minutes.

## Packages

| Package          | Contents                                                                                   |
|------------------|--------------------------------------------------------------------------------------------|
| `check`          | `Check` base class, `@CheckInfo`, `CheckCategory`, `CheckRegistry`                         |
| `check.handler`  | one interface per kind of input checks can receive                                          |
| `check.impl`     | the checks                                                                                 |
| `client`         | the client view: `ClientPlayer`, `ClientEntities`, `ClientWorld`, `ClientInventory`, `ClientStateProcessor` |
| `latency`        | `TransactionTracker`, `Compensated`                                                        |
| `data`           | `PlayerData`, `PlayerDataManager`, `ExemptionManager`, `ExemptType`, `SetbackManager`      |
| `data.tracker`   | `MovementTracker`, `RotationTracker`, `ClientTickTracker`, `CombatTracker`, `TeleportTracker` |
| `update`         | immutable inputs of the checks (`MoveUpdate`, `RotationUpdate`, `AttackUpdate`, ...)        |
| `network`        | `ClientPacket`, `ServerPacket`, `IntegrationInput`, `PacketInbox`, `PlayerConnection`, `ConnectionManager` |
| `integration.grim` | optional Grim bridge: `GrimIntegration` and `GrimBuild` (safe without Grim), `GrimBridge`, `GrimInternals` |
| `listener`       | the only Bukkit and packet listeners, plus `PacketInputDispatcher`                         |
| `violation`      | `Violation`, `ViolationHandler`, `AlertManager`, `PunishmentManager`                       |
| `config`         | `PluginConfig`, `CheckConfig`, `FrameworkConfig` records, `ConfigManager` (reload)        |
| `command`        | `/ac`                                                                                      |
| `gui`            | `/ac gui` menus: `Menu` / `PagedMenu` base classes, `Icon` builder, `GuiManager`; clicks come through `listener/MenuListener`, edits go to `config.yml` through `ConfigManager.edit` |
| `profile`        | `Profiler`: time of every check call, the capture, the drain, the tick, the server reads and the trace recording (`TimedSink`), per player and tick, while started through `AntiCheatApi.startProfiling` |
| `util`           | `MathUtil` (pure), `LocationUtil` (world queries, main thread), `BlockKinds` (tag answers per material), `MainThread` |

## Exemptions

`ExemptionManager` combines timed exemptions (join, teleport, velocity, world change, game mode change) with
live ones (creative/spectator, flying, gliding, vehicle, swimming, riptide). Live states are snapshotted on the
main thread before every move and every tick, and each keeps a short grace period after it ends.

- Teleports and respawns exempt only the next few moves (at most 1 second), so chained ender pearls do not keep a
  player exempt.
- Velocity (`PlayerVelocityEvent`, and Paper's `EntityKnockbackEvent` for explosion and wind charge knockback,
  which sends no velocity event) exempts for an estimate of how long that velocity lasts: airtime plus ground
  friction plus latency, between 250 ms and 3 s. Checks that want the exact moment use `VelocityHandler`.

Each `CheckCategory` maps to a set of exemptions: movement and player checks honour all of them, combat checks
only join, teleport, world change and game mode (otherwise every hit taken would exempt the attacker), packet
checks none (a vanilla client never sends an invalid packet).

## Error isolation

`PlayerData` calls each check in its own try/catch. A check that throws is logged once with its id and stack
trace, then turned off for that player only. The others keep running. Latency compensated tasks are isolated the
same way by `TransactionTracker`.
