# Compatibility with other mods

What was tested, what came out, and how to repeat it.

## This version, Minecraft 1.20.1

Tested on 2026-12-30 with Networked 0.4.0, and All the Mods 9 with 0.4.1. "Works" means that all game tests pass on a dedicated
server with the released jars.

| With | Result |
|---|---|
| NeoForge 47.1.106 | Works. A real client also passed the action, mining and race tests, and the action test with the released jars, in singleplayer and on a dedicated server |
| Forge 47.4.32 | Works on the server. Not tested with a real client |
| TT20 0.9.4 | Works. Networked keeps the time of players, and TT20 speeds up the rest of the world |
| FTB Ultimine 2001.1.7, FTB Library 2001.2.10, Architectury 9.2.14, together with TT20, on NeoForge 47.1.106 | Works. The tests break a whole vein when the player lets go of the key, turns or starts the next block before the server is done |
| FTB Ultimine 2001.1.8, FTB Library 2001.2.13, Architectury 9.2.14, together with TT20, on Forge 47.4.32 | Works. These versions do not start on NeoForge 47.1, with or without Networked |
| Players without any mods, on a server with Networked | Can join |
| Players with the client jar, on a server without any mods | Can join |

### All the Mods 9

Version 1.1.1 with 418 mods, on a dedicated server with Forge 47.4.0. The server starts and 12 simulated players can play on it.
In 25 s each, placing a block took 6 ms (median) with Networked and 37 ms without it, and breaking one took 4 ms and 36 ms. No
blocks were lost or duplicated.

Of the 77 game tests, 65 passed. The others:

| Tests | Why |
|---|---|
| 9 | The pack gives items to every new player, which these tests do not expect. One of them tests vanilla, without Networked |
| 1 | A player who is killed right after joining survives in this pack |
| 1 | Most likely the pack's slow ticks: a delay of 500 ms was nearly over before the test looked at it |
| 1 | A bug in Networked, fixed in 0.4.1: one player could get all the extra ticks when time was short |

After that fix, the tests of the player lane ran five more times in the pack. Two of these runs had a failure, and neither is a
fault of Networked: players who joined 5 s ago and did nothing get their extra ticks last, which the slow joining in this pack
can run into, and the pack makes some hits critical, which most likely changed the damage that a test expects.

Not tested: a real client with the pack.

### Not tested

Other whole modpacks, performance mods on their own, and **Valkyrien Skies**. Networked has no code for moving
ships on this version. If players slide on ships, try it with `realTimePlayers` set to false in the server config.

**Do not combine it with Async.** On Minecraft 1.21.1 items got lost with it, also with all of Networked's settings off.

The version for Minecraft 1.21.1 was tested with more mods and in a modpack with over 300 of them. See
[its page](https://github.com/Margoovian/Networked/blob/main/docs/COMPATIBILITY.md).

## Testing on a dedicated server

1. Put the server jar and `selftest/build/libs/networked-selftest-<minecraft version>-neoforge-<version>.jar` on a **test** server and start it with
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

To test other mods, put them in the server's `mods` folder too. Gradle cannot run them, because released mods use other names for
the game's code than the development environment does.

To run the action test with a real client against that server, put the client jar and the self-test jar in the client and start it
with `-Dnetworked.selftest=actions -Dnetworked.stage.server=<address>:<port> -Dnetworked.stage.y=250`. The server needs
`-Dnetworked.stage.y=250` as well.
