# Networked!: design

NeoForge 26.4.1.7-beta, Minecraft 26.4.1, Java 25, Mojang names. Two general
mechanisms cover every action. Mining and item pickup have their own code on top, because more can be done for them.

## The problem

Player actions wait for the server's tick loop. At 5 TPS a tick is 200 ms, so mining takes four times as long and
picking up an item waits for the next tick. Since Minecraft 26.1 the server handles packets only once, at the start of a
tick, so actions wait even on a server without lag, though only for up to 50 ms. When two players want the same item, neither knows who got it until then.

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
| `server` | `networked-server` | `dev.networked.server` | Player lane, player ticks, clock, mining, claims, mob paths, chunks ahead, lag simulator |
| `client` | `networked-client` | `dev.networked.client` | Prediction display and undo, smooth motion, field of view |
| `combined` | `networked` | none | Bundles the server and client jars, for sites that install one file per mod |
| `selftest` | never released | `dev.networked.selftest` | Tests that need a running game |

Packages must not be split across modules: NeoForge crashes if two loaded mods share a package.

## The general part

Two causes make every action slow on a slow server. Each has one fix, which does not need to know the action.

### Player lane: packets wait for the end of the tick

- `ConnectionMixin` notes which packet a network thread is handling. Whatever that thread queues for the server thread
  becomes a `LaneTask`. This includes the payloads of other mods, because they are queued the same way.
- Vanilla has two queues, and a `LaneTask` fits in both: `PacketProcessor` for packets (`PacketProcessorMixin`), and the
  server's own for other work.
- A `LaneTask` waits in vanilla's queue and in the lane. The lane runs it at the next *safe point*: between two entities or
  two block entities, at most every 2 ms. If no safe point comes, vanilla runs it as usual.
- Between two ticks the server handles a `LaneTask` as soon as it arrives. Vanilla leaves packets for the next tick.
- One player's packets always stay in order. Commands, respawning and other packets that can change the whole world wait
  for the end of the tick, and so does everything their sender does after them.
- `Results` then sends what changed at once: blocks, the block acknowledgement (in that order), the open menu, and
  entities within 8 blocks. Vanilla sends these with the next tick.
- A client answers a teleport with the place it is at. In vanilla that never comes in the same tick, but the lane can handle it
  then. The server therefore begins to measure the player's movement at the new place, or it would send them back again.
- One safe point spends at most 10 ms on packets, so that a client that floods the server cannot keep a tick from ending.
  Each player gets 100 instant results a second after a first 200. What goes beyond is sent with the next tick.
- There are no safe points while a level handles its block ticks, because pistons behave differently then.

### Player ticks: a player's time is counted in ticks

- `PlayerTicks` gives players the ticks they are missing, so that they get 20 a second while the world gets fewer. Eating,
  bows, attack strength, item cooldowns, effects and the player timers of other mods all count these ticks.
- `TickDebt` keeps count. A freeze is caught up for at most four ticks.
- `TickBudget` gives extra ticks at most 15% of the time. Players who did something in the last 5 s come first. A pause of
  the whole program during a tick hardly counts, or one of them would stop everybody's timers for seconds.
- When time runs out, the next safe point goes on with the player after the last one served, so that all get their share.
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

### Moving during a freeze

After a freeze, all the movement of that time arrives at once. Vanilla measures it against one tick and puts the player back
after about 10 blocks, or 17 with an elytra. `MoveAllowance` knows how long the server did not look, and allows that many
more packets, or that much more way for a vehicle.

### Moving into a chunk that is not ready

Vanilla stops the whole server until the chunk is there. That was nearly every freeze over 150 ms when three players flew
over new land on 4 threads: 3 to 4 s out of 22 s, and up to 1.7 s at once. Now only that player waits:

- `Destination` looks at the same chunks as vanilla. If one is missing, it asks for it without waiting. Vanilla only loads
  what is around the last movement it handled, so without this, a player held right after a teleport would wait for nothing.
- `HeldPackets` keeps the movement and everything the player does after it, in order. The lane tries again at every safe
  point and at the end of every tick. Keep-alives and what brings the chunks are never held.
- Unlike in 1.21.1, the client does not stop at a missing chunk. It flies on over nothing, and the server follows as soon as
  it can. What the client sent meanwhile counts for `MoveAllowance`.
- After 10 s, vanilla handles the packet and waits, as without Networked.

Not covered: mods or blocks that look into a missing chunk. Vaults and trial spawners do that when they stand at the edge of
one.

### Flying fast

Vanilla loads a circle around the player, nearest chunks first, and only four at a time. Whoever flies fast reaches its edge
before it is done. `ChunksAhead` asks for an arrow instead. Its middle is the way ahead, from the speed of the movement that the
client sent. Beside that comes what the player has on the screen, where a chunk to the side has to wait like one twice as far
ahead. This makes the arrow pointed. The more time there is, the more it widens, up to everything on the screen.

- It only adds chunk tickets, with the levels that vanilla uses. It does not touch how chunks are loaded, so C2ME, which
  replaces that, treats them like any others.
- It changes the order, and does not make chunks any faster. What is behind the player or off the screen comes later.
- The way goes first. What is beside it is only asked for while the next 2 s of the way are there, with a level that the
  loader takes later. Without this, the sides slowed down the way, and fast players flew over missing land.
- A reversed arrow, which is as wide as the screen from the start, was tried too. It needs so many chunks at once that few of
  them get done in time.
- The way reaches a quarter of a second further for every second flown straight on, up to 3 s, and starts over at a turn of more
  than 15 degrees. Always looking 3 s ahead made sharp turns worse than vanilla, because the land was made for a way that the
  player no longer took. That is also why the tickets only last for 5 ticks.
- While the next 2 s are there, the way reaches as far as the player sees. With a limit, the sides got ahead of it and left a
  notch where the player was going.
- `View` works out what is on the screen from where the player looks and from the field of view, which the client jar sends
  when it changes by 5 degrees. This includes zooming and flying. For players without it, vanilla's default is used.
- It uses what the client sent last, not where the server has the player, who may be held at a missing chunk.
- Slower players than 10 blocks per second get nothing, because vanilla is quick enough for them.

Measured on 2026-12-30 with a simulated player over new land, with six servers at the same time, three with it and three
without. Seconds over missing land in flights of 12 s, on average:

| Threads per server | Flight | Off | On |
|---|---|---|---|
| 4 | 50 blocks per second, straight | 2.2 | 0.5 |
| 4 | 80 blocks per second, straight | 8.8 | 3.0 |
| 4 | 50 blocks per second, a sharp turn every 4 s | 0, 5 chunks ahead | 0, 14 chunks ahead |
| 2 | 50 blocks per second, straight | 10.5 | 9.2 |
| 2 | 80 blocks per second, straight | 11.2 | 10.1 |
| 2 | 50 blocks per second, a sharp turn every 4 s | 11.2 | 11.4 |

Where the server makes land too slowly, no order helps. The 26.1.2 branch has measurements with C2ME and All the Mods 11.

### Teleports and portals

These stopped the server for longer than movement: for 3 s when three players teleported into new land, and for almost 5 s
when a portal needed a new exit.

- A teleported player is at the destination at once, so that commands and other mods see the right place. NeoForge waits for
  the chunk there, vanilla does not, and `EntityMixin` skips that wait for players.
- `Arrival` skips the player's ticks until the chunks around them are ready, for at most 10 s. `HeldPackets` holds what they do.
  It also asks for the whole view at once, which vanilla only does when it handles the next movement.
- Since 26.4.1, vanilla also moves the player when their client confirms the teleport. `HeldPackets` holds the confirmation like
  a movement, or the server would wait for the chunk then.
- `PortalExit` loads the other side while the player still stands in the portal, because vanilla has to look at blocks there
  before it knows where the player comes out. Other mods' portals work as before.
- Nobody stands in an end portal: players fall through it, often into lava. So while the End is not ready, the player stays in
  the portal, does not tick, and `HeldPackets` holds what they do.
- The dragon fight asks whether its chunks are loaded, but vanilla waited for them. `EnderDragonFightMixin` only looks.
- Vanilla's `isLoaded` says yes as soon as somebody has asked for a chunk. Lithostitched relies on it when it looks up which
  structure each player is in, so the server waited after a teleport. `LithostitchedStructuresMixin` looks whether the chunk is
  really there. Lithostitched looks again a few ticks later.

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
   the tool left its slot, the dig is rejected. It also remembers where the player looked (`Stance`), because mods that break
   more than one block look at that when the block breaks.
5. Another mod may break the block itself and cancel the normal way, as mods that mine whole veins do. The answer therefore depends on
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

## Smooth motion

Vanilla's client moves an entity to each new place within three of its own ticks, or a few more for some entities. At 5 TPS the next place comes after twelve,
so mobs stop and go. A freeze, such as from making new chunks, is worse: the server then does the ticks it missed all at
once, and mobs jump. The client therefore shows mobs and other players by the server's time:

1. The server sends `ServerTick` after every tick. What the tick changed was sent before it.
2. `ServerPace` turns this into an even estimate of the tick that the server is at. In a freeze it goes on, because the
   server will catch up: at full speed for mobs, which do in the end what they did not do in the freeze, and ever slower for
   players, who turn whenever they like.
3. `MotionPath` has the places of one entity by tick. It is shown one update behind the server (three ticks for mobs, two for
   players), so that it can move evenly to the next place. On a healthy server this looks the same as vanilla. If an entity
   bounced on the way, the server sends the corners as well, and the path goes through them.
4. In a freeze the next place is missing, so it is guessed. A mob walks on along the path that the server has planned for it,
   and stops at the end (`Route`). It walks at its usual speed, and turns and gathers speed as in vanilla. A mob that is after
   somebody then goes on towards its target, wherever the client shows that, once the target has moved a block away. Until
   then vanilla gives the mob no new path. Without a path it goes on in the same direction, but slows down and stops soon, because it may do anything next.
   Players do not slow down. Such a blind guess stops at blocks and never goes up, as that is mostly a jump. A mob that the
   server was silent about stands still, and is not guessed.
5. When the server disagrees with the guess, the entity does not jump to its real place. The error shrinks by 25% each tick, or
   by 15% for players.
6. The client itself pushes entities that stand in the way of a moving piston, and so moves their whole path along.

The client could not find out the paths by running the AI of the mobs itself. What a mob wants depends on dice that only the
server has, and the client does not even load the goals. So `MobPaths` sends the next 16 blocks, which of the first two is next,
and the target whenever a mob changes its mind, and the next part of a long path before it runs out. From then on, the client
counts by itself which block is next, with vanilla's rule and the places that vanilla sends anyway.

`ServerTick` takes the paths along, because the name of a message takes more bytes than most paths. `MobPathsCodec` writes the
start of a path as the way from the start of the previous one, and each further block in one byte if it touches the one before.
The client reads back exactly what the server wrote. With 56 busy mobs, `ServerTick` takes about 0.9 kB per second and player,
paths included.

Five minutes of 56 mobs of 13 kinds, recorded without lag and replayed with freezes. This is the average distance in blocks
from where the mob is without lag, for mobs that move:

| Freeze | During it, vanilla | During it, now | In the second after it, vanilla | In the second after it, now |
|---|---|---|---|---|
| 0.5 s | 0.98 | 0.70 | 0.45 | 0.44 |
| 1.2 s | 1.43 | 0.92 | 0.47 | 0.47 |
| 2 s | 1.86 | 1.17 | 0.49 | 0.57 |

So mobs are back in place about as soon as in vanilla, but their biggest step is 0.42 blocks instead of 0.76 after 1.2 s. Mobs
that hop without a path, such as slimes, gain little. So do mobs in a fight, because a hit during the freeze cannot be known.

Players go on moving in real time while the server is frozen, and mobs do not. One update then brings all the way that a player
made in the meantime. `MotionPath` spreads it over the time it really took, or the player would dash there and overshoot.

The price: at 5 TPS mobs and players are seen up to 0.6 s late instead of 0.15 to 0.6 s. For mobs this is as many blocks as on
a healthy server, because they are slow too.

This changes only what is shown, in `AbstractInterpolationHandler`, where vanilla does the same for each entity. Left as in vanilla: items,
arrows, boats, minecarts and passengers.

## Changing the protocol

Never raise `PROTOCOL_VERSION`: the payloads are optional, but two different versions refuse to connect. Add a new payload
id instead. Do not add values to `Verdict` or `ClaimStatus` after the first release, because older clients cannot read them.

## Lag simulator

`LagSimulator.setTickLag(ms)` makes every tick at least that slow (200 ms is 5 TPS). `setPing` delays packets both ways,
in order, ahead of the handlers, so network-thread code sees realistic arrival times.
