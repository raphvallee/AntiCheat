# AntiCheat

A modular anticheat framework for Paper 26.3 (Java 25), built so that writing a check is the only thing left to do.
The framework captures every packet in both directions, keeps a latency compensated copy of what each client sees,
and hands checks plain update records. It ships a few conservative reference checks (`SpeedA`, `FlyA`,
`ReachA`, `BadPacketsA`, `BadPacketsB`, `SprintA`, `TimerA`) to show each kind of handler.

What the framework gives every check, with no listener to write:

- **Every packet**, client and server, as typed records in network order (`ClientPacketHandler`,
  `ServerPacketHandler`), plus derived updates: moves, rotations with a mouse sensitivity estimate, attacks,
  client ticks, applied velocity, transaction answers.
- **Latency compensation** with transactions (ping / pong): a transaction after every tick and after every packet
  that changes what the client may do. `Compensated<T>` values tell what the client has for sure, what it may
  have, and what is on its way; `latency().afterConfirmed(...)` runs code once the client received something.
- **The client view**: the player as their client sees them (game mode, abilities, health, effects, attributes,
  vehicle, input, sprint, sneak, item use), every entity with compensated positions and interpolated hitboxes,
  every block (a copy of the chunks sent), the inventory (held slot, open window, content).
- **Setbacks**, a **packet limiter** (crash protection) and a **transaction timeout**.
- Central exemptions, per check VL and buffers, alerts, punishments, logs and a live `/ac debug`.

There is no movement simulation (prediction engine) on purpose: checks reason on the packets and the client view.
With [Grim](https://github.com/GrimAnticheat/Grim) installed, the plugin runs alongside it and an optional bridge passes
Grim's movement simulation to checks (see [Grim](#grim-optional)).

See [docs/writing-checks.md](docs/writing-checks.md) to write a check, and [ARCHITECTURE.md](ARCHITECTURE.md) for
the design rules every contribution must follow.

## Build

```sh
./gradlew build
```

The plugin jar is written to `build/libs/AntiCheat-<version>.jar`. The build also runs the unit tests (JUnit 5) in
`src/test`.

Requirements: nothing to install. Gradle downloads a Java 25 toolchain if none is found.

Ignore the `-plain` jar next to it, it is not for servers. The plugin jar bundles
[PacketEvents](https://github.com/retrooper/packetevents) 2.14.0, relocated, so a server installs nothing else and
the PacketEvents version other plugins use never matters. GrimAC is optional (see [Grim](#grim-optional)).

## Run a test server

```sh
./gradlew runServer
```

This downloads Paper 26.3, starts it in `run/` with the plugin installed and the EULA accepted.
Join on `localhost:25565`, then `op` yourself from the console.

Useful in game:

| Command                              | What it does                                                       |
|--------------------------------------|--------------------------------------------------------------------|
| `/ac`                                | Clickable help                                                     |
| `/ac gui`                            | Control panel menu: checks, players, settings, personal toggles    |
| `/ac checks`                         | Open the menu straight on the check list, click a check to toggle  |
| `/ac alerts`                         | Toggle your own alerts (on by default with `anticheat.alerts`)     |
| `/ac bypass`                         | Toggle never being punished (you still flag, alert and get logged) |
| `/ac info <player>`                  | Show VL, buffer and state of every check for that player           |
| `/ac debug <player>`                 | Clickable menu of that player's checks, click one to toggle it     |
| `/ac debug <player> <checkId>`       | Toggle streaming that check's per-move values and flags to you     |
| `/ac debug <player> <category\|all>` | Start every check in that category (or all), again to stop them    |
| `/ac debug <player> off`             | Stop debugging that player                                         |
| `/ac debug`                          | List who you are debugging, with stop buttons                      |
| `/ac debug stop-all`                 | Stop all your debug streams                                        |
| `/ac status`                         | State of the Grim integration (active, limited, off) and why       |
| `/ac reload`                         | Re-read `config.yml` and update enabled flags without rejoining    |

`/ac` is a Brigadier command: tab shows every check with its description, `<player>` accepts selectors
such as `@s`, and a wrong check name gets a clear error. You can watch several checks at once,
and several staff members can debug the same player independently. While you have at least one debug stream
open you are not punished (you still flag, alert and get logged), so you can test cheats on yourself with `@s`.
A threshold you cross meanwhile runs on your next flag after you stop, if your VL is still above it.
Debugging needs `anticheat.debug`, and losing it closes your sessions within a second. Only players and the
console can debug.

### The menu

`/ac gui` opens a chest menu, `/ac checks` opens it on the check list.

- **Checks**: one dye per check, lime when enabled, gray when disabled. Click to turn it on or off for every player.
  The tabs on top filter by category; right-click a tab to turn its whole category on or off. The hover shows the
  description, punishments, and how many online players have VL in it right now.
- **Players**: everyone tracked, highest total VL first. Click a head to see each check's VL (also the stack
  size), buffer and state, teleport to the player, or click a check to stream its debug values to your chat.
- **Settings**: setbacks, the violation log, alert cooldown, VL decay, packet limit and transaction timeout.
  Left-click adds, right-click removes, shift for ten times the step.
- Your alerts, your bypass and a config reload, from the main page.

Everything changed in the menu is written to `config.yml` (comments are kept), applied to online players at once,
and logged to the console with who changed it. Open menus refresh every second and after any change, so several
staff members see the same state. A broken `config.yml` blocks edits from the menu until it is fixed.

`/ac reload` keeps the previous config when `config.yml` has a YAML error, and lists problems such as unknown
check ids or values of the wrong type.

To see a check fire without a cheat client, cheat with vanilla tools the checks do not account for, for example
`/attribute @s minecraft:movement_speed base set 0.3` for `SpeedA` (the check uses vanilla base speed plus the
Speed effect, not the attribute). `FlyA` and `ReachA` need a modified client, or `/ac debug` to watch the
values they compute while you play normally.

Violations are appended to `run/plugins/AntiCheat/violations.log`, rotated to `violations.log.1` to `.3` every 10 MB.

A player's VL is kept when they leave and restored when they rejoin (minus the decay they would have had
online), so relogging does not reset it. It is not kept across a server restart.

## Permissions

| Permission          | Default | Meaning                                                 |
|---------------------|---------|---------------------------------------------------------|
| `anticheat.command` | op      | Use `/ac`                                               |
| `anticheat.debug`   | op      | Use `/ac debug` (not punished while a session is open)  |
| `anticheat.alerts`  | op      | Receive alerts                                          |
| `anticheat.bypass`  | op      | Use `/ac bypass`; the permission alone bypasses nothing |

## Configuration

`plugins/AntiCheat/config.yml` is generated on first start with comments. Per check:

```yaml
checks:
  SpeedA:
    enabled: true
    punishments:
      10: "kick %player% Unfair advantage"   # runs once each time the VL goes past 10
```

A check without a section is enabled and never punishes. Check ids are not case sensitive, and thresholds must be
1 or more.

The `framework:` section configures what sits under the checks:

```yaml
framework:
  client-world: true          # copy the chunks sent to each player (blocks as the client sees them)
  setbacks: true              # let checks teleport cheaters back
  packet-limit:
    max-per-second: 1000      # drop extra packets and kick, 0 disables
  transaction-timeout:
    seconds: 60               # kick clients that stop answering transactions, 0 disables
```

## Grim (optional)

The plugin works in parallel with [Grim](https://github.com/GrimAnticheat/Grim): Grim keeps all its checks, flags
and setbacks, and this plugin adds checks Grim does not have. With the supported GrimAC release installed (soft
dependency), the plugin also reads Grim's movement simulation of every move (actual and predicted movement,
velocity, what the movement was made of, on ground and pose state) and hands it to `PredictionHandler` checks.

- Supported: GrimAC **2.3.74**, the official build from Modrinth (version and SHA-512 are checked). Any other
  build, including Grim's dev builds, leaves the bridge off with a console warning: the rest of the plugin runs as
  usual, `PredictionHandler` checks receive nothing.
- The bridge never cancels or changes anything of Grim's.
- **Do not `/reload` with Grim installed: restart instead.** Grim does not survive a reload: it stops checking the
  players who were online, and with ViaVersion installed it stops checking anyone. After a reload the plugin says
  so loudly (a console banner, a chat warning to staff with `anticheat.alerts`, `/ac status`) and limits or turns
  off the bridge until the server restarts.

```yaml
framework:
  grim:
    enabled: true   # read Grim's movement simulation for PredictionHandler checks
```

To try it, `./gradlew runServer -PwithGrim` adds the supported GrimAC, ViaVersion and ViaBackwards to the dev
server.

The framework's transactions use ping ids below -32768, out of the range Grim uses (0 to -32767), so both
plugins can run their own transactions side by side.

## How to add a new check

1. Create one class under `check/impl/<category>/`, annotated with `@CheckInfo`, extending `Check` and
   implementing one or more handler interfaces from `check/handler` (`ClientPacketHandler`,
   `ServerPacketHandler`, `MovementHandler`, `RotationHandler`, `CombatHandler`, `ClientTickHandler`,
   `VelocityHandler`, `TransactionHandler`, `TickHandler`, `PredictionHandler`).
2. Add one line to `CheckRegistry.defaults()`.
3. Optionally add a section to `config.yml` (punishments).

Nothing else changes: no listener, no registration, no map of players. Every player gets their own instance,
so plain fields are per-player state.

Complete example, a check that flags players who jump higher than vanilla allows:

```java
package me.raph.anticheat.check.impl.movement;

import java.util.Locale;

import me.raph.anticheat.check.Check;
import me.raph.anticheat.check.CheckCategory;
import me.raph.anticheat.check.CheckInfo;
import me.raph.anticheat.check.handler.MovementHandler;
import me.raph.anticheat.data.PlayerData;
import me.raph.anticheat.update.MoveUpdate;

@CheckInfo(name = "Jump", type = "A", category = CheckCategory.MOVEMENT,
        description = "Jumps higher than vanilla", experimental = true)
public final class JumpA extends Check implements MovementHandler {

    /** Vanilla jump velocity, plus 0.1 per Jump Boost level. */
    private static final double JUMP_VELOCITY = 0.42;

    public JumpA(PlayerData data) {
        super(data);
    }

    @Override
    public void handleMove(MoveUpdate update) {
        // Only the move that leaves the ground, and never while exempt (teleport, velocity, flight...).
        if (isExempt() || !update.lastOnGround() || update.onGround() || update.deltaY() <= 0) {
            return;
        }
        double limit = JUMP_VELOCITY + 0.1 * update.environment().jumpBoostLevel() + 0.01;
        if (isDebugging()) {
            debug(String.format(Locale.ROOT, "dy=%.4f limit=%.4f", update.deltaY(), limit));
        }

        if (update.deltaY() > limit && update.environment().ticksSinceStep() > 10) {
            if (increaseBuffer(1.0)) {
                flag(String.format(Locale.ROOT, "dy=%.3f limit=%.3f", update.deltaY(), limit));
            }
        } else {
            decreaseBuffer(0.25);
        }
    }
}
```

Then in `CheckRegistry`:

```java
return new CheckRegistry(List.of(
                                 SpeedA::new,
                         FlyA::new,
                         ReachA::new,
                         JumpA::new
));
```

Its id is `JumpA` (name + type): that is the `config.yml` key and the name used by `/ac debug`.

Tips:

- Need data that is not in the update record? Add a field to `MoveUpdate` / `AttackUpdate` and fill it in the
  tracker or listener. Never read Bukkit state from a check.
- Call `isExempt()` first so the buffer does not fill while the player is exempt.
- Use the buffer for anything noisy. Prefer missing a cheater over flagging a legit player.
- `flag()` only reports. Kicking and banning are configured as punishments.

## License

[GPL-3.0](LICENSE). The plugin bundles PacketEvents (GPL-3.0) and builds on GrimAC (GPL-3.0), so anyone you give the
jar to is entitled to its source under the same license.
