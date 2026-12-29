# Networked!: design

NeoForge 21.1.268, Minecraft 1.21.1, Java 21, Mojang names. Two general
mechanisms cover every action. Mining and item pickup have their own code on top, because more can be done for them.

## The problem

Player actions wait for the server's tick loop. At 5 TPS a tick is 200 ms, so mining takes four times as long and
picking up an item waits for the next tick. When two players want the same item, neither knows who got it until then.

## Principles

1. The server has the final say. Clients only show results early.
2. Player actions are timed by the clock, using the moment the packet *arrived*, not by ticks.
3. Contested things are decided by the server on the network thread, before the tick loop. Clients never ask each other.
4. Every prediction can be undone, and every prediction ends: by an answer or by a timeout.
5. Anything Networked does not recognise behaves as in vanilla. Players without the client jar can still join.

## Modules

| Module | Jar | Package | Contents |
|---|---|---|---|
| `common` | bundled in both | `dev.networked.common` | Payloads, `ServerHooks`, `ClientHooks` |
| `server` | `networked-server` | `dev.networked.server` | Player lane, player ticks, clock, mining, claims, lag simulator |
| `client` | `networked-client` | `dev.networked.client` | Prediction display and undo |
| `selftest` | never released | `dev.networked.selftest` | Tests that need a running game |

Packages must not be split across modules: NeoForge crashes if two loaded mods share a package.

## The general part

Two causes make every action slow on a slow server. Each has one fix, which does not need to know the action.

### Player lane: packets wait for the end of the tick

- `ConnectionMixin` notes which packet a network thread is handling. Whatever that thread queues for the server thread
  becomes a `LaneTask`. This includes the payloads of other mods, because they are queued the same way.
- A `LaneTask` waits in vanilla's queue and in the lane. The lane runs it at the next *safe point*: between two entities or
  two block entities, at most every 2 ms. If no safe point comes, vanilla runs it as usual.
- One player's packets always stay in order. Commands, respawning and other packets that can change the whole world wait
  for the end of the tick, and so does everything their sender does after them.
- `Results` then sends what changed at once: blocks, the block acknowledgement (in that order), the open menu, and
  entities within 8 blocks. Vanilla sends these with the next tick.
- One safe point spends at most 10 ms on packets, so that a client that floods the server cannot keep a tick from ending.
  Each player gets 100 instant results a second after a first 200. What goes beyond is sent with the next tick.
- There are no safe points while a level handles its block ticks, because pistons behave differently then.

### Player ticks: a player's time is counted in ticks

- `PlayerTicks` gives players the ticks they are missing, so that they get 20 a second while the world gets fewer. Eating,
  bows, attack strength, item cooldowns, effects and the player timers of other mods all count these ticks.
- `TickDebt` keeps count. A freeze is caught up for at most four ticks.
- `TickBudget` gives extra ticks at most 15% of the time. Players who did something in the last 5 s come first. A pause of
  the whole program during a tick hardly counts, or one of them would stop everybody's timers for seconds.
- When time runs out, another player comes first at each safe point, so that all get their share.
- Time that a singleplayer game spends paused is not owed.
- If an extra tick fails, that player is disconnected, as vanilla does. Otherwise one player could stop the server.
- Mobs can be hurt again after half a second of real time (`LivingEntityMixin`). Otherwise most hits would do nothing.
- The world itself stays slow: mobs, furnaces, crops and redstone. Players are therefore faster than mobs under lag.

### Cheaper movement

After every movement packet, vanilla compares the player with every entity in the world. Clients send 20 packets a second
however slow the server is, so a slow server does this many times per tick: 40% of its time with 12 players and 4,000
entities. `Sight` does it once per tick, and at once when the player enters another section. This gives back about as much
time as the rest of Networked needs.

`Cost` measures the work that only exists because of Networked, for `/networked status`.

### Mods that do world work in player ticks

Waves looks for a shore near each player at certain world times, and the server waits for it, for up to 275 ms. World time
stands still during extra player ticks, so `WavesEventHandlerMixin` skips the search there.

### Moving ships (Sable, Create Aeronautics)

Sable moves all ships once, at the start of a level's tick, and every player tick then moves its player along by the same
step. With extra player ticks that step was repeated, and players slid off. `ShipMixin` counts the moves of a ship, and:

- `ShipPassengerMixin` moves a player along once per move. A position the client sent after the move already contains it
  (`ShipPassengerPacketMixin`).
- `Results` does not send positions of entities on moving ships early, because they would jump by one step.
- `ItemClaims` allows the ship's last step on top of the normal reach.
- The blocks of a ship are stored elsewhere, and Sable reports their changes to the chunk directly. So Networked listens in
  `ChunkHolder.blockChanged`, not in `ServerChunkCache`. Otherwise the acknowledgement went out before the block.

### Mods that shorten timers

TT20 also compensates for low TPS, by making timers shorter. Together with the extra ticks, players would eat, shoot and
mine up to four times too fast. `PlayerTime` marks the code that runs for a player, and in there `Tt20CalculatorMixin` tells
TT20 that the TPS is fine. If a future version of TT20 has no such place, `Tt20` turns Networked's own timers off instead.

### What it cannot do

- **Interrupt one long piece of work.** If a single entity or mod blocks the server for 200 ms, actions wait for it. Only
  the timers, mining and item claims still help then.
- **Hide the ping in general.** The client only knows the result of an action if it has the rules for it. Vanilla already
  predicts movement, placing blocks and moving items in menus, and Networked adds mining and pickups. For anything else, such as
  a machine of another mod, the client has to ask the server.
- **Mods that replace the entity loops** can remove safe points. Actions then wait longer, up to vanilla's timing.

## Mining

1. The server notes when each dig packet *arrived*, on the network thread. `ServerClock` turns the time between start
   and stop into the ticks a healthy server would have counted, and respects `/tick rate` and `/tick freeze`.
2. If enough time has passed, the block breaks at once: `ACCEPTED`. If the stop came a little early, the dig waits in the
   player's `DigQueue` and the client keeps the block hidden: `PENDING`. Otherwise `REJECTED`, and the block returns.
3. Digs of one player never overlap: the next one starts counting when the one before it is finished. Every dig costs at
   least one tick, which also limits the queue's length.
4. A waiting dig remembers its tool and finishes with it, so the drops, the wear and the speed always belong together. If
   the tool left its slot, the dig is rejected. It also remembers where the player looked and whether the key of FTB
   Ultimine was held (`Stance`), because Ultimine looks at both when the block breaks.
5. Another mod may break the block itself and cancel the normal way, as Ultimine does. The answer therefore depends on
   whether the block is still there. If another mod throws an error in a waiting dig, it is logged and the server goes on.
6. The client's `ActionLedger` keeps each unconfirmed break for at most 10 s.

## Item claims

1. The client touches an item and sends `ClaimItem(claimId, entityId)`.
2. The server handles it on the **network thread**. `ClaimTable.claim` checks a copy of the world published each tick.
   The first valid claim wins, and `GRANTED`, `DENIED` or `TOO_EARLY` is sent at once.
3. Still on the network thread, a grant queues a *commit* with `server.execute(...)`. Packets use the same first-in,
   first-out queue, so the commit runs after movement the player sent before the claim, and before anything the player
   does with the item afterwards.
4. The commit (server thread) checks the real world strictly, hands the item over through vanilla's
   `ItemEntity.playerTouch` so that other mods' events still fire, sends the inventory update, then sends `COMMITTED`
   or `REVOKED`, and always releases the claim.
   The claimant may have got only part of a stack. That is `COMMITTED` too, and the rest stays on the ground.
5. After a `REVOKED`, that player cannot claim the item again for 400 ms. Otherwise a player with a full inventory could
   keep it from everybody else.
6. If the server does not decide claims, it answers `DISABLED`, and the client leaves pickups to vanilla until it rejoins,
   respawns, or changes dimension.
7. While an item is claimed, nothing else may take it: other players, hoppers or merging.
8. If the claimant already got the item through vanilla's own pickup, the answer is `COMMITTED`, not `DENIED`.

`ItemEntity.pickupDelay` counts down in ticks, so the published `pickableAtNanos` must convert it to real time once and
keep that value, instead of recomputing it from a slow countdown.

`GRANTED` is a reservation: it takes one ping. The item can really be used after the commit, which waits for the server
thread. Among honest players the claim that *arrives* first wins, so a low ping is still an advantage, as in vanilla.

### Client rules

- Predicted items are an **overlay**: a record of "added N to inventory slot S". A server update to slot S clears that
  slot's record, because the server's contents replace it.
- On *any* final status or timeout, whatever is left of the overlay is removed. If the server really gave the item, its
  slot update already replaced the overlay, so this is safe. If the server chose another slot, this removes the ghost.
- **Uncontested** (no other player within 8 blocks of the item, and the item has been visible for 40+ ticks, longer than
  any normal pickup delay): add to the inventory immediately.
- **Contested or too new**: claim, but only add to the inventory on `GRANTED`.
- Hide the item entity while predicted or granted, and show it again on `DENIED`, `TOO_EARLY` or `REVOKED`.
- Do not claim if the server lacks the channel, the player is a spectator, or the inventory cannot take any of it.
- One claim per entity at a time. Back off after a denial so the client does not send a claim every tick.

## Changing the protocol

Never raise `PROTOCOL_VERSION`: the payloads are optional, but two different versions refuse to connect. Add a new payload
id instead. Do not add values to `Verdict` or `ClaimStatus` after the first release, because older clients cannot read them.

## Lag simulator

`LagSimulator.setTickLag(ms)` makes every tick at least that slow (200 ms is 5 TPS). `setPing` delays packets both ways,
in order, ahead of the handlers, so network-thread code sees realistic arrival times.
