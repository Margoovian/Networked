# Better Client Prediction (prototype)

Makes everything a player does feel instant on a slow server, including things from other mods. The server keeps the
final say.
NeoForge 21.1.268 or later, Minecraft 1.21.1, Java 21.

## Install

| Where | Jar |
|---|---|
| Server | `server/build/libs/bcp-server-0.3.1.jar` |
| Each player | `client/build/libs/bcp-client-0.3.1.jar` |
| Singleplayer | both |

The server jar does most of the work, for every player. The client jar adds instant item pickup and smoother mining.
Players without the client jar can still join. Without the server jar, the client jar does nothing.

## Build and test

| Command | What it does | Takes about |
|---|---|---|
| `./gradlew build` | Builds the jars and runs the unit tests and the pickup simulation | 15 s |
| `./gradlew :selftest:runGameTestServer` | Checks the rules inside a real server | 40 s |
| `./gradlew :selftest:runMiningTest` | A real client mines on a slow server, with and without BCP | 90 s |
| `./gradlew :selftest:runActionTest` | A real client opens chests, eats, fights, shoots and more, with and without BCP | 2 min |
| `./gradlew :selftest:raceTest --no-daemon` | Two real clients race for one item, with and without BCP | 2 min |

The last three open game windows that take over the mouse, close them by themselves, and fail if BCP is not clearly faster than vanilla.
Look for `BCPTEST SUMMARY`, `BCPACTION SUMMARY` and `BCPRACE SUMMARY` in the output.

## Other performance mods

Tested on 2026-12-26, on Minecraft 1.21.1. "Works" means that all game tests and the action test pass.

| Mod | Result |
|---|---|
| Lithium 0.15.4, ModernFix 5.29.1, FerriteCore 7.0.3, ServerCore 1.5.19, Krypton FNP 0.2.28.1, ScalableLux 0.1.0.1, AI Improvements 0.5.3, Alternate Current 1.9.0, Let Me Despawn 1.26.11.1, Noisium 2.3.0 | Works, all together |
| Sodium 0.8.15, Entity Culling 1.12.3, ImmediatelyFast 1.6.15, BadOptimizations 3.0.1 | Works, together with the above |
| C2ME 0.4.0-alpha.0.124 | Works |
| TT20 0.9.4 | Works. BCP keeps the time of players, and TT20 speeds up the rest of the world |
| Async 0.2.0-alpha | **Do not combine.** Items get lost, also with all of BCP's settings off |

To test other mods, put their jars in `run/compat/<any name>/mods` (or `client-mods` if they only work in a client) and run
`./gradlew :selftest:runCompatGameTest_<name> :selftest:runCompatActions_<name>`.

## Moving ships and FTB Ultimine

Tested on 2026-12-26 with BCP 0.3.1 and simulated players, on a server without a window. Not tested: a real client on a
ship, how ships look on screen, and a ship flown with its own propellers or balloons (the test ship is pushed by the test).

| Mod | What the tests check |
|---|---|
| Sable 2.0.6 (the physics under Create Aeronautics) | Standing, walking, digging, placing and picking up items on a ship that moves or turns, while the server is slow |
| Create Aeronautics, Create (in the modpack below) | Building a ship with the Physics Assembler, and sitting in a seat on a turning ship |
| FTB Ultimine 2101.1.16 | Breaking a whole vein when the player lets go of the key, turns or starts the next block before the server is done |

`./gradlew :selftest:runCompatGameTest_ships` runs them with Sable, FTB Ultimine, FTB Library and Architectury in
`run/compat/ships/mods`. **Do not use BCP 0.3.0 with these mods**: players slid off moving ships, and Ultimine sometimes broke one
block instead of the vein.

## Tested on modpack with 300+ mods

Tested on 2026-12-26 on a dedicated server with 361 mods of the pack, held to 4 processor threads (2 cores) and 6 GB, with
12 simulated players who dig, build and explore, and farm animals and villagers. With BCP 0.3.1 all 86 game tests pass in it,
ships and Ultimine included. A real client with the whole pack passed the action test over a real connection with 0.3.0. The
times below are from 0.3.0 too.

| Typical, at 3 to 6 TPS | BCP off | BCP on |
|---|---|---|
| Chest opens | 73 ms | 23 ms |
| Lever flips | 55 ms | 9 ms |
| 3 dirt mined (2.9 s without lag) | 6.9 s, blocks came back | 3.1 s, none came back |
| Golden apple eaten (1.6 s without lag) | 5.3 s | 2.2 s |
| Time per server tick, less is better | 265 ± 40 ms | 245 ± 29 ms |
| Fast players put back by the server, in 14 s | about 90 times | never |

Freezes of a second or more still happened, with and without BCP. Actions wait for those.

**Distant Horizons** matters more than anything else here. With the pack's own settings it makes far terrain on the server
with 8 threads as soon as somebody joins. On 4 threads that left about 1 TPS, and chests took 2 to 3 s without BCP. In the
server's `config/DistantHorizons.toml`, `numberOfThreads = 1` and `threadRunTimeRatio = "0.25"` brought it back to 4 to 5 TPS.

Not tested: Carry On, item magnets, and playing on ships or with Ultimine by hand.

`/bcp status` (for operators) shows how much of the server's time BCP uses.

To repeat it, put the selftest jar on a test server, start that with `-Dbcp.selftest=dedicated`, and use `/bots 12`,
`/bots mobs 60`, `/bots bcp false`, `/bots report` and `/bcptests`.

## Try it yourself

Set `devTools` to true in the server config and restart the world. `/bcp ticklag 200` then simulates 5 TPS caused by too
many mobs, `/bcp ticklag 200 frozen` a server that freezes in one piece, and `/bcp ping 100` adds ping.
Lag can only be spread if there are entities around: 40 or more for 200 ms.

Every part can be switched off in the server config: `playerLane`, `realTimePlayers`, `realTimeMining`, `fastItemClaims`,
`cheapMovement`.

See [docs/DESIGN.md](docs/DESIGN.md) for how it works.
