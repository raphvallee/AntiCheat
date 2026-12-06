# False positive testing: the combined plan

Status: phase 0 (spikes), phase 1 (Flight Recorder, session mode), phase 2 (Proving Ground v1), phase 3 (Replay
Lab) and phase 5 (Vouch) are built; the rest is a plan. Branch: `feat/player-action-test-suite`.

This document decides how the three ideas from the review (a recorded play map, an automated straight-line course,
staff-vouched recordings from real players) and the first proposal (`docs/vanilla-test-suite-plan.md`, scripted
scenarios driven by a client agent) fit together. Short answer: **build all three ideas, on one shared foundation,
and keep the first proposal as the toolbox they draw from.** Its scripted, mouse-driven scenarios move to an
optional later module.

## 1. The decision

Every idea produces the same thing: **a recording of what AntiCheat received from a legitimate player**. So the
foundation is a recorder and a replayer, and the ideas become three sources of recordings.

```
   SOURCES (who plays)                     FOUNDATION                          OUTPUTS
   ------------------                      ----------                          -------
   Proving Ground   (idea 1)  --+
   humans, vanilla client,      |      +--------------------+
   purpose-built map            |      |  Flight Recorder   |   traces    +-------------------+
                                +----->|  (in AntiCheat)    +------------>|  Replay Lab       |---> live FP report
   The Line         (idea 2)  --+      |  every packet in   |  (.actrace) |  (tests + CLI)    |---> corpus regression in
   automated, keys only,        |      |  and out, in the   |             |  replays a trace  |     ./gradlew test
   straight line                |      |  order checks saw  |             |  through the real |---> A/B: new check vs
                                |      |  it, plus context  |             |  pipeline offline |     every legit trace
   Vouch            (idea 3)  --+      +--------------------+             +-------------------+
   real players on real servers,
   staff marks them legit
```

Three modules:

| Module | What it is | Lives in |
|---|---|---|
| **1. Flight Recorder** | records players' packets and context into trace files: whole sessions, or a rolling buffer that staff can save ("vouch") | AntiCheat itself (production code, off by default) |
| **2. Replay Lab** | replays traces through the real pipeline without a server: regression tests, reports, A/B comparison of checks | AntiCheat test sources and a CLI task |
| **3. Proving Ground** | a test server with a purpose-built map for humans (idea 1), and The Line inside it, driven by a keys-only client agent (idea 2) | `e2e/` (test-only plugin, Fabric agent, launcher) |

Idea 3 (vouch) is a feature of module 1, used on real servers. It needs no extra module.

**Recordings are kept only when something flagged** (or a check came close to flagging). A session or a saved
window without either is deleted, leaving one summary line (2.9). Every stored trace is therefore a false positive candidate (or a cheater),
never filler.

### 1.1 Why each idea earns its place

| Source | Strength | Weakness | Covered by another source |
|---|---|---|---|
| Proving Ground (human) | real human inputs (mouse, timing, habits), everything a vanilla client can do, combat and building included, pure vanilla client | slow, not repeatable, depends on testers being thorough | thoroughness: zone checklists (4.3); repeatability: The Line |
| The Line (automated) | repeatable, unattended, runs in CI, runs the same course under every network, FPS and server-lag condition, no hard-to-fake mouse movement | only what keys and clicks can do along a straight line: no aim, little combat, little inventory | aim and combat: Proving Ground and Vouch |
| Vouch (production) | real networks, real hardware, real clients (legit mods included), real plugins and maps, play nobody would script | trust depends on staff judgement, privacy, memory cost | trust: labels, automatic rejection, review (5.3) |

Together they cover the most ground: The Line gives depth and repeatability on movement, the Proving Ground gives
breadth on everything a human does, Vouch gives the long tail of the real world. The Replay Lab turns every one of
their recordings into a permanent test that runs in seconds.

### 1.2 One change to idea 1: record on the server, not in the client

Idea 1 suggested a game client that records every packet. Recording inside AntiCheat, on the server, is better:

- testers use the **normal vanilla launcher**, no mod at all, so the client is as vanilla as it gets;
- the same recorder serves idea 3, where no client mod is possible on real players' machines;
- it records what AntiCheat **actually received**, in the order and with the timing the checks saw, which is what a
  false positive depends on. A client-side recording has client timing, before the network changed it;
- it also records the server's packets as they were sent, and the transactions, which latency compensation needs.

The agent used by The Line is still a client mod, but it only presses keys. It records nothing.

### 1.3 What happens to the first proposal

| Part of `vanilla-test-suite-plan.md` | Now |
|---|---|
| Real client only, inputs injected like a keyboard (3.1, 5.1, 5.2) | kept, for the Line agent, keys and clicks only |
| Humanized mouse model, mouse-driven action programs (5.3, 5.4) | moved to the optional module 4 |
| Side channel and runner-driven scenarios (4) | dropped; the server-side stage sequences The Line, the launcher only starts processes and collects files |
| Stage plugin (6) | kept and extended: map generator, zones, checklists, Line sequencer, lag injection |
| One fresh plot per scenario (6.2) | replaced by the fixed Proving Ground world, reset per zone and per pass |
| Public events and diagnostics probe (7) | kept; the recorder is now their main user |
| Oracles and verdicts (9) | kept; computed from traces |
| Evidence that an action happened (8.3) | kept, for Line segments and zone tasks |
| Scenario catalog (10) | kept as the source of zone checklists and Line segments |
| Dimensions and network proxy (11) | kept, for The Line and for testers who want a bad connection |
| Trace corpus and offline replay (13) | promoted from the last phase to the foundation |
| Shadow drift (9.2) | moved to module 4, it needs client telemetry |
| Chaos player (12) | dropped; humans and vouched players give real variety |
| Canaries (9.4) | kept: canary traces in the corpus, a canary segment on The Line |

## 2. Module 1: Flight Recorder

### 2.1 What a trace contains

One file per recording, `.actrace`: a gzip stream of `ACTRACE`, a format version, then length-prefixed entries
(`tag | varint length | payload`), in the exact order the main thread processed them. Length prefixes let tools
skip, count or copy entries without decoding them (trimming, crash scans). Code: `capture/TraceFormat`,
`TraceEntry`, `TraceCodec`.

| Entry | Content |
|---|---|
| `Header` | JSON (`TraceHeader`): format version, plugin version, server version, Minecraft version, server and client protocol, player UUID and name, client brand, source (`session`, `bot`, `watch`, `background`) and labels, consent attestation, `keep-on` and whether near misses were looked for, the full `config.yml` text, Grim bridge running, redactions applied, start and end time, end reason, outcome counts and the first 200 triggers; for a window saved from a rolling buffer, the window (2.4): keyframe time, warm-up, reason, who saved it, note, the flag it was saved for, why a vouch was rejected |
| `Step(step, millis, nanos, tick)` | a pipeline step started with its frozen clock: `JOIN` (the player's data is created), `DRAIN` (the dispatcher drains the inbox), `TICK` (`PlayerDataManager.tick`) |
| `Input(nanos, record)` | one input as the dispatcher processed it: a decoded `ClientPacket` or `ServerPacket` record, or a Grim bridge `IntegrationInput`, with the time it was received |
| `Answer(question, argument, value)` | every value the pipeline took from Bukkit instead of packets, through `ServerView` (2.6) |
| `Event(...)` | every change applied from outside the packets (`ServerEvent`): exemptions from Bukkit events, vehicle moves, VL decay and restore, bypass, Grim availability, config reloads (with the new YAML), lost packets |
| `Outcome(kind, check, value, detail, millis)` | everything held against the player: flag, near miss, setback, check failure, kick, plus flags suppressed by an exemption |
| `Note(kind, text)` | free text: tester bookmarks, zones entered, Line segments (phase 2 and 4) |
| `End(millis, reason)` | the recording ended normally (`quit`, `stopped`, `rejoined`, `shutdown`); a trace without it was cut off |

A window saved from a rolling buffer needs no entry type of its own: its keyframe is a join made of the same entries
(2.4).

`./gradlew traceDump --args="<file>"` prints any trace as JSON lines; `./gradlew traceReport --args="<file>"` writes
an HTML page with the header, a speed timeline and, for every trigger, everything processed in the 2 s before it.

### 2.2 Where it hooks in

- **Order and ticks**: `PlayerDataManager.create` (join), `PacketInputDispatcher` (each input as it drains the
  inbox on the main thread) and `PlayerDataManager.tick`. This is exactly the order and the tick boundaries the
  checks saw.
- **Server reads**: every Bukkit read of the pipeline goes through the player's `ServerView` (2.6), which passes
  each answer to the recording.
- **Outside changes**: `PlayerData.apply(ServerEvent)` records an event, then applies it.
- **Encoding** on the main thread, as each entry happens (the values must be the ones the checks saw: chunk
  sections, for one, are changed later by block updates), into a small buffer handed off once a second or every
  64 KB. **Compression and disk writes** run on one background thread (`TraceStore`), never on Netty or the main
  thread. Players not recorded cost one null check per step.

### 2.3 Recording modes

| Mode | Started by | Records | Used for |
|---|---|---|---|
| Session | joining a server with `capture.sessions` on (the test map): after the consent dialog for real players (2.10), at once for bots | everything from the join to the quit, streamed to a temporary file | the Proving Ground, The Line |
| Watch | `/ac watch <player> [minutes]`, or GUI; `/ac unwatch <player>` | a rolling buffer, default 5 minutes (`capture.buffers.watch-minutes`), with keyframes | staff observing a player before vouching |
| Background | config `capture.buffers.background-seconds` (default 0, off) | a short rolling buffer for every player, for example 60 s | catching a false positive nobody expected |

Session mode has two kinds of players:

- **Bots**: our own scripted client (the Line agent, 4.4) joins the test map and plays its program. Bots are
  recognised by name from `capture.bots` (the launcher sets it on its throwaway server) and never see the dialog.
- **Real players**: anyone who joins the test map is asked, before entering the world, to confirm that they use a
  vanilla client and no cheats (2.10). Only a player who confirmed is recorded.

Rolling buffers and session mode do not mix. On a server with `capture.sessions` on, players who confirmed are
recorded whole and the others (who declined) join unrecorded, with no buffer either. Elsewhere, rolling buffers need
no consent: they stay in memory, only staff (`anticheat.vouch`) or a punishment write one to disk, and the file
stays on the server (2.7).

Whatever the mode, a recording is kept only if something flagged in it (2.9). Triggers that save a rolling buffer:

- **Vouch**: `/ac vouch <player> [minutes] [note]`, or the GUI button: saves the window as `staff-vouched` if it
  holds a trigger. A vouch rejected automatically (5.3) is still saved, as `suspect`, with the reason.
- **False positive report**: alerts get a clickable `[FP]` (staff with `anticheat.vouch`). Clicking it saves the
  window from 30 s before that flag as `reported-fp`, flag included. `/ac fp <player> [minutes]` and the GUI button
  do the same for the last minutes, if something triggered in them.
- **Wrongful kick check**: with `capture.buffers.punish-seconds` above 0 (default 60), when AntiCheat punishes a
  player who has a buffer, the last 60 s are saved as `auto-punish` (at most once per 60 s per player), so a
  player's "I got kicked for nothing" can be checked.

### 2.4 Keyframes (rolling buffers only)

A replay normally starts from a join, where the pipeline starts from scratch anyway. A rolling buffer starts in the
middle of a session, so it needs a starting state (`capture/Keyframes`, `capture/RollingBuffer`):

- A buffer is a list of segments. Every `capture.buffers.keyframe-seconds` (default 30 s) a new segment starts with
  a keyframe; the first one of a player buffered from the join starts with the join itself. Finished segments are
  deflated. The oldest one goes once the next one can start every window the kept duration asks for.
- A keyframe is a join made on the side. A throwaway copy of the player's data is created as if they had just
  joined; what it asks the server is read without side effects (`ServerView.peek`, a setback never runs) and
  recorded. It then gets the events that restore the pipeline (Grim bridge, bypass, the VL of each check, running
  exemptions) and server packets that rebuild the client view: tracked entities with their flags and pose,
  passengers, the player's own attributes, cooldowns, world border, camera, open container, pending knockback,
  transactions still in flight (with the time they left) and the teleport still awaited. A replay that starts at
  the keyframe does exactly the same.
- Not in a keyframe: chunks (no check reads the client world yet; once one does, keyframes must carry the chunks
  around the player), what checks remember, a move in progress.
- **Warm-up**: 5 s (the 3 s join exemption the copy starts with, then 2 s). The copy is not the live data yet: its
  first move resyncs instead of being checked, so it does not ask exactly what the live data asked. The warm-up is
  therefore replayed leniently, even in strict mode, and its outcomes are not compared. Where it ends, the buffer
  writes the live VL of every check (events that change nothing live), so flags the replay could not reproduce in
  the warm-up do not shift the VL of every flag after it. From there on the replay is strict.
- A saved window starts at the newest keyframe whose warm-up is over at the start of the window, or at the join
  (no warm-up). `traceReport` shows the window and marks triggers inside the warm-up.
- Memory: `capture.buffers.max-player-mb` (default 16) and `max-total-mb` (default 256); past a cap the oldest
  segments go, with a console warning at most once a minute.

Sessions recorded from the join never need keyframes, which is why session mode comes first (section 8). Asking
real players for consent before they enter the world (2.10) is what lets their sessions start at the join too.

### 2.5 Raw packets versus decoded records

Decided by the phase 0 spike: **traces store decoded records only**, with our own versioned codec
(`TraceCodec`), no raw bytes. PacketEvents 2.14 cannot rebuild its wrappers from stored bytes without a live
channel: decoding needs the API's netty manager and the per-user registries the server synced to that client.

Consequences:

- a check that needs a packet the capture ignores today (`ClientPacket.Other`) cannot get it from old traces: the
  capture must learn the packet first, and only traces recorded after that carry it;
- records are written by name where PacketEvents types appear (entity, potion and item types, block state ids in
  chunk sections), so reading a trace offline needs a PacketEvents instance with its registries:
  `replay/OfflinePacketEvents` in the test sources provides one, without a server;
- item stacks keep their type and amount only, not their components.

### 2.6 What replay needs from the framework

Built in phase 1 (`server/` package): every read of live Bukkit state or of the clock by the pipeline goes through
one interface, `ServerView`. Live, `BukkitServerView` runs the read and hands the answer to the recording; in
replay, the recorded answer is served back instead. The world is therefore never needed offline: what the server
said about a block, an entity or the player is in the trace.

| Read | Where | How |
|---|---|---|
| wall clock and server tick | everywhere (`ExemptionManager`, `Check.flag`, listeners) | frozen once per step, recorded in the `Step` entry |
| the player as their data is created | `PlayerData`, `ClientStateProcessor.initialize` | answer `JOIN`: game mode, abilities, health, pose, effects, brand, held slot, inventory |
| live states (game mode, flying, gliding, vehicle, swimming, riptide) | `ExemptionManager.refresh` | answer `LIVE` |
| `isInsideVehicle()` after a drain | `PacketInputDispatcher.finishDrain` | answer `IN_VEHICLE` |
| what the server world says about a move (ground, ice, liquids, effects, speed attribute) | `MovementListener`, `MovementTracker` | answer `MOVE` |
| attack target position, box, ping, reach | `CombatListener` | answer `ATTACK` |
| server attributes, entity sizes, usable items | `ClientPlayer`, `ClientEntities`, `ClientStateProcessor` | answers `ATTRIBUTE`, `ENTITY_SIZE`, `USABLE_ITEM` |
| setback teleport accepted | `PacketInputDispatcher.applySetback` | answer `SETBACK` (replay never teleports) |
| world fallback for chunks the client view lacks | `ClientWorld` | answer `SERVER_BLOCK` (block data needs a server: recorded, but a replay that needs it says so) |
| exemptions and other changes from Bukkit events | `ExemptionListener`, `MovementListener`, commands, config reload | `ServerEvent` entries |

`framework.client-world` does not need to be on to record: collisions come from the answers, not from replaying
the chunks.

### 2.7 Privacy and safety

Traces hold everything a player sent. Defaults:

- **Redacted at record time** (`capture/Redaction`): chat message text, every command argument (auth plugins put
  passwords there: `/login`, `/register`), tab completion text after the command name, book titles, anvil rename
  text. Each character becomes `*`, so the packet type, the text length and the timing stay. Sign and book page text
  is never captured in the first place.
- Real players on the test map are told they will be recorded, and must agree, before anything is recorded (2.10).
- Op only: `anticheat.record`, `anticheat.vouch` (default op).
- Stored locally only: `plugins/AntiCheat/traces/inbox/`, with a total size cap and a maximum age. Nothing is ever
  uploaded.
- Promotion into the corpus pseudonymises every UUID and the name (`corpusPromote`, 3.4).
- Memory: per-player and global caps on rolling buffers, compressed segments; when a cap is hit, the oldest
  segment is dropped with a console warning. Phase 1 measures real sizes before any default other than "off" ships.

### 2.8 Commands and GUI

- Built (phase 1, permission `anticheat.record`): `/ac sessions` (running recordings: who, labels, since when,
  triggers so far, size, a `[stop]` button; rolling buffers too), `/ac record stop <player>` (end a recording early,
  same keep rule), `/ac traces` (kept traces newest first, with labels, age, size and triggers, a `[delete]`
  button), `/ac traces delete <file>`.
- Built (phase 5, permission `anticheat.vouch`): `/ac watch <player> [minutes]`, `/ac unwatch <player>`,
  `/ac vouch <player> [minutes] [note]`, `/ac fp <player> [minutes]`. Each answers at once and names the file once
  it is written.
- Player menu (`gui/PlayerMenu`): *Watch* / *Stop watching*, *Vouch legit (save)*, *Save as suspected false
  positive*, with the recorder state shown on the player's icon.
- Alerts: the `[FP]` button (2.3).

### 2.9 Keep only what flagged

A trigger is anything AntiCheat holds against the player: a flag (experimental checks included), a setback, a kick
by AntiCheat, a check failure (a check that threw), or a near miss (a check's buffer reached 75 percent of its
max). `capture.keep-on: flags-and-near-misses` is the default; `flags` ignores near misses to save storage. Near
misses count because a check that came close on a good connection is the one that flags on a worse one.

- **Sessions** stream to `traces/tmp/<id>.actrace.part`, so memory stays flat however long the session. At the quit:
  - no trigger: the file is deleted;
  - a trigger: the file is trimmed 30 s after the last trigger (the start stays, the replay needs the join), moved
    to `traces/inbox/`, and staff with alerts on get a message naming it.
- **Rolling buffers**: a vouch (or `/ac fp`) saves only a window that holds a trigger; otherwise it answers
  "nothing flagged in the last 5 minutes: nothing saved". The `[FP]` button and the wrongful kick check always
  have one.
- **Bots**: with `capture.keep-bot-sessions` on (the `line` profile sets it), a bot session is kept whole, flagged
  or not. The launcher replays it with the same jar for the fidelity check (3.2), then deletes it if nothing but
  the canary flagged (`lineFidelity`).
- **Summary line**: every session leaves one line in `traces/sessions.log`: start, source, player, labels,
  duration, ticks, inputs, triggers, end reason, and the result (`clean`, or `kept file=...`). A few bytes, and still
  the record of how much vanilla play passed. Zones, Line segments and checklist progress join it in phases 2
  and 4.
- **Crash**: on startup, leftover `.part` files are kept (labelled `crashed`, trimmed the same way) if they contain a
  trigger, deleted otherwise. Part files are gzip with a sync flush every second, so a crash loses at most the last
  second.
- **Storage**: kept traces older than `capture.storage.max-age-days`, then the oldest above
  `capture.storage.max-total-mb`, are deleted at startup and after each kept trace.

Consequence: the corpus is made only of past false positives, each of which must replay clean once fixed. There is
no archive of clean play, so a brand new check is measured on fresh data: a Line run and a short session on the
test map with the new build.

### 2.10 Consent dialog

Real players on the test map confirm before they are recorded:

- **When**: in the configuration phase, before the player enters the world. Paper's
  `AsyncPlayerConnectionConfigureEvent` holds the connection until the answer arrives; the dialog is a Paper
  confirmation dialog (`DialogType.confirmation`, `canCloseWithEscape(false)`) whose two buttons send custom click
  actions, answered in `PlayerCustomClickEvent`. Since it happens before the join, the session starts at the join
  with the full state, and the click never reaches the checks (capture starts with play packets).
- **Text** (configurable): "This server records your gameplay to find anticheat false positives. Confirm that you
  use an unmodified vanilla Minecraft client: no mods, no modded launcher clients, no cheats." It also shows the
  client brand the client reported.
- **Buttons**: *I confirm, record me* and *Do not record me*. No answer within 60 s counts as no.
- **Yes**: the player joins and is recorded. The trace header stores the attestation: player, time, text version,
  reported brand.
- **Every join**: the question is asked at each join, not remembered, because the attestation is about the client
  used for that session.
- **No**: the player joins unrecorded (a chat line says so) and can rejoin to be asked again.
  `capture.require-consent: true` disconnects them instead, for a test-only server.
- **Brand**: if the reported brand is not `vanilla`, the dialog says so. The session is still recorded, labelled
  `tester-modded` instead of `verified-vanilla`, so false positives caused by legit mods (Sodium, other launchers)
  are caught too and weighed separately. `capture.allow-non-vanilla-brand: false` refuses to record them instead. A
  brand can be faked, so the label only sorts honest players; the attestation is what counts.

### 2.11 Watching a kept trace (AdvancedReplay, deferred)

Requested: watch the recorded play of a kept trace in game, from the GUI, through the AdvancedReplay plugin
(softdepend: start an AdvancedReplay recording with each session, save it only when the trace is kept, store its
name and start time in the trace header; a *Recordings* menu lists kept traces and their flags, and clicking a flag
plays the replay from 5 s before it).

Deferred until the other phases are done: AdvancedReplay 1.8.19 lists Minecraft versions up to 26.1.2 and needs
ProtocolLib, so its compatibility with Paper 26.3 must be tested first.

## 3. Module 2: Replay Lab

### 3.1 The replay harness

`ReplayHarness` (test sources, `replay/`) builds the same `PlayerData`, dispatcher, listeners and checks as live,
around a `ReplayServerView`, then walks the trace: the `JOIN` step creates the data and runs `PlayerData.join`, each
`DRAIN` step feeds the recorded inputs to `PacketInputDispatcher.process` and ends with `finishDrain` (marked by the
recorded `IN_VEHICLE` answer), each `TICK` step runs `serverTick`, events are applied where they were recorded (a
config reload parses the recorded YAML first). The view serves the clock of the current step and every answer from
the trace; the live supplier never runs. Events and outcomes recorded while the server computed an answer (a
setback teleport exempting the player) are applied or collected before the answer is returned. The replayed player
answers only its UUID and name: any other Bukkit read stops the replay as `UNREPLAYABLE`, since its live value was
never recorded. Checks run unchanged. Output (`ReplayResult`): every outcome, next to the recorded ones.

Two modes:

- **Strict**: the pipeline must ask exactly what was recorded, in order, or the replay stops as `DESYNC`. For a
  trace recorded by the same build.
- **Lenient**: for traces recorded by another build, which may read the server differently (a new check asks a new
  attribute, two reads swap). An answer is matched by question and argument among the answers recorded for the
  same input; a question with none gets the last answer to it, or a neutral value; answers never asked are skipped.
  Each case is counted (`reordered`, `filled`, `unused`) and shown with the result, so an approximate replay is
  never mistaken for an exact one. Without this, every change to what the pipeline reads would break the corpus.

### 3.2 Fidelity rule

Replaying a trace with the plugin build that recorded it must reproduce the live outcome exactly: same flags, same
VL, same setbacks, same near misses and suppressed flags, in the same order. Kicks are left out: they come from
timers outside the replayed code. A difference means the harness misses an input, and the replay result cannot be
trusted.

Checked by `FidelityTest` on every build: `ScriptedSession` drives the real pipeline with scripted packets and a
server that answers from a script, records it like live, then replays it strictly and compares. The Line will
also replay its own fresh traces with the same jar (phase 4).

### 3.3 Uses

- **Corpus regression** (`VanillaCorpusTest`, part of `./gradlew test`): every promoted trace (each one a past
  false positive) must replay, leniently, with no flag, no setback, no check failure and no near miss. False
  positives not fixed yet are quarantined with an issue link and an expiry date: skipped until then, failed after,
  and failed as well once they replay clean, so the quarantine gets lifted.
- **Replay one trace**: `./gradlew replay --args="<trace> [--check SpeedA] [--lenient]"` prints the triggers per
  check, live and replayed, whether the outcome is the same, and writes `<trace>.replay.html`: the `traceReport`
  page plus the replay verdict. Strict first; a trace from another build that desyncs is replayed again leniently.
- **A/B comparison**: `./gradlew replayCompare --args="[traces or folders] [--save file] [--against file]"`
  replays the corpus (by default) and prints, per trace and per check, the triggers live and now. To compare two
  builds, run it on the first with `--save`, then on the second with `--against`. Replaying with an arbitrary old
  jar in the same process is not supported: builds before the `ServerView` seam cannot replay at all.
- **Canaries**: traces labelled `canary` must flag, so a replay that silently stopped flagging fails the build.

### 3.4 Corpus

- `src/test/resources/corpus/<label>/<name>.actrace`, with an optional `<name>.expect.json` holding a quarantine
  (`issue`, `until`, `reason`).
- Labels, in order of trust: `verified-vanilla` (Proving Ground with a vanilla client, The Line), `tester-modded`
  (Proving Ground with a modded client), `staff-vouched`, `reported-fp`, plus `canary`. `suspect` traces are never
  promoted as legit (`corpusPromote` refuses), only as a canary.
- Only flagged recordings exist, so every new trace is either a false positive or a cheater (or a bot artifact);
  the review decides which.
- New traces land in the server's inbox. A developer looks at the replay report, then promotes them:
  `./gradlew corpusPromote --args="<trace> verified-vanilla [--quarantine <issue> --until <yyyy-mm-dd>]"`. It
  replays the trace first: a legit trace that still triggers needs a quarantine, a canary must flag. A trace
  labelled `grim-flagged` (4.3) goes in as `verified-vanilla` only with `--grim-reviewed`, once someone has read
  Grim's witness notes in its report and judged them Grim's own false positives. It is
  **pseudonymised** on the way in (every UUID mapped to a stable stand-in per trace, the name replaced, the name
  dropped from the file name), since the corpus is committed; `--keep-identity` skips that.
- Git LFS for the corpus once it grows past a few megabytes (decision in section 10).
- When Minecraft's protocol changes, traces keep their protocol version. The Line re-records its part
  automatically; human traces replay as long as the decoded records still mean the same thing, otherwise they are
  retired.

## 4. Module 3: Proving Ground

A test server and a purpose-built world, generated by a test-only plugin, the **stage** (`e2e/stage`), from code
(v1) and later from structure templates kept in git, never from a world save. Humans play its zones (idea 1); The
Line runs through it (idea 2).

The stage talks to AntiCheat only through its public API (`me.raph.anticheat.api`): the `AntiCheatApi` service (is
this player recorded, where their trace will be kept, add a note or a label to their recording, which exemptions
run for the player, Grim's largest prediction offset since the last call), `OutcomeEvent` (every flag, near miss,
setback, check failure and kick, on the main thread) and `WitnessEvent` (another anticheat, Grim, flagged the
player).

### 4.1 Server profiles

| Profile | For | Settings |
|---|---|---|
| `provingGround` | human testers | `./gradlew -p e2e provingGround [-PwithGrim]`; port 25566, so a dev server on 25565 can run at the same time; online mode on (real accounts); nobody is op by default (op yourself from the console for `/pg rebuild` and map editing); AntiCheat with `capture.sessions` on (consent dialog, 2.10), punishments and setbacks off (one false positive must not hide the next), each tester sees their own triggers in chat; Grim optional as an independent witness. The stage applies this itself: on load it edits AntiCheat's `config.yml` and logs what it changed |
| `line` | The Line, unattended | `./gradlew -p e2e line` (or `:stage:lineServer` alone); `e2e/stage/run/line`, whose worlds and plugin configs are reset at every start (traces and results stay); 127.0.0.1:25567, offline mode, `allow-flight` on so the vanilla fly kick never ends a run; the stage runs in line mode (`-Dstage.mode=line`) and applies the `line` profile: the proving ground settings plus the agent in `capture.bots` and `capture.keep-bot-sessions` on. The bot joins without a dialog; a local human can join too and gets the dialog |

### 4.2 The map

A hub with a pressure plate per zone. Each zone covers one or more families of the catalog
(`vanilla-test-suite-plan.md`, section 10). The stage builds the world `proving_ground` (void, no mobs, no weather,
always day) on first start, zones 256 blocks apart, and rebuilds it when the layout version in the code changes.

| Zone | Catalog families | Content | v1 |
|---|---|---|---|
| Surfaces | GL-08, GL-12, GL-14 to GL-16, JV-03, JV-04 | 20 lanes of walkable blocks and fractional heights: slabs, stairs, snow, carpet, trapdoors, beds, odd shapes, path, soul sand, honey, mud, cobwebs, powder snow, slime, magma, fences, walls, scaffolding, lily pads | built |
| Ice rink | GL-08 | ice, packed and blue ice lanes, open and under a 2-block ceiling | built |
| Parkour | JV-01 to JV-09 | gaps 1 to 4, up and down jumps, head hitter, neo, ladder jump, trapdoor steps, fence post; v1 is a line of jumps over a shallow pit, not a tower | built |
| Climbing tower | CL-01 to CL-04 | ladders, every vine, scaffolding, powder snow | later |
| Water world | FD-01 to FD-10 | deep pool, currents, a waterfall, bubble columns up and down, waterlogged blocks, lava pool (fire resistance plate) | built |
| Drop tower | FL-01 to FL-06 | ledges at 3, 10, 20, 40 and 60 blocks over hard and soft landings (water, hay, slime, cobweb), water bucket clutch | built |
| Launch pad | SD-04 to SD-08, SD-13 | slime launcher and piston fired by the stage once you stand still on them, jump pads (stage velocity), wind charges, TNT bunker with Resistance V, riptide pool | built (riptide pool without the rain roof) |
| Elytra canyon | EF-01 to EF-04 | launch tower, fireworks dispenser, rings, landing strips | later |
| Flight deck | EF-05 to EF-09 | game mode and flight buttons (the stage reacts to vanilla buttons) | later |
| Garage | VH-01 to VH-09 | boat lake and blue-ice track, rail loop, horse paddock, strider lava, camel track | later |
| Arena | CB-01 to CB-13, PV-01 to PV-05 | dummy mobs with floor marks 1, 2 and 3 blocks away, odd hitbox gallery, moving mob pen, PvP pit; mobs never die | built, without the PvP pit |
| Build yard | BI-01 to BI-17 | mining wall of 20 kinds of block (grows back), bridging lane over the void with a water net, pillar field, protected pad; placed blocks vanish after 3 minutes | built |
| Workshop | IU, IN, UI families | every container and interactable, item tables | later |
| Effects lab | GL-09 to GL-11, FD-06 | buttons for every effect and movement attribute | later |
| Gateways | LC-03 to LC-05, LC-09, LC-10 | portals, death pit, world border yard | later |
| The Line | most movement families | section 4.4; humans can walk it too | phase 4 |

The zones marked later come with phase 6. v1 has no structure templates: every zone is code, which keeps it easy
to review and lets a zone move or grow without a world editor.

### 4.3 How a tester session works

1. Join `localhost:25566` with the vanilla launcher, no mods. Before the world loads, a dialog asks you to confirm
   a vanilla client and no cheats (2.10). Once you confirm, the recorder starts a session. A tester who declines
   plays unrecorded, and the sidebar says so.
2. You spawn in the hub, where the sidebar shows your coverage per zone. Step on a zone's plate to go there with
   its kit; the gold plate at each zone's entrance brings you back.
3. Entering a zone shows its checklist on the sidebar: tasks taken from the catalog ("sprint-jump the 3 and 4-block
   gaps", "land in water from 40 blocks"). The stage ticks a task off on its own when it sees the evidence: an
   event (a hit, a broken block, a riptide), a position, or a **run**. A run is a station with a start box and a
   goal box, crossed without leaving its area, in the style the task asks for (walk, sprint, sprint jump, sneak,
   judged from the ticks in between). Each tick off writes a `mark` note into the trace; entering a zone or a
   station writes a `zone` or `station` note, so the trace report places every trigger ("at Parkour > 4-block
   gap"). Notes never keep a recording on their own.
4. Any trigger (flag, near miss, setback, check failure, kick) shows in chat at once, at most one line per check
   every 1.5 seconds, with *[Bookmark]* (a `bookmark` note at that moment) and *[Note]*; `/pg note <text>` adds a
   note at that point.
5. `/pg reset` rebuilds the current zone and refills its kit (once per 10 seconds); `/pg kit`, `/pg hub` and
   `/pg zone <id>` do what they say. `/pg tag <condition>` records conditions, for example `net=poor` for a tester
   who joined through the latency proxy (phase 6). For ops: `/pg rebuild` rebuilds every zone, and an op in
   creative can edit the map (a rebuild undoes it).
6. On quit, a session where nothing triggered is deleted and leaves one summary line (2.9). A session with triggers
   is kept, trimmed, and labelled `verified-vanilla` (vanilla brand) or `tester-modded` (any other brand). With
   `-PwithGrim`, every Grim flag adds a `witness` note (at most one per check per second) and the label
   `grim-flagged`, so the review sees what an independent anticheat thought; a Grim flag alone keeps nothing.
   `/pg summary` shows the triggers so far (each a false positive candidate, grouped by check and place, bookmarks
   marked), a button to copy the replay command for the kept trace, and the checklist coverage per zone. The stage
   also writes `plugins/AntiCheatStage/sessions/<time>-<name>.json` with the same data, for tooling.

### 4.4 The Line

A straight lane running east, 5 blocks wide, cut into **segments** separated by 4-block **reset pads**. Each
segment is one edge case. The player always faces east.

- **No mouse movement, ever.** When a segment needs another pitch (bridging and pillaring need to look down), the
  stage sets it with the teleport that starts the segment. Server-set rotation is what any plugin teleport does;
  the reset pad absorbs the teleport exemption before the segment starts.
- **Keys and clicks only**: forward, left, right, jump, sneak, sprint, hotbar keys, attack and use clicks (placing a
  boat, firing a firework, hitting a mob straight ahead).
- **Position-triggered inputs**: "tap jump when x reaches the edge minus 0.3", "hold sneak from x = 412". Never
  fixed tick counts (the riptide and elytra lessons).
- **Reset pads**: the agent releases every key and stands still for 10 ticks, so every segment starts from rest and
  every flag belongs to one segment.

Segments (first set, each an id from the catalog):

| Group | Segments |
|---|---|
| Surfaces | every walkable block, fractional heights, stairs and slabs up and down, fences and walls to jump |
| Ice | ice, packed, blue; open and under a 2-block ceiling |
| Slow and bouncy | soul sand, honey, cobweb, berry bush, powder snow, slime, beds, magma |
| Jumps | gaps 1 to 4 with position-triggered jumps, head hitter tunnel, step-up rows |
| Climbing | a ladder wall walked into with forward held, vines, scaffolding walked through |
| Fluids | wading strip, deep water crossing with jump held, bubble column up into an air pocket, current conveyor, lava strip with fire resistance |
| Falls | drop shafts of 3, 10 and 20 blocks into water, hay, slime, ground |
| Server pushes | piston and slime launchers on tripwires, dispensers firing arrows and wind charges, a mob gauntlet (zombies in side pens), a TNT chamber with Resistance, stage jump pads, a mid-segment teleport |
| Conditions | food dropping to 6 during a sprint, Speed II, Jump Boost II, Slowness, scale and step height attributes, each applied by the stage on the pad |
| Vehicles | place a boat on a blue ice strip, ride, sneak out; minecart rail section |
| Flight | climb a ladder tower, jump, glide down a canyon, fire fireworks with the use key |
| Wet line | riptide segments, run as a separate pass in the rain world |
| Canary | one segment where the agent's canary path sends an impossible pitch: `BadPacketsA` must flag, or the run aborts |

**Passes**: the stage runs the whole Line several times per run, one input style each: walk, sprint, sprint jump,
sneak, jump spam, diagonal (forward plus left or right), auto-jump on, toggle sprint on. Segments with their own
program (boats, gaps) override the style.

**Who does what**:

- The **stage** sequences everything server side: pass list, conditions per pass and per segment, teleports, end
  detection, results file. There is no control traffic in the Minecraft connection and no side channel.
- The **agent** (Fabric client mod) holds one table of segment programs and runs the one matching where it stands.
  Input enters like a physical keyboard and mouse buttons (first proposal, 5.1 and 5.2), so screens and key
  routing stay vanilla. Pre-seeded options, join watchdog and one adapter class for Minecraft's API (first proposal,
  5.6).
- The **launcher** (Gradle task) builds the throwaway server, starts the proxy, the server and one or more clients
  (parallel lanes for concurrency), waits for the results file, replays every trace with the same jar (3.2),
  deletes the clean ones (2.9) and writes the report.

**Verdict per segment and pass** (first proposal, section 9). The stage computes it live, from the same events the
trace records (`OutcomeEvent`, `WitnessEvent`, the exemptions and Grim's offset through the API, the server's
teleports), and writes it into the trace as a `line` note:

- `FAIL`: any flag, setback, kick or check failure from AntiCheat, even when the segment did not complete (the
  client is vanilla either way);
- `WARN`: near miss (buffer at 75 percent of max), weak coverage (an exemption running for more than half of the
  segment's ticks), flags suppressed by an exemption;
- `INVALID`: no evidence the segment happened (height gained or lost, no fall on a gap, velocity received, teleport,
  glide started, vehicle ridden, the canary flag), the agent did not leave the pad or reach the next one in time,
  left the lane or died, Grim's offset above 0.001 or a Grim flag, a vanilla correction (a teleport with no cause:
  "moved wrongly");
- `PASS` otherwise.

Not plain vanilla (Grim, a server correction) wins over `FAIL`: a flag there may be right. Every outcome between the
agent's arrival on a pad and its arrival on the next belongs to that segment, so every flag belongs to exactly one.
The canary's `BadPacketsA` flag is evidence, not a failure; without it the run aborts at once.

**Matrix** (first proposal, section 11): passes times network profiles (proxy), client FPS caps and freezes, server
lag injected by the stage, Grim absent or present, AntiCheat configuration. Smoke: one sprint jump pass, no lag,
a few minutes. Nightly: every pass under `lan`, `average`, `poor`, with and without Grim.

#### What is built (phase 4)

- `e2e/line`: the Line as data, plain Java shared by both sides: `Style` (the passes), `Segment` and `Segments`
  (the catalog: 42 segments, canary first), `Line` (the layout: lanes 24 blocks apart along z, pads and segments
  east from x = 0, `locate(x, z)`), `Driver` (the agent's logic, behind a `Body` interface so it is unit tested),
  `SegmentRun` and `Verdict` (what happened in a segment, and its judgement).
- `e2e/agent`: the Fabric client mod. `LineAgent` connects (and retries until the server is up, with a join
  watchdog), runs the `Driver` at the start of every client tick and quits when the server sends it away. `Game` is
  the one adapter class: keys go through `KeyMapping.set` and `KeyMapping.click` with the bound key, like the
  keyboard and mouse handlers; the canary sends a rotation with pitch 95. `runLineClient` pre-seeds `options.txt`
  (no onboarding, no pause on lost focus, small view, no sound).
- `e2e/stage` line mode: `LineBuilder` builds every lane from the segment ids, `LineMode` sequences the passes
  (teleport to the pad center with the segment's yaw, pitch and start height, conditions and kit on the pad, jump
  pad, mid-segment teleport and food drop when the agent gets there, timeouts, cleanup) and `LineResults` writes
  `plugins/AntiCheatStage/line/results.json`, `report.txt` (summary, every non-pass, the grid) and a timestamped
  copy. The run ends with a kick ("line finished") and a server shutdown (`line.shutdown`).
- `./gradlew -p e2e line [-Pline.passes=sprint-jump] [-PwithGrim]`: server and agent side by side, then
  `lineFidelity` (root project) replays the agent's trace, deletes it when clean and faithful, writes its replay
  page otherwise, and fails on an aborted run, a `FAIL`, or a replay that differs from live.

What the first runs taught (each now fixed and covered by a test):

- the self-replay found a seam bug at once: attribute values came in a `Map.copyOf`, whose iteration order changes
  with every JVM, and the pipeline asks the server about each attribute in that order, so a replay asked its
  questions in another order than live. `ServerPacket.Attributes` now keeps its values sorted;
- the first segment must start after AntiCheat's join exemption (3 s), or it plays exempt: the first pad comes 4 s
  after the join;
- a gap jump at a fixed position loses up to a tick of run-up: gaps jump with an `EDGE` tap, on the last tick before
  the player's center passes the edge plus half its width (judged from its speed), after an 8 block run-up. A flat
  4 block gap is beyond one sprint jump without momentum, so `gap-4` starts one block higher and lands one down;
- a raised pad starts one block into the pad, so an agent arriving at lane level enters the pad (and is teleported)
  before it runs into the platform;
- a sneaking player does not walk off a ledge higher than its step height, so every way down on the Line is half
  block steps (after `block-jump`, `step-ups`, the ladder wall, in and out of the powder snow, which has no
  collision for a sneaking player).

A smoke pass (`-Pline.passes=sprint-jump`) takes about 3 minutes, the eight passes about 31. The first full run
gave no `FAIL` in 336 segment runs, 9 `WARN` (`boat` in every pass and `jump-pad` once: the vehicle and velocity
exemptions cover more than half of those segments, a coverage gap to look at) and the 4 sneak `INVALID` the half
steps fixed, with a faithful self-replay of 37,406 ticks.

#### What is built (phase 6)

**The rest of the segments.** The catalog now has 54 segments (42 before):

| Segment | What it is | Evidence |
|---|---|---|
| `berry-bush` | two rows of grown sweet berry bushes: slow, and they hurt while the player moves | reaching the next pad |
| `vines` | the ladder wall again, with vines | rose 3.5 |
| `bubble-column` | a pool that is all bubble column, under a glass ceiling three blocks up: the column pops the player out of the water into the air pocket again and again (forward only: a sneaking player does not walk off into water) | rose 0.6 |
| `current-with`, `current-against` | shallow flowing water from a source down to level 7, with and against the player (upstream with forward and sprint: a sneaking player cannot wade against a current) | reaching the next pad |
| `slime-launcher` | a row of slime blocks in the lane's center row on one sticky piston, obsidian around it; the stage powers the piston when the player stands on the row; walked with forward only, so a jump is never taken for the lift | rose 0.9 |
| `piston-shove` | pistons in the north wall, two high, pushing two blocks into the lane as the player passes | shoved 0.5 sideways |
| `arrows`, `wind-charges` | dispensers in the north wall at chest height; the stage fires each one as the player comes level with it (two ticks ahead, at its speed), until one hits | velocity received; shoved 0.5 sideways |
| `zombies` | four zombies that cannot walk (speed 0), close enough on both sides of the center row to hit the player as it passes (1 damage) | velocity received |
| `tnt` | a glass chamber; the stage sets off TNT two blocks north of the player, who has Resistance V from the pad; explosions on the Line never break blocks | shoved 0.8 sideways |
| `minecart` | place a minecart on powered rails, board it, ride (the stage nudges the still cart once the agent is in, as a powered rail against a block would), get out on the powered rails, walk over the brakes | rode |

Pushes the client simulates itself (pistons, slime, bubble columns, currents) come with no velocity packet, which is
exactly why they are worth a segment; a new `SHOVE` evidence (the farthest the player got off the lane's center
line, sideways) proves the sideways ones. Mechanisms are put back as built every time the agent arrives on their
pad, so a style can come back in a later pass.

What building them taught:

- a piston pushes at most 12 blocks, and slime blocks stick to every neighbour: a 5 by 5 slime floor on 25 pistons
  never moved. One row of slime blocks in obsidian (which cannot move and is not dragged) on one piston works;
- firing every dispenser at once hits only a player who happens to be level with the first one: a jumping or
  slow player was missed in most passes. Each dispenser now fires as the player comes level with it;
- a minecart started by the rider's forward key alone (vanilla adds 0.001 a tick until the cart is fast enough for
  powered rails) did not start in one pass out of three, and getting out where the brakes stop the cart missed when
  they stopped it early; the nudge and the exit on the powered rails fixed both;
- the slime launcher lifts the player one block every time, but the bounce after it goes from nothing to about 6
  blocks from one run to the next, the same pass included (where the client's piston tick meets the player, most
  likely). The proof is the lift, walked without jumping; why the bounce varies is still open;
- a sneaking player in five rows of berry bushes took long enough to die of them, and cannot wade upstream at all.

**Run only some segments**: `-Pline.only=arrows,tnt` (the canary always plays), for working on a segment without
playing the whole Line.

**Server lag** (`LineLag`): the stage stalls its main thread, so ticks come late and in bursts, the client's packets
queue up and the server answers late. Profiles: `spikes` (250 to 750 ms every 4 to 8 s, like a slow autosave or a
GC pause), `low-tps` (60 ms ticks, about 16 TPS, with a 150 ms hiccup now and then) and `freezes` (2 to 3 s every 20
to 40 s), seeded (`line.lag.seed`, the same seed stalls at the same ticks), from the agent's first pad to the end of
the run. `./gradlew -p e2e line -Pline.lag=spikes`, or `line.lag` in the stage config. Each segment records the
stalls that hit it, and the report says so next to every segment that did not pass.

**Network profiles** (the latency proxy, `e2e/proxy`): a small plain Java TCP proxy between a client and a server on
127.0.0.1 that delays each direction of every connection by a profile: `lan` adds nothing, `average` adds about 50 ms
of round trip (25 ms each way, plus or minus 4 ms of jitter), `poor` about 170 ms (85 ms each way, plus or minus 15
ms) with stalls of 200 to 400 ms every 20 s on average, like a bad wifi that holds traffic and then lets it all go at
once. Jitter never reorders bytes, and there is no packet loss (TCP would only retransmit). One seed drives it all,
printed at start with the profile and ports. For the Line, `-Pline.network=lan|average|poor` (and
`-Pline.network.seed=42`) runs the proxy on 127.0.0.1:25568 in front of the Line server and points the agent at it;
without it the agent connects directly. The proxy exits on its own 30 s after the agent's last connection closes, or
with an error if nothing reaches the server within 15 minutes. Testers can put it in front of the Proving Ground:
`./gradlew -p e2e :proxy:run --args="--profile poor"` listens on 127.0.0.1:25568, forwards to 127.0.0.1:25566 and
runs until stopped (`--help` lists the options; it never listens on 25565).

**CI** (`.github/workflows/e2e.yml`): manual only (`workflow_dispatch`, from the Actions tab or `gh workflow run
e2e.yml`), on GitHub-hosted Linux, with a choice of suite:

- `corpus`: the plugin build (which replays the corpus) and the e2e unit tests;
- `smoke` (default): `corpus`, then one Line run with the passes, segments (`only`), network profile, server lag and
  Grim chosen in the form;
- `matrix`: `corpus`, then the eight passes under `lan`, `average` and `poor`, without lag and with `spikes` (six
  jobs).

The Line runs through a composite action (`.github/actions/line`): Java 25, Xvfb and Mesa (software OpenGL and
Vulkan, the runners have no GPU), `xvfb-run ./gradlew -p e2e line ...`, then the results, the kept traces and both
logs as an artifact. Actions are pinned to commit SHAs. It is tested locally with
[act](https://github.com/nektos/act) and Docker, never on GitHub yet:

```
act workflow_dispatch -W .github/workflows/e2e.yml -j smoke --input passes=sprint-jump     --input only=stone,gap-2,arrows,boat --input network=poor --input lag=spikes     -P ubuntu-latest=catthehacker/ubuntu:act-latest
```

Under act the upload steps are skipped (`!env.ACT`): act's artifact server does not speak upload-artifact v7.
Setting it up taught two things: act cannot resolve these actions' version tags ("unsupported object type"), which
pinning to SHAs avoids, and `gradlew` was committed without its executable bit, so the launcher now starts the
nested `lineFidelity` through `sh` and the bit is set.

Runs, on the development machine (Windows) unless said otherwise:

- the eight passes, no lag, direct: 432 segment runs in 41 minutes, no `FAIL`, 24 `WARN`, 4 `INVALID` (the slime
  launcher bounce and a wind charge shove just under its threshold, both since changed), a faithful self-replay.
  The trace was kept: `piston-shove` gave a `NEAR_MISS` of `SpeedA` in the sprint and toggle sprint passes, the
  first finding of the new segments (a piston moves the client by itself, with no velocity from the server). The
  `WARN`s are the coverage gap phase 4 found (`boat`, now `minecart` too, and `zombies`: the vehicle and velocity
  exemptions cover more than half of those segments);
- sprint jump and walk under `poor` and `spikes` (84 stalls, 44 s in all): 108 segment runs, no `FAIL`, one
  `INVALID` (the jump pad's trigger window was skipped by a 613 ms stall, since fixed: it fires from its dx on), a
  faithful self-replay;
- under act (Linux, Xvfb, software rendering): `corpus` passes, and a `smoke` of sprint jump over `stone`, `gap-2`,
  `arrows` and `boat` through the `poor` proxy with `spikes` passes with a faithful self-replay.

#### Performance profiling

Every Line run also measures what AntiCheat costs. The stage starts AntiCheat's profiler
(`AntiCheatApi.startProfiling`) when the agent joins and reads it (`AntiCheatApi.profile`) when the run ends, so the
numbers cover the join (its chunks), every pass and the pads, under the run's network profile and server lag. `Profiler` (package
`profile`) measures, while started:

- the main thread time of every server tick (the drain, then the tick): mean, p50, p95, p99, p99.9, max, and the
  mean as a share of a 50 ms tick;
- each part of the pipeline: `capture-client` and `capture-server` (decoding and queueing, on Netty threads),
  `drain` and `tick` (main thread);
- every check by id: calls, total, mean and max per call, and the checks' share of the main thread time (the rest
  is the framework: client view, trackers, exemptions);
- the main thread time per player and tick: every tick's time over the players online at that tick, summed, so it
  stays right when agents join and leave during the run;
- `server-reads` (every read of the server through `ServerView`, timed in `BukkitServerView`) and `record` (writing
  the player's trace, a `TimedSink` around the Flight Recorder or rolling buffer), both part of `drain` and `tick`.

They go into `results.json` (`performance`, in nanoseconds) and at the end of `report.txt`, which `lineFidelity`
prints. When off, each measuring point costs one volatile read; when on, every call includes the timer (two
`System.nanoTime()`, tens of nanoseconds), which is most of what a check that does almost nothing shows. The numbers
are live ones, on a machine that also runs the client: compare runs made on the same machine and settings.

To see where the time goes inside a section, `-Pline.jfr` records the whole server with Java Flight Recorder
(`settings=profile`) into `e2e/stage/run/line/line.jfr`, for JDK Mission Control or `jfr print`. In CI it is the
smoke suite's `jfr` input, and the recording is part of the artifact.

**Parallel clients**: `-Pline.clients=N` starts N clients at once (`LineBot1` .. `LineBotN`, run folders
`e2e/agent/run/line-client` and `line-client-<k>`), never more than the distinct styles of the run. Each style
belongs to one agent (distinct style j to agent j mod N), so an agent plays its passes in its own lanes and two
agents never share a lane; the stage tracks each agent apart (`AgentRun`), cleans up only the agent's own lane, kicks
an agent once it played all its passes, and ends the run when every agent is done. A canary that does not flag, an
agent that leaves early or never joins aborts the whole run. `results.json` lists the `agents` (name, passes, trace)
and names the agent of every segment; `lineFidelity` replays every agent's trace. `-Pline.keep` keeps clean traces
(for `replayBench`). In CI it is the smoke suite's `clients` input, and the action gives Gradle `clients + 3`
workers (each client, the server and the proxy hold one for the whole run). Four agents play the walk, sprint, sprint
jump and sneak passes in 11 minutes instead of about 20. In two full four agent runs, `arrows` (and once
`wind-charges` and the walk `minecart`) were `INVALID` in some lanes: no projectile hit, the cart did not start. The
same segments pass with one agent and in shorter parallel runs (`-Pline.only`): still open.

**Replay benchmark**: `./gradlew replayBench --args="<trace> [--players 1,10,50] [--rounds 3] [--warmup 5]"` replays
one kept trace as N players at once, on one thread, a server tick at a time (`ReplayHarness.Session`), times each
player's work and checks that every copy still reproduces the live outcomes. It reports the time per tick for N
players, the time per player and tick, how many players fit in a 5, 10 or 25 ms budget, and the checks.
`-Pbench.jfr` records it into `build/bench.jfr`. Replayed answers stand in for the server reads and nothing is
recorded, so it measures the pipeline alone, without Bukkit.

What the numbers said (December 2026, development machine):

- the pipeline alone (replay benchmark, one sprint jump pass): about 1 microsecond per player and tick, flat from 10
  to 100 players (100 players: 0.1 ms per tick);
- live, four agents: 51 to 83 microseconds per player and tick depending on the run (the same machine runs the four
  clients; every section moved together between the two runs). About 26% is server reads, 31% trace recording
  (bots are always recorded on the Line, a server only records the players it watches), 7% checks;
- the costliest server read is the movement probe (`BukkitProbes.move`). Its block scan asked Bukkit for the tags of
  every block (`Tag.isTagged`); `BlockKinds` now caches them per material (cleared when the server reloads its tags),
  and the scan reads materials without building `Block` objects. What is left of the scan is the chunk lookup of
  every block (`World.getType`);
- so, without recording, about 35 to 57 microseconds per player and tick: 100 players take 3.5 to 5.7 ms of a 50 ms
  tick. Moving the pipeline to Netty threads is not needed for that.

Left for later: client FPS caps and freezes, the wet line (riptide in a rain world), the remaining
Proving Ground zones, and AdvancedReplay.

## 5. Vouch in practice (idea 3)

### 5.1 The staff flow

1. A staff member watches a player they believe is legit: `/ac watch <player>` or the GUI. The rolling buffer is now
   5 minutes for that player (`/ac unwatch` goes back to the background buffer, or none).
2. They decide the player is legit: `/ac vouch <player> 5 "known player, survival build session"` or the GUI
   button.
3. If AntiCheat flagged that player inside the window, the window is saved as a `staff-vouched` trace with who
   vouched and the note, and each flag in it is a strong false positive candidate with a full recording. If nothing
   flagged, nothing is saved and the command says so (2.9).
4. Separately, any staff member seeing a suspicious alert clicks `[FP]` on it to save the window around it, or
   runs `/ac fp <player>` for the last minutes.

### 5.2 What vouched traces are best at

False positives only real players produce. Real mice: aim and rotation checks, which The Line cannot exercise and
testers only partly. Real networks and machines: timing problems no proxy profile imitates exactly. Legit client
mods (Sodium, minimaps, other launchers): false positives real servers would actually see.

### 5.3 Keeping the corpus honest

A vouch is a human judgement, and a closet cheater vouched by mistake would teach the corpus that cheating is legit.
So:

- the trace records who vouched, when, and the client brand;
- a window is rejected automatically if Grim flagged the player in it, or if a check marked high-confidence flagged
  (the `PACKET` category, such as `BadPacketsA`, which a vanilla client cannot trigger); it is still saved, labelled
  `suspect` with the reason, and `corpusPromote` refuses it as legit;
- vouched traces enter the corpus only after a developer reviews the replay report;
- corpus results are reported per label, so a false positive seen only in `staff-vouched` traces is weighed
  differently from one seen in `verified-vanilla` traces.

## 6. Coverage: which source covers what

| Area | The Line | Proving Ground | Vouch | Module 4 (optional) |
|---|---|---|---|---|
| Ground movement, surfaces, collisions | main | yes | yes | |
| Jumps, parkour, steps | main (straight gaps) | main (any angle) | yes | |
| Falls, climbing, fluids | main | yes | yes | |
| Server-driven motion (knockback, explosions, pistons, launches) | main | yes | some | |
| Effects and attributes | main | yes | rare | |
| Vehicles, elytra | straight sections | main | yes | |
| Combat, reach, hitboxes | targets straight ahead only | main | main | automated aim |
| Rotation and aim heuristics | no (fixed camera) | yes | main | humanized mouse |
| Building, mining, interaction | pillar and bridge only | main | main | |
| Inventory, containers, UI packets | little | main | main | |
| Network, FPS, server lag | main (every condition) | via proxy | real | |
| Legit client mods | no | `tester-modded` | main | |
| Repeatable, in CI | yes | no (replayed in CI) | no (replayed in CI) | yes |

Module 4 is the scripted, mouse-driven scenario agent from `vanilla-test-suite-plan.md`. Build it only if the
corpus shows gaps the three sources leave, most likely automated combat with aim.

## 7. Repository layout

```
src/main/java/me/raph/anticheat/
  capture/      Flight Recorder: recorder, sessions and consent dialog, keep rule, rolling buffers, keyframes,
                trace writer, redaction, vouch
  api/          AntiCheatApi service (recorded, kept trace, notes, labels, exemptions, Grim offset), OutcomeEvent
                and WitnessEvent
  (Clock and ServerView seams where 2.6 lists them)
src/test/java/me/raph/anticheat/replay/
                ReplayHarness, VanillaCorpusTest, replay and compare tasks
src/test/resources/corpus/
                promoted traces by label (Git LFS once large)
e2e/            separate Gradle build, so the plugin build never configures Fabric Loom
  stage/        test-only Paper plugin: map generator, zones, checklists, /pg, session reports; in line mode the
                Line builder, sequencer, verdicts, results and server lag
  line/         the Line as data: styles, segment catalog, layout, the agent's driver, verdicts
  agent/        Fabric client mod: keys and clicks, segment programs, canary path
  build.gradle.kts
                the launcher: the line task runs server, agents (-Pline.clients) and proxy, then lineFidelity
  proxy/        latency proxy, also usable alone by testers
  world/        structure templates (.nbt), zone and Line layouts, catalog.yml
```

## 8. Phases

Ordered so the Proving Ground is playable early, and every recording made from then on stays useful.

| Phase | Content | Done when | Size |
|---|---|---|---|
| 0. Spikes | raw packet decoding offline with PacketEvents (2.5); trace size and memory for walking, flying and chunk-heavy play; the agent pressing keys and clicks in a 26.3 client, unfocused | each open point has an answer written down | S |
| 1. Recorder, session mode (built) | `ServerView` and clock seams (2.6), trace format v1, hooks (2.2), session mode with the consent dialog and bot allowlist, keep-only-on-flag with temporary files, trimming, crash recovery and `sessions.log` (2.9, 2.10), `/ac sessions`, `/ac traces`, redaction, `traceDump`, `traceReport` (no replay yet) | a session with a flag gives a trace and a page with every flag and the packets before it; a clean session leaves only its summary line | M |
| 2. Proving Ground v1 (built) | `AntiCheatApi` and `OutcomeEvent`, Grim witness, stage plugin, map generator from code, first zones (surfaces, ice, parkour, water, drops, launch pad, arena without the PvP pit, build yard), checklists with runs and styles, zone and station notes in the trace report, bookmarks, `/pg`, session JSON | you can play a full session on the test map and get a false positive report | M |
| 3. Replay Lab (built) | replay `ServerView` serving recorded answers, strict and lenient, `ReplayHarness`, fidelity test, `VanillaCorpusTest`, `replay`, `replayCompare`, corpus promotion, canary traces | traces from phase 2 replay with the exact live outcome; `./gradlew test` runs the corpus | M |
| 4. The Line (built) | agent, Line layout with the first 30 segments, passes, stage sequencer, launcher, verdicts, Grim and vanilla validity oracles, self-replay fidelity check | `./gradlew -p e2e line` runs unattended and writes verdicts | M |
| 5. Vouch (built) | rolling buffers, keyframes, watch, vouch, GUI buttons, `[FP]` alert button, auto-punish saves, caps, retention, trust labels and automatic rejection | a vouch over a window with a flag produces a trace that replays (after warm-up) with the live outcome; a vouch over a clean window saves nothing | L |
| 6. Conditions and CI (built, but FPS) | proxy profiles, client FPS and freezes, server lag, matrix, all Line segments and remaining zones; CI: a manual workflow with the corpus, a Line smoke and the Line matrix, tested locally with act | the matrix runs and uploads its report | M |
| 7. Optional | module 4, older clients through ViaVersion, more zones | as needed | L |

## 9. Risks

| Risk | Mitigation |
|---|---|
| A Bukkit read the seams missed makes replays differ from live | the fidelity rule (3.2), checked on every Line run |
| PacketEvents cannot decode stored bytes offline | confirmed in phase 0: traces store decoded records (2.5) |
| Rolling buffers cost too much memory in production | measured in phase 0 and 1; off by default; watch mode per player; caps |
| Keyframes are complex | needed only for rolling buffers (phase 5); sessions from join need none |
| A cheater gets vouched | trust labels, automatic rejection, review before promotion (5.3) |
| Passwords or private messages end up in traces | redaction at record time, op-only, local storage, pseudonymised export (2.7) |
| Testers skip parts of the map | zone checklists with automatic ticks and coverage in `/pg summary` |
| The corpus grows too large for git | curation, compression, Git LFS or a separate repository |
| A Minecraft update changes the protocol | protocol version in every trace; The Line re-records itself; old human traces decoded where PacketEvents allows |
| Line segments pass because the action never happened | evidence per segment; missing evidence is `INVALID` |
| No archive of clean play to test a new check against | fresh Line runs and short test map sessions on demand; `sessions.log` keeps the record of clean coverage; near misses are kept, so the closest calls stay available |
| A player confirms vanilla but cheats | their flags are kept and reviewed like any other, the review tells a cheat from a false positive, and the attestation is stored |
| A crash leaves half-written sessions | `.part` files are resolved on startup (2.9) |

## 10. Decisions needed

1. **Background buffer in production**: off by default with per-player watch (what is built: `background-seconds`
   is 0), or a short buffer for everyone? Measure memory on a real server before turning it on.
2. **Corpus storage**: in this repository with Git LFS, or a separate repository?

Decided: experimental checks count like any other (their flags keep recordings and fail runs); near misses keep
recordings; players who decline the dialog join unrecorded; non-vanilla brands are recorded as `tester-modded`; CI
runs on GitHub-hosted Linux with Xvfb, manual only, tested locally with act before it ever runs on GitHub.
