# Vanilla player test suite: plan

Status: proposal, nothing built yet. Branch: `feat/player-action-test-suite`.

> **Superseded in part by [false-positive-testing.md](false-positive-testing.md)**, the combined plan (Flight
> Recorder, Replay Lab, Proving Ground with The Line, staff vouching). This document remains the reference for the
> scenario catalog (section 10), oracles and verdicts (section 9), dimensions (section 11), the stage (section 6)
> and the client agent's input rules (5.1, 5.2, 5.6). Its mouse-driven scripted scenarios are now the optional
> module 4. Section 1.3 of the combined plan lists what was kept, moved or dropped.

## 1. Goal

A repeatable suite where a **real Minecraft 26.3 client** performs every kind of legitimate player action against a
**real Paper server** running AntiCheat, and reports every false positive with enough context to fix it.

Each scenario answers one question: *a legitimate player did X under conditions Y; did any part of AntiCheat treat
them as a cheater, or come close to it?*

Non-goals:

- Testing that checks catch cheats. The only exception is a canary (section 9.4) that proves the pipeline can see a
  flag at all, so a broken observer can never make the suite pass silently.
- Benchmarking Grim. Grim appears twice: as an optional server configuration, and as an independent witness that a
  move was vanilla.
- Reusing the `TestDriver` Fabric mod, the MCProtocolLib bot or `reload_harness.py` from the Grim bridge thread.
  Only their lessons carry over (section 2).

What "vanilla" means here: the unmodified game logic of the official 26.3 client (Fabric Loader present, no gameplay
mods), driven only through inputs a human can produce with a keyboard and a mouse, at human rates, with any client
option a player can choose (sensitivity, auto-jump, toggle sprint and sneak, main hand, render distance, FPS limit).

## 2. What the Grim bridge thread taught us

| What happened there | Rule in this design |
|---|---|
| mineflayer through ViaBackwards was unreliable. The MCProtocolLib bot sent two moves per tick and a move together with its teleport confirm, so vanilla kicked it (`Invalid move player packet received`) and Grim flagged TickTimer. Hours went into proving these were bot artifacts. | Only a real client is a test subject. Protocol bots may exist as background load, never as the player under test (3.1). |
| The riptide step fired while the client still had `raining=false` (rain was 20 ticks old). The elytra jump happened after the player had landed. | Steps wait on conditions with timeouts, never on fixed tick numbers (3.4). |
| A run started in water left over from the previous run, so it tested swimming by accident. | Every scenario gets a fresh plot and a full player reset, and records its start state (6.2, 6.3). |
| The first launch hung on the onboarding screen. `Minecraft.screen` no longer exists in 26.3. | Pre-seeded client options, a join watchdog, and every Minecraft API call behind one adapter class (5.6). |
| The dev server's `server.properties`, `ops.json`, whitelist and `online-mode` were edited and restored by hand, test player files deleted by hand, and port 25565 was held by an unrelated server. | Each run gets a throwaway server directory and a free port. Nothing touches `run/` (6.1). |
| Temporary trace logging was added and removed for every investigation, and a `git checkout` used to remove it also wiped real edits. | Diagnostics are a permanent, opt-in probe in the plugin, off in production (section 7). |
| Grim prints no alerts to the console, so "no Grim alerts in the log" proved nothing. | Every oracle subscribes to its source explicitly, and every oracle has a positive control (9.4). |
| `/reload` is the vanilla datapack reload in 26.3, so the first reload test reloaded nothing. | Setup goes through the Bukkit API, not commands. Commands that must run are checked for their effect (6.4). |
| Setup commands sent by the client (`/tp`, `/effect`, `/summon`) caused teleports and exemptions in the middle of the measured window. | Setup is out of band and server side, and the suite waits for the anticheat to settle before measuring (6.6). |
| The Grim update for a move usually arrived before the move, but after a teleport it came after. | Correlate events by content (position, ids), never by arrival order (8.5). |
| The knockback phase produced 1 knockback and 81 jumps, which had to be checked by hand. | Every scenario declares evidence that its action really happened; missing evidence makes the run invalid, not green (8.3). |
| Results were read by grepping server logs. | Every event is structured (JSON lines) and verdicts are computed (section 14). |

## 3. Principles

1. **Real client, human-level inputs.** The agent only produces what a keyboard and mouse produce, injected where
   the operating system would deliver them (GLFW callbacks), so vanilla routes them exactly as it would for a human:
   to a screen when one is open, to key mappings otherwise. It never sends packets, never calls `MultiPlayerGameMode`
   directly, and never sets position, velocity or player flags.
2. **The harness is invisible to the anticheat.** No control traffic travels inside the Minecraft connection: no
   plugin messages, no chat commands during measured windows. Control goes through a localhost side channel.
3. **Setup is out of band and settles before measuring.** The server-side stage resets the player and builds the
   fixture through the Bukkit API, then waits for a quiesce barrier: teleport confirmed, transactions answered, no
   timed exemption left, client chunks loaded.
4. **Steps wait on conditions.** "Hold forward until near the end", "jump when on ground", "release when gliding".
   Every wait has a timeout; a timeout invalidates the run.
5. **Every scenario proves its action happened.** Client truth (the client really glided), server events (the
   riptide event fired) and Grim's motion types (the move was simulated as `KNOCKBACK`) are recorded as evidence.
6. **A pass must mean something.** A scenario that passes because the player was exempt the whole time proves
   nothing. The suite measures how many updates each check actually judged, and how close each check came to
   flagging.
7. **Oracles do not depend on the code under test.** Validity comes from Grim's own API, the vanilla server's own
   corrections and the client's own state, never from AntiCheat's view of the world.
8. **Every oracle has a positive control.** A canary scenario must produce the signal the oracle watches for.
9. **Isolation.** Throwaway server directory and world, free ports, a fresh plot per scenario, global state
   (weather, time) in dedicated worlds.
10. **An intermittent false positive is a false positive.** Retries classify a failure (deterministic or flaky),
    they never turn a failure into a pass. Real players would hit a flaky flag too.
11. **Correlate by content.** Pair moves by position, transactions by id, steps by server tick windows.
12. **Machine-readable first.** Every component emits structured events; the HTML report is built from them.

## 4. Architecture

Four components. The plugin under test gets two small seams (section 7), nothing else changes in it.

```
                      +------------------------------------------------+
                      | runner (orchestrator, plain Java CLI)          |
                      |  scenario engine, oracles, reports,            |
                      |  process manager, network shaping proxy        |
                      +------+-------------------------------+---------+
             side channel    |                               |   side channel
             (JSON lines,    |                               |   (JSON lines,
              127.0.0.1)     |                               |    127.0.0.1)
                      +------+---------+   Minecraft   +-----+--------------------+
                      | agent          |   protocol    | stage                    |
                      | Fabric client  +---> proxy --->+ Paper plugin, test only  |
                      | mod: hands     |   (shaped)    | fixtures, reset, server  |
                      | and eyes       |               | actions, observers       |
                      +----------------+               +-----+--------------------+
                                                             | Bukkit services / events
                                                       +-----+--------------------+
                                                       | AntiCheat (under test)   |
                                                       | + diagnostics probe      |
                                                       +--------------------------+
```

- **runner**: the brain. Starts the server and clients, owns the scenario list, sends setup orders to the stage and
  action programs to the agent, collects every event, computes verdicts, writes reports, returns an exit code.
- **agent**: a client-only Fabric mod. Executes action programs tick by tick inside the client (so timing never
  depends on the side channel), and streams client truth telemetry.
- **stage**: a Paper plugin that is only ever installed on test servers. Builds fixtures, resets players, performs
  server-side actions (explosions, velocity, spawning, pistons), and observes AntiCheat, Grim and the vanilla server.
- **proxy**: a TCP relay inside the runner between client and server, adding latency, jitter and stalls per
  direction while preserving byte order.

Why a side channel and not plugin messages: every packet the client sends goes through AntiCheat's capture and
counts for packet-level checks (order, rate, timer). Control traffic inside the connection would itself be a source
of false positives, or hide some.

### 4.1 One scenario, end to end

1. Runner asks the stage to allocate a plot, paste the fixture and pre-load its chunks.
2. Stage resets the player (6.3) and the AntiCheat check state (section 7), then teleports them to the start point.
3. Stage reports the quiesce barrier (6.6) as passed; the agent reports the client ready (no screen, chunks loaded).
4. Runner opens the measurement window and sends the first action program to the agent. Server-side actions run
   when the agent reports a marker or the stage sees a server-side predicate.
5. After the last step, the agent idles; the stage waits for quiescence again plus a tail window (default 3 s) so
   buffered or transaction-delayed flags still land in this scenario.
6. Runner closes the window, computes oracles and the verdict, writes the scenario record.
7. Stage clears scenario entities. The plot is never reused (the world is thrown away after the run).

## 5. The agent (client mod)

### 5.1 Fidelity rules

- Input enters at the GLFW callback boundary: `KeyboardHandler.keyPress` / `charTyped`, `MouseHandler.onPress` /
  `onMove` / `onScroll`, with the real window handle. Vanilla then decides what the input means.
- Mixins are limited to read-only accessors, plus at most one documented exception: treating the window as focused
  while the agent runs (see 5.2). No mixin may touch physics, networking, input processing or game state.
  A unit test in the agent module fails the build if the mixin config lists anything outside an allowlist.
- No `connection.send`, no `gameMode.*`, no `player.setPos/setDeltaMovement/setSprinting/...`. The only exception
  is the canary scenario's dedicated, clearly named path (9.4), compiled into a separate class the normal programs
  cannot reach.
- Chat commands are sent only by scenarios that test chat and commands, and only by typing them into the chat screen.

### 5.2 Input layer

Two backends behind one interface, chosen in the Phase 0 spike:

- **GLFW event backend (preferred).** Highest fidelity: screens swallow movement keys exactly as for a human, F3
  combos and chat typing work, inventory clicks land on real screen coordinates. Open point: vanilla only turns the
  camera from mouse input while the window is active and the mouse grabbed. If that blocks unfocused runs, the one
  allowed mixin reports the window as focused while the agent is active.
- **Key mapping backend (fallback).** Sets `KeyMapping` state and applies camera turns through the same math as
  `MouseHandler`. The agent then emulates the screen rule itself: when a screen opens, every held movement key is
  released, as a physical keyboard would be.

Inputs are applied at `START_CLIENT_TICK`, so they are consumed in the same tick, like a key held during the
preceding frame.

### 5.3 Mouse model and humanizer

- Camera movement is emitted as **integer pixel deltas** and converted with the client's own sensitivity formula,
  so every rotation sits on the sensitivity grid exactly like a real mouse. This matters for any future aim check
  (GCD, sensitivity estimation in `RotationTracker`): a harness that rotates by arbitrary floats would produce
  rotations no human can, and false "aim" signals.
- Movement follows a minimum-jerk curve toward the target, with a bounded peak speed, 0 to 5 percent overshoot and
  correction, and one-pixel tremor. Deltas are spread across frames, not applied once per tick.
- Keys: press durations and reaction delays (150 to 300 ms) drawn from distributions; W-tap and sprint reset timings.
- Clicks: CPS drawn per profile.
- Profiles: `casual` (slow aim, 4 to 7 CPS), `pvp` (fast flicks, 8 to 12 CPS), `builder` (sneak taps, precise
  placement), `precise` (instant aim, exact timing: still producible by a macro keyboard or a very good player;
  results reported separately so heuristic checks can be judged against both).
- Every random choice comes from one seed per scenario run, recorded in the results.

### 5.4 Action programs

The runner compiles each scenario step into an **action program**: a small serializable list of operations the
agent runs locally, tick by tick.

| Operation | Meaning |
|---|---|
| `key(k, down)` / `tap(k, ticks)` | press, release, or hold a key for N ticks (forward, back, left, right, jump, sneak, sprint, inventory, drop, swap hands, hotbar 1 to 9, chat, F3, F5, ...) |
| `mouseDelta(dx, dy)` / `lookAt(target, profile)` / `look(yaw, pitch, profile)` | move the camera as pixels; targets are a point, a block face or an entity id |
| `click(button, holdTicks)` / `scroll(n)` | mouse buttons and wheel |
| `guiClick(slotRef, button, modifiers)` / `guiDrag(slots, button)` | click real screen coordinates of a slot, with shift or a number key |
| `type(text)` | characters through the char callback |
| `walkTo(point, sprint, tolerance)` | steer with the mouse and hold forward until near the point (straight lines only; fixtures are designed for it) |
| `wait(ticks)` / `waitUntil(predicate, timeout)` | the only ways time passes |
| `loop(body, until, timeout)` | repeat, for example jump whenever on ground until the end of the course |
| `mark(label)` | tell the runner a point was reached, to trigger a synchronized server action |
| `screenshot(tag)` | capture the frame, for the report |
| `freeze(ms)` / `fps(n)` / `option(key, value)` | client lag spike, FPS cap, client option change (dimensions, 11.2) |

Predicates are evaluated on client truth: `onGround`, `inWater`, `inLava`, `swimming`, `gliding`, `passenger`,
`onClimbable`, `usingItem`, `screenIs(type)`, `near(point, r)`, `y < v`, `speed < v`, `raining`, `itemInHand(id)`,
`health < v`, `food < v`, `ticksElapsed > n`, combined with `and`, `or`, `not`.

Higher-level helpers live in the runner and compile to these operations: `bridge(n, style)`, `pillar(n)`,
`mine(block)`, `place(block, face)`, `eat()`, `drawBow(ticks)`, `elytraTakeoff()`, `riptide()`, `mount(entity)`.

### 5.5 Perception and telemetry

Every client tick the agent streams a compact record of client truth: client tick, position, delta movement,
yaw and pitch, on ground, horizontal collision, sprinting, sneaking, swimming, gliding, in water or lava, on
climbable, pose, input state, held slot, item in use, open screen type, vehicle id, health, food, active effects,
game mode and abilities, FPS. At 20 per second this is a few kilobytes per second.

The runner uses it for evidence (8.3), for the shadow-state comparison (9.2) and for the timeline charts.

### 5.6 Boot hardening

- Each client run uses its own game directory with a pre-seeded `options.txt`: onboarding done, multiplayer warning
  skipped, `pauseOnLostFocus:false`, narrator, music and sounds off, small window, low render distance, FPS cap,
  tutorial off, chosen sensitivity and accessibility options.
- The client starts with `--quickPlayMultiplayer 127.0.0.1:<proxy port>` and an offline username.
- A join watchdog reports what the client is waiting on and stops it after a timeout.
- Every Minecraft API call sits in one `ClientAdapter` class, so a version bump (like the removal of
  `Minecraft.screen` in 26.3) is fixed in one place.
- The client process is long lived: scenarios reset the player, not the game. Only lifecycle scenarios disconnect
  and reconnect, and they do it through the vanilla UI flow.

### 5.7 Extras

- **Watch mode**: slower pacing between steps and a HUD overlay with the scenario, the step and AntiCheat flags as
  they happen. Rendering only, no effect on packets.
- **Screenshots** on the first flags of a scenario (capped), attached to the report.

## 6. The stage (server plugin)

### 6.1 Isolated server

- The runner builds a cached **server template** once: pinned Paper 26.3 build, the freshly built AntiCheat jar, the
  stage plugin, and optionally the pinned GrimAC release (same Modrinth ids as `runServer -PwithGrim`).
- Each run copies the template to `e2e/build/runs/<run id>/server` and deletes it afterwards (kept on failure).
- `server.properties` is generated: `online-mode=false` with `server-ip=127.0.0.1` (offline mode must never be
  reachable from outside), a free port, `spawn-protection=0`, `view-distance` and `simulation-distance` small,
  flat void world, no structures.
- `ops.json` is generated with the test players. Paper's watchdog is disabled for server lag scenarios
  (`-Ddisable.watchdog=true`).
- Game rules are set through the Bukkit `GameRule` API, never commands, so renamed rule ids cannot silently fail:
  no daylight or weather cycle, no mob spawning, no fire tick, no mob griefing, random tick speed 0, no
  advancement announcements, immediate respawn per scenario.

### 6.2 Worlds, plots and fixtures

- Worlds: `e2e` (clear, noon), `e2e_rain` (permanent rain), `e2e_thunder`, plus nether and end for dimension
  scenarios. Weather and time are per world in Bukkit, so scenarios that need rain use `e2e_rain` instead of changing
  global state. Per-player weather is not an option: the client would see rain the server does not, and riptide
  would be rejected.
- Plots on a 512 block grid, one fresh plot per scenario, never reused. Spacing keeps concurrent players out of each
  other's view distance. Plot chunks get a plugin chunk ticket while in use.
- Fixtures come from two sources:
  - **Structure templates** (vanilla `.nbt`, loaded with Paper's `StructureManager`), authored in game with
    structure blocks: `/stage fixture save <name>` wraps the save and copies the file into the repo.
  - **Code-built fixtures** for parametric layouts: `Fixture.floor(...)`, `gap(n)`, `ceiling(height)`, `pool(depth)`,
    `tower(height)`, `rail(...)`.
- Named points inside a fixture (`start`, `end`, `target`, `mob`) are marker blocks or structure-block data markers,
  read at paste time.

Fixture library (initial): flat pad, mixed-surface lane (all fractional heights), stairs and slab course, ice lanes
(ice, packed, blue; open and with 2-block ceiling), slow-surface lane (soul sand, honey, cobweb, berry bush, powder
snow), slime and bed trampolines, ladder, vine and scaffolding towers, parkour course, fall tower (3 to 60 blocks with
landing variants), deep pool, river current, bubble columns, lava pool, piston rig, rail loop, boat ice track, horse
paddock, strider lava lane, portal pair, interaction room (every container and interactable), mining wall, build
platform, combat arena with mob pens at measured distances, PvP arena, playground (large mixed map for chaos mode).

### 6.3 Player reset

Before every scenario, through the API: game mode, health, food, saturation, exhaustion, fire ticks, freeze ticks,
fall distance, air, every potion effect, every attribute modifier removed and base values restored (including
scale, step height, jump strength, gravity, interaction ranges), allow-flight, flying, walk and fly speed,
inventory to the scenario loadout (including armor, off hand, cursor), XP, velocity, vehicle and passengers, open
inventory closed, arrows and stingers in body, bed spawn, sleeping, glowing. AntiCheat VL, buffers and check state
are reset through the probe (section 7). The resulting state is recorded as the scenario's start state.

### 6.4 Server actions

Spawn entity (with NoAI, tags, size and attributes), explode at a point with a power, apply velocity, teleport
(relative or absolute, across worlds), apply or remove effects and attribute modifiers, grant or revoke flight,
change game mode, set block or trigger redstone (pistons, rails), set food and health, give and take items with the
window open, close the open window, damage with a cause and a source, ride and eject, change world border, run a
command and verify its effect, kick and expect rejoin, reload plugins (`bukkit:reload confirm`, `/ac reload`,
`/grim reload`) and verify the result.

### 6.5 Observers

All observers write timestamped events (server tick, wall clock, player) to the side channel.

- **AntiCheat**: violations, setbacks, kicks with reason (punishment, transaction timeout, packet limit), check
  failures, suppressed flags, per-tick probe snapshots (section 7).
- **Grim** (when installed), through GrimAPI only: every `CompletePredictionEvent` with its offset, every `FlagEvent`
  with check and verbose. This is deliberately independent from AntiCheat's own Grim bridge.
- **Vanilla server**: a Log4j appender on the server logger catches `moved wrongly`, `moved too quickly`, vehicle
  variants, every `ERROR` and every stack trace, with the plugin that caused it when known.
- **Bukkit events used as evidence**: teleports (with cause), velocity, knockback, riptide, glide toggles, damage,
  death, respawn, world change, vehicle enter and exit, item consume, block break and place (and their cancellation),
  inventory open and close, kicks and quits.

### 6.6 Quiesce barrier

Measurement starts only when all of these hold for 10 consecutive ticks, or the scenario is invalid after a timeout:
the client confirmed the latest teleport, AntiCheat has no pending transaction older than the barrier start, no
timed exemption is active, the player is on ground (unless the scenario starts elsewhere) with zero server velocity,
the client reports its surrounding chunks loaded and no screen open.

### 6.7 Server lag injection

A `LagInjector` in the stage can block the main thread for N ms on chosen ticks (spikes) or every tick (sustained
TPS drop, for example 30 ms per tick for about 15 TPS). Scenarios using it are tagged `exclusive` and run alone.

## 7. Seams in AntiCheat

Small, production safe, and consistent with the architecture rules (checks are not touched; only the framework
emits).

1. **Public events** in a new `api` package, fired on the main thread:
   - `AntiCheatViolationEvent` (the `Violation` record, after it is accepted),
   - `AntiCheatSetbackEvent` (check, reason, from, to),
   - `AntiCheatCheckFailureEvent` (check, player, exception) when `PlayerData` turns a check off after it threw,
   - `AntiCheatKickEvent` (reason: punishment, transaction timeout, packet limit).
   Useful beyond tests (webhooks, logging plugins), and the stage needs nothing else for its failure oracles.
2. **Diagnostics probe**, a Bukkit service registered only when the JVM runs with `-Danticheat.diagnostics=true`
   (a system property, so a production config cannot enable it by mistake):
   - per-player snapshot: active exemptions by type, pending transactions and the oldest one's age, ping, and for
     every check its VL, buffer and `maxBuffer`, enabled and failed state;
   - a summary of the client view for the shadow comparison (sprinting, sneaking, game mode, abilities, effect levels,
     held slot, vehicle, gliding, item use, open window, food, position): confirmed and possible values;
   - suppressed flags: `Check.flag` already builds the debug string when the player is exempt; the probe receives it
     instead of it being dropped;
   - `recreateChecks(player)`: fresh check instances through `CheckRegistry.create`, so no buffer or state leaks from
     one scenario into the next. Trackers and the client view are not reset, they follow the real connection;
   - an input tap: every `PacketInput` taken from the inbox, with its timestamp, for trace capture (section 13).
   All of it costs nothing when no probe is registered.

## 8. Scenario model

### 8.1 Lifecycle

`allocate plot -> paste fixture -> reset player -> teleport -> quiesce -> act (steps) -> settle and tail -> judge ->
cleanup`. Section 4.1 describes each part.

### 8.2 Scenario definition

Scenarios are Java classes in the runner, listed in one registry (the same style as `CheckRegistry`). Example:

```java
public final class IceHeadHitterSprint implements Scenario {

    @Override
    public ScenarioInfo info() {
        return ScenarioInfo.of("GL-12c", "Sprint jump on blue ice under a 2-block ceiling")
                .tier(Tier.SMOKE)
                .tags(Tag.MOVEMENT, Tag.ICE)
                .relevantChecks("SpeedA", "FlyA");
    }

    @Override
    public void define(ScenarioSpec s) {
        s.world(World.E2E);
        s.fixture(Fixtures.structure("ice_lane").variant("blue_ice", "ceiling_2"));
        s.loadout(Loadout.survival().food(20));
        s.start("start", Facing.EAST);

        s.step("sprint jump to the end", a -> a
                .key(Key.FORWARD, true)
                .key(Key.SPRINT, true)
                .loop(l -> l.waitUntil(Is.onGround()).tap(Key.JUMP, 1),
                        Is.near("end", 1.5), Ticks.seconds(15))
                .releaseAll());

        s.evidence(
                Evidence.client(Is.sprinting()).forAtLeast(Ticks.of(60)),
                Evidence.client(Is.horizontalSpeedAbove(0.6)).once(),
                Evidence.grimMotion(MotionType.JUMP).atLeast(5));    // only when Grim runs

        s.expect(
                Expect.noFlags(),                                    // the default, written here for clarity
                Expect.judged("SpeedA", 0.8));                       // at least 80 percent of moves not exempt
    }
}
```

### 8.3 Evidence and expectations

- **Evidence** proves the action happened. Sources: client truth predicates over the telemetry, Bukkit events from
  the stage, Grim motion types. Missing evidence makes the run `INVALID`, never `PASS`.
- **Expectations** default to "no flag from any check, experimental ones included". A scenario can add coverage
  thresholds per check, or allow something explicitly (for example vanilla corrections in a scenario that is about
  them).

### 8.4 Known issues

A false positive that is confirmed but not fixed yet goes on a quarantine list: scenario, check, issue link, expiry
date. Matching runs are reported as `KNOWN` (yellow) and do not fail CI. When a quarantined scenario stops flagging,
the report says so, so the entry gets removed. Expired entries fail again.

### 8.5 Attribution

Events are attributed to the step whose server tick window contains them. Windows run from the stage relaying a
step until the next one starts; the last step owns the tail window. Moves are paired between client telemetry,
AntiCheat and Grim by position, never by order. Since the suite expects zero flags, attribution only serves
diagnosis.

## 9. Oracles and verdicts

### 9.1 Failure oracles (red)

1. Any AntiCheat violation, experimental checks included (reported separately).
2. Any setback by AntiCheat.
3. Any kick or disconnect caused by AntiCheat: punishment, transaction timeout, packet limit.
4. Any check failure (a check that threw is turned off for that player, which silently hides false positives).
5. Any error or stack trace from AntiCheat in the server log.
6. An inbox overflow (`ExemptType.RESYNC`): AntiCheat lost packets and restarted from a fresh state.

### 9.2 Quality signals (amber)

1. **Near miss**: a check's buffer reached 75 percent of its `maxBuffer` (configurable). Today's near miss is
   tomorrow's flag on a slower connection.
2. **Masked by exemption**: suppressed flags, "would have flagged if the player was not exempt". Points at
   exemptions that hide real check bugs, and at places where an exemption could be tightened safely.
3. **Weak coverage**: a relevant check judged less than its threshold of updates (default 50 percent) because of
   exemptions. The scenario passed but proved little.
4. **Shadow drift**: AntiCheat's client view disagrees with client truth. Continuous for positions (paired by
   position), at quiet checkpoints for the rest (sprinting, sneaking, game mode, abilities, effects, held slot,
   vehicle, gliding, item use, open window, food). A value is fine when the true value is in the probe's set of
   possible values. Drift is a latent false positive: the first check that reads that value will flag.

### 9.3 Validity oracles (the run itself is suspect)

1. Grim (when installed) reports an offset above 0.001 on a move it simulated, or flags anything.
2. The vanilla server corrected the player (`moved wrongly`, `moved too quickly`) or kicked them.
3. Missing evidence, a step timeout, a failed precondition, or a quiesce barrier timeout.
4. The client disconnected for a reason other than AntiCheat, or the agent crashed.

### 9.4 Canaries

Run first in every suite. If a canary does not produce its signal, the suite aborts: its oracles cannot be trusted.

- **ST-01 Violation chain**: the agent sends one rotation packet with pitch 100 through the dedicated canary path.
  `BadPacketsA` must flag, and the scenario must come out red with that flag attributed to it.
- **ST-02 Validity chain** (Grim only): the canary path nudges one position packet by 0.3 blocks. Grim's offset
  oracle must mark the run invalid.
- **ST-03 Coverage chain**: a scenario that keeps the player exempt (riding a boat on land) must come out weak.
- **ST-04 Shadow chain**: the stage changes held slot server side while the probe is paused; the shadow oracle must
  see the drift. (Exact mechanism decided in Phase 2.)

### 9.5 Verdicts

| Verdict | Meaning | CI |
|---|---|---|
| `PASS` | no failure, no quality signal, valid run | green |
| `WARN` | valid, no failure, at least one quality signal | green, listed |
| `KNOWN` | failures all match a quarantine entry | green, listed |
| `FAIL` | at least one failure oracle, valid run | red |
| `INVALID` | a validity oracle fired; failures are listed but not trusted | red (harness bug or Grim limit to fix) |
| `ERROR` | infrastructure failure (server or client did not start) | red |

## 10. Scenario catalog

Tiers: **S** smoke (every pull request, about 10 minutes), **C** core (nightly), **E** extended (weekly or on
demand). Each row is one scenario family; variants become separate scenario ids (`GL-12a`, `GL-12b`, ...).
"Why risky" names the false-positive mechanism the family exercises.

### 10.1 Baseline and idle (BL)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| BL-01 | Stand still 120 s | empty hand, holding an item, sneaking | S | timer balance drift, transaction timeout, idle position packets every 20 ticks |
| BL-02 | Look around only | slow pans, fast flicks, 360 spins, pitch held at +90 and -90 | S | rotation-only packets, rotation bounds, future aim checks |
| BL-03 | Unfocus the window while walking | 2 s, 10 s | C | keys released on focus loss, momentum after |
| BL-04 | AFK soak | 10 min, 30 min | E | timer, transaction memory, VL decay, tracker growth |

### 10.2 Ground locomotion (GL)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| GL-01 | Walk in 8 directions, start and stop | with mouse movement while walking | S | baseline speed limits |
| GL-02 | Sprint start and stop | sprint key, double-tap forward, toggle-sprint option | S | sprint state from input packet vs player command |
| GL-03 | Sprint into walls and corners | sliding along walls, sprint lost on collision, strafe-only | C | 26.x sprint rules, collision speed |
| GL-04 | Sprint at the hunger boundary | food 7 draining to 6 mid-sprint, eating back above 6 | C | `SprintA`, latency compensated food |
| GL-05 | Sneak | walk, edge guarding on block edges, on stairs and slabs, toggle-crouch option | S | sneak speed, edge stop |
| GL-06 | Crawl and swim pose on land | under a trapdoor, 1-block gap | C | pose change, hitbox height |
| GL-07 | Slowed by item use | eating, drinking, shield, bow, crossbow, spyglass, trident charge, while walking and sprint jumping | C | item-use slowdown (future no-slow checks), speed limits |
| GL-08 | Slow surfaces | soul sand, honey, cobweb, berry bush, powder snow with and without leather boots | C | speed multipliers, stuck multipliers |
| GL-09 | Speed effects | Speed I, II, V, X; applied and removed mid-sprint; beacon | C | effect latency compensation |
| GL-10 | Slowness effects | Slowness I to IV, with sneak | E | lower limits, effect removal |
| GL-11 | Movement attributes | movement speed modifiers, scale 0.0625 to 16, step height, jump strength, gravity, sneaking speed, movement efficiency; applied mid-move | C | modern attributes the checks may not read yet |
| GL-12 | Ice | ice, packed ice, blue ice; walk, sprint, sprint jump; open and under a 2-block ceiling (`GL-12c` is smoke) | S | the classic speed false positive |
| GL-13 | Head hitter sprint jumping | 2-block ceiling, trapdoor ceiling, slab ceiling | S | repeated short jumps at high speed |
| GL-14 | Slime and beds | walk on slime, bounce on slime, bounce on beds, sneak to stop bouncing | C | upward motion with no jump |
| GL-15 | Soul speed | boots on soul sand and soil, levels I to III | E | enchantment speed |
| GL-16 | Fractional surfaces | dirt path, farmland, snow layers 1 to 8, carpets, scaffolding top, chests, lecterns | C | ground status at odd heights |
| GL-17 | Entity pushing | a crowd of mobs pushing, cramming, another player pushing | C | pushes the client never requested |
| GL-18 | Moving platforms | standing on piston-moved blocks, a slime flying machine | E | displacement without input |
| GL-19 | Auto-jump option | walking into 1-block steps with auto-jump on | C | jumps without the jump key |

### 10.3 Jumping and stepping (JV)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| JV-01 | Jump in place, repeated | | S | basic jump arc |
| JV-02 | Sprint jump chains | flat, uphill stairs, downhill | S | momentum between jumps |
| JV-03 | Auto-step | slabs, stairs, carpets on blocks, snow layers, step-height attribute | C | step checks |
| JV-04 | Jump onto odd heights | 1, 1.5 (fence, wall), 0.875 (chest), beds, enchanting table | C | landing on fractional heights |
| JV-05 | Jump boost | I, II, V; jump strength attribute | C | jump height limits |
| JV-06 | Parkour course | gaps 1 to 4, neo around walls, ladder jumps, momentum with head hitters, trapdoor jumps | C | the most extreme legal movement |
| JV-07 | Jumps under ceilings | half-slab ceilings, jumping into a ceiling | C | cut-short jump arcs |
| JV-08 | Walk and sprint off edges | no jump | S | falling start without jump |
| JV-09 | Stairs | sprint up and down, spiral staircases | C | step plus speed |

### 10.4 Falling and landing (FL)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| FL-01 | Drops onto solid ground | 3, 10, 20, 60 blocks (3 and 20 are smoke) | S | fall arcs, terminal speed, fall damage |
| FL-02 | Soft landings | water 1 deep and deep, slime, hay bale, bed, powder snow, cobweb, scaffolding, honey, ladder and vine catch | C | velocity cut on landing |
| FL-03 | Clutches | water bucket, boat, ladder, cobweb, wind charge | E | last-moment placement plus landing |
| FL-04 | Slow falling and levitation | effects starting and ending mid-air, shulker bullet levitation | C | effect latency compensation |
| FL-05 | Landing on edges and corners | | C | ground status ambiguity |
| FL-06 | Fall into the void | | E | out-of-world damage and death |

### 10.5 Climbing (CL)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| CL-01 | Ladders | up, down, sneak to hold, jump onto, sprint onto | C | climb speed, hold in place |
| CL-02 | Vines | vines, twisting, weeping, cave vines | C | climbable variants |
| CL-03 | Scaffolding | climb with jump, descend with sneak, walk through | C | special collision |
| CL-04 | Powder snow climbing | with leather boots | E | climbable only with boots |

### 10.6 Fluids (FD)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| FD-01 | Underwater walking, swim up, sink | | S | fluid physics |
| FD-02 | Sprint swimming | dive, surface, turn | S | swim pose speed |
| FD-03 | Jump out of water onto a block | from deep and shallow water | C | the water-edge boost, classic fly false positive |
| FD-04 | Currents | horizontal flow, waterfalls down, swimming up a waterfall | C | pushes without input |
| FD-05 | Bubble columns | up (soul sand), down (magma), at the surface | C | strong vertical motion |
| FD-06 | Water enchantments and effects | Depth Strider I to III, Dolphin's Grace, Conduit Power, Respiration | C | speed multipliers in water |
| FD-07 | Waterlogged blocks and plants | slabs, stairs, fences, kelp, seagrass | E | fluid plus collision |
| FD-08 | Lava | walk, swim, jump out, with fire resistance | E | lava physics |
| FD-09 | Entering water at speed | sprint jump into a pool, fall into water, leave a boat into water | C | sudden drag |
| FD-10 | Drowning | damage ticks while swimming | E | damage without knockback |

### 10.7 Server-driven motion (SD)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| SD-01 | Mob melee knockback | zombie hits; with knockback resistance armor; while blocking with a shield | S | velocity, `VelocityHandler` timing |
| SD-02 | Knockback enchantment | from a mob with a knockback weapon, from a player | C | strong horizontal velocity |
| SD-03 | Projectile hits | arrows, tridents, snowballs, eggs, fishing rod pull | C | small velocities, rod pull |
| SD-04 | Explosions | TNT, creeper, end crystal, bed in the nether, respawn anchor; several distances; blast protection | C | explosion velocity (no velocity event, `EntityKnockbackEvent`) |
| SD-05 | Wind charges | thrown at own feet, chained wind jumps, from a breeze | S | the strongest common vertical launch |
| SD-06 | Mace | smash attack after a fall, Wind Burst launch | C | launch after an attack |
| SD-07 | Plugin velocity | `Player#setVelocity` small, large, vertical, every tick for 20 ticks (jump pads) | C | common on minigame servers |
| SD-08 | Pistons | push horizontally and vertically, slime-piston launch | C | displacement the client does not predict alone |
| SD-09 | Teleports | plugin teleport (absolute and relative), ender pearl, chorus fruit, end gateway, spectator teleport | C | teleport confirm, baseline resync |
| SD-10 | Teleport mid-motion | while sprinting, mid-jump, while gliding, in a vehicle | C | in-flight moves around a teleport |
| SD-11 | Damage without knockback | fire, poison, wither, magic, freezing | C | hurt state without velocity |
| SD-12 | Totem of undying | pop mid-fall and in lava | E | effects plus no death |
| SD-13 | Riptide | in water, in rain (`e2e_rain`), chained, into a wall, while gliding | C | huge launch, live exemption |
| SD-14 | Sleeping | lie down, wake up, kicked out of bed by a mob nearby | C | pose and position jump |
| SD-15 | New 26.x movement mechanics | audit the 26.1 to 26.3 changelogs (for example spear lunge, if present) | E | mechanics newer than the checks |

### 10.8 Elytra and flight (EF)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| EF-01 | Elytra glide | takeoff by jumping off a height and from a fall; straight, dive, pull up; land | S | glide physics, live exemption |
| EF-02 | Firework boosts | single, chained, boost from the ground | C | sudden acceleration |
| EF-03 | Glide endings | into a wall, onto water, onto ground at speed | C | transitions out of gliding |
| EF-04 | Elytra breaks mid-flight | durability 1 | E | gliding ends without input |
| EF-05 | Creative flight | double-tap to fly, up, down, sprint flying, land | C | flight exemption, landing |
| EF-06 | Flight granted or revoked mid-air | `setAllowFlight` and `setFlying` from the server while airborne | C | abilities latency compensation |
| EF-07 | Game mode switch mid-air | survival to creative to survival while falling; spectator inside a block then survival | C | game mode compensation |
| EF-08 | Fly speed changes | `setFlySpeed` while flying | E | abilities compensation |
| EF-09 | Flying mounts | happy ghast and any other flying mount in 26.3 | E | flight without elytra or abilities |

### 10.9 Vehicles and mounts (VH)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| VH-01 | Boats | paddle on water (smoke), turn, blue ice track, chest boat, two passengers | S | vehicle moves, vehicle exemption |
| VH-02 | Boat exits | on land, in water, on ice, boat falling off a ledge | C | position jump on dismount |
| VH-03 | Minecarts | rails, powered rails, slopes, curves, exit at speed, pushing a cart on foot | C | fast vehicle moves |
| VH-04 | Horses | walk, gallop, charged jumps, donkey, mule, skeleton and zombie horse, llama | C | mount jump, mount speed |
| VH-05 | Steered mounts | pig with carrot on a stick, strider on lava with warped fungus | E | boost items |
| VH-06 | Camel | walk, dash, sit, two riders | E | dash velocity |
| VH-07 | Mount and dismount | spam, mount while moving, ejected by the server, mount killed under the player | C | vehicle state transitions |
| VH-08 | Vehicle teleported with the player | plugin teleports the vehicle | E | vehicle teleport handling |
| VH-09 | Other 26.x mounts | whatever the 26.1 to 26.3 changelogs add | E | new vehicle physics |

### 10.10 Combat against mobs (CB)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| CB-01 | Melee a still mob | distances 1.0 to 3.0, front, side, above, below | S | `ReachA` limits |
| CB-02 | Melee moving mobs | zombie walking in, spider strafing, chicken fleeing | C | target interpolation |
| CB-03 | Hit mechanics | sprint hits, sprint reset, critical hits while falling, sweeping, axe disabling a shield | C | movement plus attack |
| CB-04 | Click rates | timed hits, spam clicking at each CPS profile | C | click speed checks (future) |
| CB-05 | Weapons | sword, axe, mace smash, trident melee, spear if present | C | weapon-specific ranges |
| CB-06 | Odd hitboxes | slime sizes, ghast, iron golem, ravager, ender dragon parts, baby mobs, scaled mobs | C | hitbox and reach maths |
| CB-07 | Non-living targets | boats, minecarts, armor stands, item frames, paintings, end crystals, interaction entities | C | entities without the usual box |
| CB-08 | Targets moved by the server | combos on knocked-back mobs, target teleported, target riding, target in a boat | C | latency compensated target positions |
| CB-09 | Attacks while riding | from a horse, from a boat | E | attacker in a vehicle |
| CB-10 | Range changes | creative ranges, interaction range attribute changed mid-fight | C | range compensation |
| CB-11 | Ranged weapons | bow full and partial charge, crossbow, multishot, trident throw, snowball, egg, pearl, potion, wind charge | C | item use plus projectiles |
| CB-12 | Shields | raise, lower, block hits, walk while blocking | C | use state and slowdown |
| CB-13 | Fishing rod | cast, hook a mob, reel in | E | hook entity interactions |

### 10.11 Player versus player (PV, two clients)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| PV-01 | Melee duel | strafing, W-tapping, combos, sprint resets | C | both players moving and knocked back |
| PV-02 | Max-range trades | both sides at each network profile | C | reach under latency on both ends |
| PV-03 | Bow and rod duel, pearls | | E | projectiles between players |
| PV-04 | Pushing | walking into each other, standing inside each other | C | player-player collision |
| PV-05 | Shared vehicle | both in one boat, one attacks the other | E | passengers and combat |

### 10.12 Blocks (BI)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| BI-01 | Mining | every hardness class with every tool tier, Efficiency, Haste, Mining Fatigue, underwater with and without Aqua Affinity, airborne | C | break speed checks (future) |
| BI-02 | Instant breaks | creative, Efficiency V with Haste II on stone, cobweb with a sword, plants and torches | C | very fast break sequences |
| BI-03 | Fast sequences | 1x2 tunnelling, breaking while walking forward | C | rate of digging packets |
| BI-04 | Reach and angles | max range, odd angles, the block under the player | C | block reach |
| BI-05 | Cancelled breaks | protected block restored by the server | C | ghost blocks, block change compensation |
| BI-06 | Placing | every face, max range, while walking, while jumping, against interactable blocks with sneak | C | placement checks (future) |
| BI-07 | Bridging | sneak bridging backwards, sneak-tap speed bridging, diagonal (smoke: backwards) | S | edge plus placement timing |
| BI-08 | Pillaring | jump-place, towering on slabs | S | upward motion over placed blocks |
| BI-09 | Cancelled placement | spawn protection, plugin cancel | C | ghost block rollback, standing on a vanished block |
| BI-10 | Multi-state blocks | double slabs, stairs, doors, beds, signs (editor screen), banners, candles, sea pickles | E | multi-block placement |
| BI-11 | Buckets | water, lava, powder snow; place then swim | C | fluid placed under the player |
| BI-12 | Interactables | doors, trapdoors, fence gates (walk through, close behind), levers, buttons, pressure plates, note blocks, repeaters | C | collision changes the client caused |
| BI-13 | Containers at range | open and close at max reach and while moving | C | interaction reach |
| BI-14 | Tool uses | bone meal, hoe, axe stripping, shovel paths, shears, flint and steel, fire charge, brush | E | use-on-block packets |
| BI-15 | Item placement | spawn eggs, armor stands, item frames, paintings, boats on water, minecarts on rails | E | entity placement |
| BI-16 | Block changed just before interaction | piston moved it, sand fell, water flowed | E | block compensation |
| BI-17 | Pick block | middle click on blocks and entities, creative pick with data | C | pick item packets |

### 10.13 Item use (IU)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| IU-01 | Eating | every food, stop mid-eat, eat while walking and sprint jumping | C | use duration, slowdown |
| IU-02 | Drinking and throwing | potions, milk, honey, splash and lingering throws | C | use duration, effects |
| IU-03 | Charged items | bow, crossbow, trident, spyglass, goat horn while moving | C | use state |
| IU-04 | Interrupted use | slot switch mid-use, off-hand vs main-hand priority | C | use state machine |
| IU-05 | Throwables | ender eye, fireworks from the ground, snowball spam | E | use rate |
| IU-06 | Bundles | insert, remove, scroll selection | E | bundle packets |
| IU-07 | Armor | right-click equip, hotbar swap, elytra equip mid-air | C | equipment changes |
| IU-08 | Use while riding | bow on a horse, eating in a boat | E | use plus vehicle |

### 10.14 Inventory and containers (IN)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| IN-01 | Hotbar | number keys, fast scrolling, off-hand swap | S | held slot changes |
| IN-02 | Player inventory | open and close while moving (momentum) and while falling, pick and place, shift-click, number swap, double-click collect, drag split, drop (Q, ctrl-Q, outside the window) | C | inventory-move style checks (future), click packets |
| IN-03 | Crafting | 2x2, 3x3, recipe book placement, shift-click results | C | recipe placement packet |
| IN-04 | Containers | chest, double chest, barrel, shulker, ender chest, hopper, dispenser, furnaces, brewing stand, beacon, anvil rename, grindstone, smithing, stonecutter, loom, cartography, enchanting, crafter, horse and llama inventories, chest boat | C | each screen's packets |
| IN-05 | Villager trading | select trade, shift-click results | E | trade packets |
| IN-06 | Creative inventory | tabs, creative slot set, delete item | C | creative slot packets |
| IN-07 | Server changes the open inventory | item given, item taken, window closed by the server | C | inventory compensation |
| IN-08 | Ground items | pick up while moving, drop while sprinting, XP orbs, arrows | C | pickup handling |

### 10.15 Chat, interface and client settings (UI)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| UI-01 | Chat and commands | messages, commands, tab completion | C | chat and suggestion packets |
| UI-02 | Text editors | signs, book and quill (write, sign), lectern pages | E | edit packets |
| UI-03 | Client settings changed in game | render distance, main hand left, skin parts, chat visibility, particles, language | C | client information packet |
| UI-04 | Menus | advancements screen, recipe book settings | E | seen-advancement and recipe packets |
| UI-05 | Camera and debug keys | F3, F3+B, F5, F1 | E | no packets expected; proves it |
| UI-06 | Resource packs | accept, decline | C | resource pack status during play |
| UI-07 | Spectator tools | teleport through the spectator menu, spectate an entity | E | camera entity |
| UI-08 | Respawn screen | respawn after death, with and without immediate respawn | C | client command |
| UI-09 | Game mode switcher | F3+F4 | E | game mode change packet |
| UI-10 | Dialogs and server links | if the server sends them | E | custom click actions |
| UI-11 | Reconfiguration | server sends the player back to configuration, then play again | E | configuration phase re-entry |

### 10.16 Session and world lifecycle (LC)

| ID | Scenario | Variants | Tier | Why risky |
|---|---|---|---|---|
| LC-01 | Join | cold join with many chunks, first moves after login | S | login packets, join exemption |
| LC-02 | Quit and rejoin | while moving, falling, riding, while flagged; rejoin within 1 s | C | saved VL, data re-creation |
| LC-03 | Death and respawn | each damage cause, bed and anchor spawns | C | respawn handling |
| LC-04 | Dimension change | nether portal both ways, end portal, end exit, end gateway | C | world change |
| LC-05 | Cross-world teleport | plugin teleport between worlds | C | world change plus teleport |
| LC-06 | Reloads with a player online | `/ac reload` while moving, `bukkit:reload confirm` with and without Grim and ViaVersion, `/grim reload`; then a fresh join | C | reload paths, `GrimStatus` |
| LC-07 | Server stop with players online | | E | shutdown path |
| LC-08 | Kicked by another plugin, rejoin | | E | session reset |
| LC-09 | Chunk boundaries at speed | elytra and boat on ice across many chunks, into chunks not sent yet | C | client world fallback, chunk batches |
| LC-10 | World border | approach, pushed back, damage, shrinking border | E | border collision |

### 10.17 Pipeline self-tests (ST)

ST-01 to ST-04, section 9.4. Run before everything else.

### 10.18 Coverage of the catalog itself

The catalog is also kept as data (`catalog.yml`: id, family, status planned, automated or manual-only, relevant
checks). The report shows:

- catalog coverage: automated scenarios out of the catalog;
- packet coverage: every serverbound play packet type, enumerated from PacketEvents at runtime, with the scenarios
  that sent it, and the list of types no scenario ever sent;
- motion coverage (Grim runs): every Grim `MotionType` seen;
- handler coverage: updates delivered per handler interface and per check, judged versus exempt.

## 11. Dimensions

Scenarios say what the player does. Dimensions say under which conditions. A run is scenarios times a set of
dimension values.

### 11.1 Network (proxy)

| Profile | Round trip | Extra |
|---|---|---|
| `lan` | 0 ms | |
| `good` | 40 ms | 5 ms jitter |
| `average` | 100 ms | 20 ms jitter |
| `poor` | 220 ms | 60 ms jitter |
| `mobile` | 150 ms | a 400 to 800 ms stall every 5 to 15 s, then a burst |
| `far` | 300 ms | 10 ms jitter |

Jitter never reorders bytes: each chunk is released at `max(previous release, now + delay)`, as TCP would deliver it.

### 11.2 Client

- Performance: no FPS cap, 30 FPS, 10 FPS (low-end machine), random 200 to 1000 ms freezes (the client catches up
  with several ticks at once, which is exactly what a timer check must survive), periodic short hitches.
- Options: auto-jump on, toggle sprint and toggle crouch, left main hand, sensitivity at 1, 50, 100 and 200
  percent, view bobbing (no packets, kept as a control).
- Humanizer profile: `casual`, `pvp`, `builder`, `precise`.

### 11.3 Server

- Performance: 20 TPS, sustained 15 TPS, single 2 to 5 s freeze, repeated spikes.
- AntiCheat configuration: default; `client-world: false`; production-like (setbacks on, default punishments
  replaced by recording only).
- Grim: absent, or the supported release (bridge active, `PredictionHandler` checks receive data).

Default during tests: punishments are recorded but never executed (a kick would end the scenario), and setbacks
are off except in the production-like configuration, so one false positive cannot cascade into others.

### 11.4 Players

Solo, duo (PvP and pushing), and a load variant where extra protocol bots idle and walk on other plots to load the
server. Their own flags are ignored; they are never test subjects.

### 11.5 Matrix strategy

| Suite | Scenarios | Dimensions | When |
|---|---|---|---|
| smoke | tier S | `lan`, default config, no Grim, `casual` | every pull request |
| core | tiers S and C | `lan`, `average`, `poor`; Grim absent and present; `casual` and `pvp` | nightly |
| extended | all | pairwise combinations of every dimension value (all-pairs, not the full product) | weekly, before releases |
| targeted | a filter (ids, tags, check) | any | on demand while developing a check |

## 12. Beyond scripted scenarios

- **Chaos player (soak).** A behavior tree drives the agent around the `playground` fixture for hours: random legal
  actions from the whole vocabulary, weighted, humanized, seeded. Every flag becomes a bookmark with the last 30 s of
  agent operations and the trace, so it can be replayed and turned into a scripted scenario. Finds combinations
  nobody wrote down.
- **Manual sessions.** A human joins the test server; `/stage run <id> --manual` prints the scenario's instructions,
  the stage records the same events and computes the same verdict. For what is hard to automate (complex redstone,
  the feel of real PvP), and for exploratory testing with live verdicts.
- **Record mode.** The agent records a human's raw input events with frame timestamps while they play; a key
  bookmarks "this flag is false". Input replay is approximate (mobs and other players differ), but the server-side
  trace of the same session is exact and feeds the offline corpus (section 13).

## 13. Trace corpus and offline replay

Live runs are slow; check development needs answers in seconds. Every valid live run can export, per player, the
exact input of the AntiCheat pipeline:

- every `PacketInput` taken from the inbox (client packets, server packets, Grim inputs) with its timestamp, through
  the probe's input tap;
- per tick, the server-side state that the framework reads from Bukkit (what `ExemptionManager.refresh` and the
  listeners read: game mode, flying, gliding, vehicle, swimming, riptide, velocity events, teleports).

A JUnit test (`VanillaCorpusTest`, in the plugin's own test sources) replays each curated trace through a fresh
`PlayerData` and the same dispatch path, and asserts zero violations, no check failure and no near miss above the
threshold. Traces are small (compressed, a few hundred kilobytes) and only verified-valid runs enter the corpus.

Result: `./gradlew test` checks every change against hundreds of real legitimate sessions in seconds. Every false
positive found live becomes a permanent regression test the moment it is fixed.

Prerequisite: Bukkit reads in the framework go through an interface that the replay can feed from the trace. Phase 6
audits every `player()` call in trackers, listeners and checks to find them.

## 14. Reports

Every run writes to `e2e/build/reports/<run id>/`:

- `events.jsonl`: every event from every component, the source of everything else;
- `results.json` and `junit.xml` (for CI), `summary.md` (short, for pull request comments);
- `index.html`: the matrix (scenarios by dimension values, coloured by verdict, filterable by check, tag, verdict),
  and one page per scenario run with the verdict and why, the evidence table, each flag with its debug text and step,
  a timeline (horizontal and vertical speed, height, ground state, exemption bands, buffer per check against its
  max, pending transactions and ping, step boundaries, flag markers), screenshots, the shadow drift table, and links
  to the server and client logs;
- a **repro bundle** per failing scenario: run manifest (git SHA, Paper build, Fabric versions, Grim version,
  dimension values, seed), the agent program, the trace, both logs, screenshots, and the command to rerun only that
  scenario with the same seed.

Across runs, a small history file tracks false positives per check and per family over commits, so a regression is
visible at a glance.

## 15. Repository layout and commands

A separate Gradle build under `e2e/`, so the plugin build never configures Fabric Loom:

```
e2e/
  settings.gradle.kts
  protocol/      shared records: commands, events, telemetry, predicates (Gson, already in both Paper and the client)
  agent/         Fabric client mod (Loom 1.19.x, Minecraft 26.3, Fabric Loader 0.20.x)
  stage/         Paper plugin, test only; compileOnly against AntiCheat and GrimAPI
  runner/        orchestrator CLI: processes, proxy, scenario engine, oracles, reports
    src/main/java/.../scenario/   scenario classes and the scenario registry
  fixtures/      structure templates (.nbt) and catalog.yml
```

Commands (names indicative):

```
./gradlew -p e2e smoke                                   # tier S, default dimensions
./gradlew -p e2e core                                    # nightly set
./gradlew -p e2e run -Pscenario='GL-12*,SD-05*' -Pnet=poor -Pgrim
./gradlew -p e2e run -Pcheck=SpeedA                      # every scenario relevant to one check
./gradlew -p e2e run -Pscenario=JV-06 -Pwatch            # slowed down, HUD, window kept open
./gradlew -p e2e chaos -Pminutes=120 -Pseed=42
./gradlew -p e2e report -Prun=<run id>                   # rebuild the HTML from events.jsonl
```

## 16. CI

- **Pull requests**: unit tests and the offline corpus (fast, always). The live smoke suite runs when the pull
  request touches `check/`, `data/`, `client/`, `latency/`, `listener/` or `network/`, or carries an `e2e` label.
- **Nightly**: core suite; extended suite weekly.
- Runner: Linux with Xvfb and Mesa software rendering, if Phase 0 shows the 26.3 client renders there at a usable
  speed. Otherwise a self-hosted Windows runner. Gradle, Loom and Minecraft asset caches are kept between runs.
- Reports and repro bundles are uploaded as artifacts; `summary.md` is posted on the pull request.

## 17. Phases

Each phase ends with a demonstrable result. Sizes are relative (S, M, L).

| Phase | Content | Done when | Size |
|---|---|---|---|
| 0. Spike | agent joins an isolated server started by the runner; GLFW input with an unfocused window, or the fallback; mouse through the sensitivity formula; side channel; options pre-seeding; Linux and Xvfb trial; startup time and memory measured | one "walk 5 blocks" scenario runs unattended and writes a verdict file | S |
| 1. Vertical slice | runner (processes, ports, template, scenario engine), stage (plots, code fixtures, reset, quiesce), AntiCheat public events, agent operations and predicates, 12 smoke scenarios (BL-01, BL-02, GL-01, GL-02, GL-05, GL-12c, GL-13, JV-02, FL-01, FD-01, SD-01, VH-01), ST-01, JSON lines, console summary, JUnit XML | `./gradlew -p e2e smoke` runs unattended in under 10 minutes, the canary comes out red, the rest green or with real findings | M |
| 2. Oracles and reports | diagnostics probe, evidence, coverage, near miss, suppressed flags, Grim validity oracle, vanilla correction appender, shadow drift, check failures, ST-02 to ST-04, HTML report with timelines, repro bundles, screenshots, quarantine | every smoke scenario has evidence, and a deliberately broken observer is caught by a canary | M |
| 3. Catalog | structure fixtures and authoring command, every tier C family, humanizer profiles, catalog.yml and coverage pages | all S and C scenarios automated; packet coverage lists only types no vanilla action sends in our setup | L |
| 4. Conditions | network proxy and profiles, client FPS and freezes, server lag injection, configuration and Grim dimensions, matrix runner, concurrent players on separate plots | core suite runs nightly over 3 network profiles with and without Grim | M |
| 5. Multiplayer and chaos | second client, PvP and pushing families, background load bots, chaos player with bookmarks | a 2-hour chaos run finishes and every bookmark reruns from its seed | M |
| 6. Corpus and CI | input tap, trace export, Bukkit read seam, `VanillaCorpusTest`, CI workflows | `./gradlew test` replays the corpus; pull requests get smoke results automatically | M |
| 7. Optional | record mode for human testers, tier E families, older client versions through ViaVersion | as needed | L |

## 18. Risks

| Risk | Mitigation |
|---|---|
| Client API changes with every Minecraft version (as `Minecraft.screen` did) | one adapter class, pinned versions, an upgrade checklist |
| The real client does not render under Xvfb, or too slowly | decided in Phase 0; fallback is a self-hosted Windows runner |
| Mouse turning ignored while the window is unfocused | one documented focus mixin, or the key mapping backend |
| Slow suite, heavy memory (about 2 GB per client) | long-lived clients, tiers, pairwise matrix, concurrent players on separate plots of one server |
| Randomness from mobs and physics | NoAI where possible, fixed seeds, random ticks off, weather in dedicated worlds, retries for classification |
| Harness bugs reported as false positives | validity oracles, canaries, Grim as an independent witness |
| Vacuous passes | evidence, coverage, near-miss signals |
| Fabric Loader itself changes behaviour | no gameplay mods, mixin allowlist, client brand "fabric" noted in the manifest |
| Offline-mode servers exposed | bound to 127.0.0.1, generated per run, deleted afterwards |
| The diagnostics probe leaks into production | enabled only by a JVM system property, never by config |

## 19. Decisions needed

1. **CI target**: GitHub-hosted Linux with Xvfb (cheapest, unproven for 26.3 rendering) or a self-hosted runner.
2. **Experimental checks**: fail the suite on their flags (recommended: they are exactly the ones being tuned), or
   report them separately without failing.
3. **Public events API** in the plugin (section 7.1): fine to ship to server owners, or test-only?
4. **Older clients through ViaVersion**: in scope (Phase 7), or 26.3 clients only?
5. **Grim in the core suite**: always both configurations, or Grim only nightly?

## 20. How this changes check development

A check leaves `experimental` only when:

1. its unit tests pass;
2. the offline corpus replays with zero flags and no near miss;
3. every scenario listing it as relevant passes live, in the core suite, over every network profile, with and
   without Grim;
4. its masked-by-exemption list has been reviewed.

A false positive reported by a player becomes: reproduce with a scenario (or a chaos seed, or a recorded session),
fix, add the trace to the corpus, remove the quarantine entry.
