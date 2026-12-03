# Writing checks

A check is one class. The framework already listens to every packet, keeps the latency compensated client view
and dispatches everything in network order: a check only decides and calls `flag`.

## The skeleton

```java
@CheckInfo(name = "Example", type = "A", category = CheckCategory.PACKET,
        description = "One line shown in /ac and alerts", maxBuffer = 3.0, experimental = true)
public final class ExampleA extends Check implements ClientPacketHandler {

    public ExampleA(PlayerData data) {
        super(data);
    }

    @Override
    public void handleClientPacket(ClientPacket packet, long receivedNanos) {
        // decide, then flag("values that explain why")
    }
}
```

Then one line in `CheckRegistry.defaults()`: `entry(ExampleA.class, ExampleA::new)`.

- One instance per player: plain fields are per player state.
- `flag(debug)` adds VL and goes through alerts, punishments and logs. Ignored while the player is exempt.
- `increaseBuffer` / `decreaseBuffer`: flag only after several suspicious events.
- `setback(reason)`: teleport the player back to their last legit position after this packet.
- `isDebugging()` / `debug(line)`: live values for `/ac debug <player> <check>`.
- `experimental = true`: alerts only, never punishes. Start every new check like this.

## Pick the handler

| Interface             | Called                                                         | Typical checks                          |
|-----------------------|----------------------------------------------------------------|-----------------------------------------|
| `ClientPacketHandler` | every packet the client sends, before the client view applies it | bad packets, packet order, crash, inventory, interaction |
| `ServerPacketHandler` | every packet the server sends, when it leaves                  | "did the client obey" checks            |
| `MovementHandler`     | every move with a position (`MoveUpdate`)                      | speed, fly, step, ground spoof          |
| `RotationHandler`     | every rotation (`RotationUpdate`, with sensitivity estimate)   | aim, snap, GCD                          |
| `CombatHandler`       | every attack (`AttackUpdate`, with the compensated target box) | reach, hitbox, multi aura, click speed  |
| `ClientTickHandler`   | every client tick end (`ClientTickUpdate`)                     | timer, "did not send X this tick"       |
| `VelocityHandler`     | when the client certainly applied knockback                    | anti knockback                          |
| `TransactionHandler`  | every transaction answer                                       | ping spoof, blink                       |
| `TickHandler`         | every server tick                                              | timeouts, decaying state                |
| `PredictionHandler`   | every movement packet simulated by Grim (`PredictionUpdate`), only with the Grim bridge | checks on Grim's simulation |

A check may implement several. With `ClientPacketHandler`, pick packets with pattern matching:

```java
switch (packet) {
    case ClientPacket.Dig dig when dig.action() == ClientPacket.DigAction.START -> ...
    case ClientPacket.PlaceBlock place -> ...
    case ClientPacket.ClickWindow click -> ...
    default -> { }
}
```

Every other packet still arrives, as `ClientPacket.Other(typeName)`, so a check can count them.

## Read what the client sees

`self()`, `entities()`, `world()`, `inventory()` and `latency()` are shortcuts on `Check`.

```java
self().gameMode().confirmed()                      // GameMode the client has for sure
self().abilities().anyMatch(a -> a.mayFly())       // may the client fly right now?
self().health().allMatch(h -> !h.canSprint())      // every food value the client may have forbids sprinting
self().maxPossibleEffectLevel(PotionEffectType.SPEED)
self().attribute(Attribute.ENTITY_INTERACTION_RANGE).possible()
self().isSprinting(), self().isSneaking(), self().input(), self().usingItem()
self().position(), self().yaw(), self().clientOnGround()

entities().get(entityId)                           // TrackedEntity or null (unknown to the client)
entities().possibleBox(tracked)                    // every place the client may show the hitbox

world().type(x, y, z)                              // Material the client has for sure
world().possibleBlockData(x, y, z)                 // around a block change still in flight

inventory().heldSlot().confirmed(), inventory().itemInHand(EquipmentSlot.HAND), inventory().isContainerOpen()
```

**The rule:** server driven values are `Compensated`. Right after a change the client may still have the old value.
To never false flag, flag only when every possible value forbids the action (`allMatch`), or allow when any
possible value allows it (`anyMatch`).

Client driven values (input, sprinting, rotation, held slot) are exact: the client is the source.

In `ClientPacketHandler`, the client view still holds the state from *before* the packet. That is what you
validate against: a start sprinting action while `self().isSprinting()` is already true is a duplicate.

## Your own compensated state

When the framework does not track something you need, compensate it yourself from a `ServerPacketHandler`:

```java
@Override
public void handleServerPacket(ServerPacket packet, long sentNanos) {
    if (packet instanceof ServerPacket.OpenWindow) {
        latency().afterConfirmed(() -> windowOpenedAt = self().clientTicks());
    }
}
```

or keep a value:

```java
private final Compensated<Boolean> frozen = latency().compensated(false);
// in handleServerPacket: frozen.set(true);
// later: if (frozen.allMatch(f -> f)) ...
```

`afterConfirmed` runs once the client certainly processed everything sent so far, `whenPossiblyReceived` once it
may have. Tasks run while the confirming pong is processed, so the next packet already sees their effect.

## Recipes

**Protocol check** (no state): see `BadPacketsA`. A vanilla client never sends it: category `PACKET`, flag at once.

**Compensated state check**: see `SprintA`. Food and abilities come from the server; `allMatch` keeps it free of
false flags while an update is in flight.

**Entity check**: see `ReachA`. `update.clientTargetBox()` (or `entities().possibleBox`) already covers latency and
interpolation; measure from `self().position()` at every `self().possibleEyeHeights()`.

**Timing check**: see `TimerA`. `ClientTickUpdate.deltaNanos()` is measured on arrival; keep a balance with a floor
so lag spikes do not flag.

**Transaction check**: see `BadPacketsB`. A vanilla client answers every transaction in order.

**Check on Grim's simulation** (needs the supported GrimAC): implement `PredictionHandler`. Each
`PredictionUpdate` is one move as Grim simulated it, see [With Grim installed](#with-grim-installed).

**Anti knockback**: implement `VelocityHandler` and `MovementHandler`. When `handleVelocity` runs, the client
applied the velocity: its next moves must show it (`update.velocity()` against `MoveUpdate` deltas).

## With Grim installed

The framework has no prediction engine. With the supported GrimAC release installed, the optional bridge
(`integration/grim`) passes Grim's simulation of every movement packet to `PredictionHandler` checks.

- Build what Grim does not catch. Grim keeps flagging and setting back by itself; never re-flag what its own
  checks (Simulation, GroundSpoof, NoFall, AntiKB...) already catch.
- `data().hasPrediction()` is `true` while the bridge runs and `framework.grim.enabled` is on. A check that can work
  either way picks its logic with it; a `PredictionHandler` check simply receives nothing without the supported
  Grim.
- `PredictionUpdate` gives the move's ends (`from`, `to`), the `actual` and `predicted` movement, the `velocity`
  carried into the next tick, `motion` (every `MotionType` step the prediction went through: read effects like
  `JUMP` or `KNOCKBACK`, not the pipeline steps present on most moves), on ground, pose and fluid state, and
  `vehicle` (a vehicle move: positions and movement are the vehicle's, and no `MoveUpdate` matches it).
- It usually arrives just **before** the `MoveUpdate` of the same packet, but not always (after a teleport it can
  come after): match them by `update.to()`, never by order.
- Around Grim's own setbacks one move can come several times, with an `offset` of 0 while the setback is pending.
- `setback` is fine for what your check catches. Grim may set back too, for its own reasons.

Never import anything from Grim outside `integration/grim`: only `GrimInternals` touches Grim's internals, and only
for the supported build.

## Do not

- Read the live server state (`data().player().getX()`, `player.isFlying()`) to judge the client: use the client view.
- Register listeners, keep `Map<UUID, ...>`, kick, teleport or message players from a check.
- Build debug strings without `isDebugging()`.
