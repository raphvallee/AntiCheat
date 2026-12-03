# Packet handling: research and recommendation

Research date: 2026-11-29. Target: Paper 26.3, Java 25, this anticheat.

Status: implemented with PacketEvents 2.14.0. See "Packet pipeline" in `ARCHITECTURE.md`. Update: PacketEvents is
now bundled and relocated instead of a plugin dependency, so the plugin never depends on the version a server has
installed (decided 2026-12-02).

## TL;DR

- **Recommended for this project: PacketEvents 2.x** (2.14.0 supports 26.3), declared as a plugin dependency.
  It is what most modern anticheats (including Grim) use, it has typed wrappers for every packet, and it
  updates quickly after Minecraft releases.
- **Keep Bukkit events for what they do well** (teleports, world changes, game mode, damage, deaths).
  A hybrid model is normal, not a compromise.
- **Do not start on ProtocolLib.** Its latest stable release (5.4.0) stops at 1.21.8. 26.x support exists only in
  dev builds, with open bug reports on 26.1.2.
- **Raw NMS / Netty injection is viable** since 26.1 (the server jar is no longer obfuscated), but you then own a
  version adapter forever. Only worth it if you want zero dependencies and accept a breakage per Minecraft update.

## Why packets at all

The current pipeline uses `PlayerMoveEvent` and `PrePlayerAttackEntityEvent`. That is enough for simple checks,
but Bukkit events have hard limits for an anticheat:

| Limit of Bukkit events                                                             | Effect on checks                                                                    |
|------------------------------------------------------------------------------------|-------------------------------------------------------------------------------------|
| `PlayerMoveEvent` is filtered: very small moves and small rotations do not fire it | Timer, rotation (aim) and "flying packet without position" checks are impossible    |
| The client `onGround` flag is not exposed                                          | Ground spoof / NoFall checks need guesswork                                         |
| Fired after the server already applied the move                                    | You can only react, not reject the packet                                           |
| No access to ping / pong (transaction) packets                                     | No reliable latency compensation; Reach and Velocity checks must use loose leniency |
| No raw view of malformed or out of order packets                                   | "BadPackets" style checks cannot exist                                              |
| Runs on the main thread                                                            | Every check costs tick time                                                         |

Packet level handling fixes all of these. The cost is that you now run on Netty threads and must model what the
client sees yourself (see "Rules if we go packet level").

## Options

### 1. Bukkit / Paper events only (current state)

Paper has no general packet API. The `io.papermc.paper.event.packet` package only has a few specific events (chunk
load / unload, unchecked sign change), not a packet listener.

Pros

- Zero dependencies, stable across versions, fully supported API.
- Simple threading: everything on the main thread.
- Events already reflect server state (world, teleports, vehicles), so false positives are easier to avoid.

Cons

- All limits in the table above.
- Cannot build prediction or latency compensated checks, which are the standard for serious anticheats today.

Adopt if: you only want basic movement / combat heuristics, or a small plugin with no extra jar.
Do not adopt if: you want timer, aim, BadPackets, accurate Reach or Velocity (anti knockback) checks.

### 2. PacketEvents (retrooper/packetevents)

Status: 2.12.0 added 26.1 (April 2026), 2.13.0 added 26.2 (June 2026), 2.14.0 added 26.3 (September 2026).
Supports 1.7.10 to 26.3 clients, and runs on Spigot/Paper, Velocity, BungeeCord, Fabric.

Pros

- Typed wrappers (`WrapperPlayClientPlayerFlying`, `WrapperPlayClientInteractEntity`, ...) instead of index based
  field access. Readable, refactor safe.
- Netty level injection: listeners run on the Netty thread, before the server processes the packet. Packets can be
  cancelled or modified.
- Designed for speed (lazy decoding, no reflection per packet). Built with anticheats as a primary use case.
- Handles multi protocol clients (ViaVersion setups) with one API.
- Very active, fast release cadence after Minecraft updates. Large user base, so bugs surface early.
- Proven: Grim and most modern anticheats are built on it.

Cons

- External dependency: either servers install the PacketEvents plugin, or you shade and relocate it (bigger jar,
  and two relocated copies on one server both inject into the pipeline).
- Update lag: after a new Minecraft version, you wait for a PacketEvents release (days to a few weeks).
- Its own abstraction: entity ids, item stacks and positions are PacketEvents types, not Bukkit types. You convert
  at the edge.
- Netty thread listeners: you must not call most Bukkit API from them.

Adopt if: you want packet level checks with the least maintenance. This is the default choice in 2026.
Do not adopt if: you need zero runtime dependencies or a single version, fully custom stack.

### 3. ProtocolLib (dmulloy2/ProtocolLib)

Status: latest stable 5.4.0 covers up to 1.21.8. 26.1 / 26.2 support only in dev builds (5.5.0-SNAPSHOT), with
reported `FieldAccessException` and constructor selection bugs on Paper 26.1.2.

Pros

- Long history, very widely installed, many tutorials.
- Works with NMS packet objects directly, so anything the server can send is reachable.

Cons

- No stable 26.x release at the time of writing.
- `StructureModifier` is index based (`getIntegers().read(0)`): fragile, unreadable, breaks silently when fields
  move.
- Reflection heavy and slower than PacketEvents. Async listener model is more complex.
- Mostly used for sending fake entities / visuals today, not for anticheats.

Adopt if: a server you target already depends on it and you only need light packet edits.
Do not adopt if: starting a new anticheat on 26.x. Avoid.

### 4. Direct NMS with Netty injection (no library)

Since 26.1 Mojang ships an unobfuscated server jar, Paper removed its plugin remapper, and reobfuscation is gone.
You can compile against the server with `paperweight-userdev` and use real Mojang names (`ServerboundMovePlayerPacket`,
`ServerboundInteractPacket`, `Connection`). You add a `ChannelDuplexHandler` to
each player's Netty pipeline, before the `packet_handler` handler.

Pros

- No third party dependency. You control every byte, every handler position, every allocation.
- Real Minecraft packet classes, so new packets are available on day one of a Paper build.
- Simpler than before 26.1: no Spigot mappings, no reobf step, one set of names.

Cons

- Not API: internals change every Minecraft version (often every minor). You maintain one adapter per version,
  or support only the latest.
- You must handle pipeline injection timing yourself: login and configuration phases, the compression handler
  being re-added, reconnects, `/reload`, other plugins (ViaVersion, PacketEvents) in the same pipeline.
- No multi protocol abstraction: ViaVersion clients are translated before you see them, which is usually fine,
  but you get no help.
- More code to write and test before the first check gets any value.

Paper also has an internal hook (`io.papermc.paper.network.ChannelInitializeListenerHolder`) used by some
libraries to add handlers when a channel is created. It is internal, not API, and was not verified for 26.x in
this research.

Adopt if: you support only the latest Paper version, want zero dependencies, and have time to own the
network layer.
Do not adopt if: you want to ship checks soon, or support several versions.

### 5. Reflection only injection (TinyProtocol style)

Same idea as option 4, but resolved by reflection at runtime instead of compiling against the server.

Pros

- No build time server dependency, one jar may survive small version changes.

Cons

- All the fragility of NMS, with no compile time safety, plus reflection cost.
- With unobfuscated 26.x there is little reason left for this: option 4 is strictly better.

Adopt if: never for a new project.

### 6. Newer or niche libraries (Slipstream, others)

Slipstream (ProtocolLib alternative for Paper 1.21+) released v1.0.0 and v2.0.0 in June 2026.

Pros: modern design, listener priorities.
Cons: very young, tiny user base, unknown long term maintenance.
Adopt if: you are experimenting. Not for a core dependency of an anticheat.

### 7. Proxy level (Velocity packet libraries)

Not suitable: the proxy has no world state (blocks, entities, server side positions), which every movement and
combat check needs. Only useful for connection level checks (client brand, bot filters).

## Comparison

|                            | Bukkit events    | PacketEvents     | ProtocolLib       | NMS + Netty       | Reflection injection |
|----------------------------|------------------|------------------|-------------------|-------------------|----------------------|
| 26.3 support today         | Yes              | Yes (2.14.0)     | Dev builds only   | Yes               | Yes, fragile         |
| Runtime dependency         | None             | Plugin or shaded | Plugin            | None              | None                 |
| Breaks on MC update        | Rarely           | Wait for release | Often, slow fixes | Every version     | Every version        |
| Type safety                | High             | High             | Low (indexes)     | High              | None                 |
| Performance                | Main thread cost | Very good        | Fair              | Best possible     | Fair                 |
| Cancel / modify packets    | No               | Yes              | Yes               | Yes               | Yes                  |
| Ping / pong transactions   | No               | Yes              | Yes               | Yes               | Yes                  |
| Effort to first check      | Lowest           | Low              | Medium            | High              | High                 |
| Used by serious anticheats | Old ones         | Most (Grim, ...) | Few new ones      | Some private ones | Rare                 |

## Recommendation by use case

| Use case                                                                          | Best fit                                  |
|-----------------------------------------------------------------------------------|-------------------------------------------|
| Basic heuristics, minimal plugin, no extra jars                                   | Bukkit events only                        |
| Serious anticheat, one or many versions, fast to build (this project)             | **PacketEvents + Bukkit events (hybrid)** |
| Zero dependency, latest Paper only, team can own the network layer                | NMS + Netty injection                     |
| Server that already runs ProtocolLib, light packet edits (visuals, fake entities) | ProtocolLib                               |
| Proxy wide connection filtering                                                   | Velocity side library                     |

### Why PacketEvents for this project

- `ARCHITECTURE.md` rule 3 already makes checks independent of Bukkit events. Only `listener/` and the trackers
  change; `MoveUpdate` and `AttackUpdate` stay, and new update records (flying, rotation, transaction) are added.
- It unlocks the checks that matter next: Timer, aim / rotation, BadPackets, transaction based Reach and Velocity.
- Lowest maintenance for a one person project. NMS stays an option later: if PacketEvents ever becomes a problem,
  only `listener/` would be swapped, thanks to the same rule.

Prefer the **plugin dependency** (`depend: [packetevents]`) over shading: no relocation conflicts with other
plugins, smaller jar, server owners update PacketEvents independently. Shade only if a zero install experience
matters more.

## Rules if we go packet level

These would become additions to `ARCHITECTURE.md`:

1. Packet listeners live only in `listener/`, like Bukkit listeners today.
2. Listeners run on the Netty thread of that player. All per player tracker and check state must be touched only
   from that thread (one player = one Netty thread, so no locks needed inside `PlayerData`).
3. No Bukkit world access from the Netty thread. World data checks need (blocks, entities) must come from a
   thread safe snapshot or a per player world cache fed by outgoing packets.
4. Use ping / pong (transaction) packets to know which server state the client has actually received, then
   judge each move against that state. This is how latency compensation works.
5. Side effects (alerts, kicks, commands) still go through `ViolationHandler` and `util/MainThread`, unchanged.
6. Bukkit events stay for teleports, world change, respawn, game mode and other server side state changes.

## Sources

- [PacketEvents 2.14.0 release](https://github.com/retrooper/packetevents/releases/tag/v2.14.0)
- [PacketEvents 2.14.0 on Modrinth](https://modrinth.com/plugin/packetevents/version/2.14.0+spigot)
- [PacketEvents blog](https://packetevents.com/blog/)
- [ProtocolLib dev builds](https://github.com/dmulloy2/ProtocolLib/actions/workflows/dev-build.yml)
- [ProtocolLib issue on Paper 26.1.2](https://github.com/dmulloy2/ProtocolLib/issues/3628)
- [QuickShop-Hikari report of ProtocolLib errors on 26.1.2](https://github.com/QuickShop-Community/QuickShop-Hikari/issues/2578)
- [Paper userdev docs (no reobf from 26.1)](https://docs.papermc.io/paper/dev/userdev/)
- [Grim README](https://raw.githubusercontent.com/GrimAnticheat/Grim/2.0/README.md)
- [Slipstream on Hangar](https://hangar.papermc.io/ClCody/Slipstream)
- [Paper 26.3 news](https://papermc.io/news/26-3)
