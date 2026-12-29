# Compatibility with other mods

What was tested, what came out, and how to repeat it.

## Performance mods

Tested on 2026-12-26, on Minecraft 1.21.1. "Works" means that all game tests and the action test pass.

| Mod | Result |
|---|---|
| Lithium 0.15.4, ModernFix 5.29.1, FerriteCore 7.0.3, ServerCore 1.5.19, Krypton FNP 0.2.28.1, ScalableLux 0.1.0.1, AI Improvements 0.5.3, Alternate Current 1.9.0, Let Me Despawn 1.26.11.1, Noisium 2.3.0 | Works, all together |
| Sodium 0.8.15, Entity Culling 1.12.3, ImmediatelyFast 1.6.15, BadOptimizations 3.0.1 | Works, together with the above |
| C2ME 0.4.0-alpha.0.124 | Works |
| TT20 0.9.4 | Works. Networked keeps the time of players, and TT20 speeds up the rest of the world |
| Async 0.2.0-alpha | **Do not combine.** Items get lost, also with all of Networked's settings off |

Smooth motion was added later and tested on 2026-12-29, with all of the first two rows, C2ME and TT20 together, and with the
ship mods below. A real client watched 12 pigs and a player, with every other setting on:

| Biggest jump within one client tick, in blocks | `smoothMotion` off | `smoothMotion` on |
|---|---|---|
| Pigs, freezes of 0.4 to 1.2 s | 2.8 | 0.7 |
| Player, freezes of 0.4 to 1.2 s | 1.7 | 0.9 |
| Player, 5 TPS | 0.57 | 0.22 |

At 5 TPS, pigs stood still in 75% of the client ticks without it, and in none with it. Set it to false if mobs look wrong
with another mod.

Mob paths (`sendMobPaths`) came after these measurements. All game tests pass with the same mods, and the action test passes with
the first two rows, C2ME and TT20 together. Not tested: a real client with mob paths and ships. Paths on ships are given in
places on the ship, so clients do not use them.

Sable 2.0.6 comes with Veil 4.3.2, which does not start together with Sodium 0.8.15. That has nothing to do with Networked.

## Moving ships and FTB Ultimine

Tested on 2026-12-26 with Networked 0.3.1 and simulated players, on a server without a window. Not tested: a real client on a
ship, how ships look on screen, and a ship flown with its own propellers or balloons (the test ship is pushed by the test).

| Mod | What the tests check |
|---|---|
| Sable 2.0.6 (the physics under Create Aeronautics) | Standing, walking, digging, placing and picking up items on a ship that moves or turns, while the server is slow |
| Create Aeronautics, Create (in the modpack below) | Building a ship with the Physics Assembler, and sitting in a seat on a turning ship |
| FTB Ultimine 2101.1.16 | Breaking a whole vein when the player lets go of the key, turns or starts the next block before the server is done |

`./gradlew :selftest:runCompatGameTest_ships` runs them with Sable, FTB Ultimine, FTB Library and Architectury in
`run/compat/ships/mods`. **Do not use Networked 0.3.0 with these mods**: players slid off moving ships, and Ultimine sometimes broke one
block instead of the vein.

## Tested on modpack with 300+ mods

Tested on 2026-12-26 on a dedicated server with 361 mods of the pack, held to 4 processor threads (2 cores) and 6 GB, with
12 simulated players who dig, build and explore, and farm animals and villagers. With Networked 0.3.1 all 86 game tests pass in it,
ships and Ultimine included. A real client with the whole pack passed the action test over a real connection with 0.3.0. The
times below are from 0.3.0 too.

| Typical, at 3 to 6 TPS | Networked off | Networked on |
|---|---|---|
| Chest opens | 73 ms | 23 ms |
| Lever flips | 55 ms | 9 ms |
| 3 dirt mined (2.9 s without lag) | 6.9 s, blocks came back | 3.1 s, none came back |
| Golden apple eaten (1.6 s without lag) | 5.3 s | 2.2 s |
| Time per server tick, less is better | 265 ± 40 ms | 245 ± 29 ms |
| Fast players put back by the server, in 14 s | about 90 times | never |

Freezes of a second or more still happened, with and without Networked. Actions wait for those.

**Distant Horizons** matters more than anything else here. With the pack's own settings it makes far terrain on the server
with 8 threads as soon as somebody joins. On 4 threads that left about 1 TPS, and chests took 2 to 3 s without Networked. In the
server's `config/DistantHorizons.toml`, `numberOfThreads = 1` and `threadRunTimeRatio = "0.25"` brought it back to 4 to 5 TPS.

Not tested: Carry On, item magnets, and playing on ships or with Ultimine by hand.

## Testing other mods

1. Put the jars in `run/compat/<name>/mods`, or in `run/compat/<name>/client-mods` if they only work in a client. `<name>` is
   any name you like. The `run` folder is not in git, so download the jars yourself.
2. Run `./gradlew :selftest:runCompatGameTest_<name> :selftest:runCompatActions_<name>`. Gradle makes these tasks for every such folder.

## Testing on a dedicated server

1. Put the server jar and `selftest/build/libs/networked-selftest-<minecraft version>-<version>.jar` on a **test** server and start it with
   `-Dnetworked.selftest=dedicated`.
2. Use these commands (operators only):

| Command | What it does |
|---|---|
| `/bots 12` | Adds 12 simulated players, up to 40. `/bots 0` removes them |
| `/bots explore false` | Stops the exploring ones from travelling. They do by default |
| `/bots mobs 60` | Puts 60 farm animals and villagers in a pen next to each bot that does not explore |
| `/bots networked false` | Switches all of Networked off, to compare |
| `/bots report` | Shows the times since the last report |
| `/networkedtests` | Runs the game tests on this server |

To run the action test with a real client against that server, add `-Pstage=<address>:<port>` to `runCompatActions_<name>`.
