# Compatibility with other mods

What was tested, what came out, and how to repeat it.

## This version, Minecraft 1.20.1

Tested on 2026-12-30 with Networked 0.4.0. "Works" means that all game tests pass on a dedicated server with the released jars.

| With | Result |
|---|---|
| NeoForge 47.1.106 | Works. A real client also passed the action, mining and race tests, and the action test with the released jars, in singleplayer and on a dedicated server |
| Forge 47.4.32 | Works on the server. Not tested with a real client |
| TT20 0.9.4 | Works. Networked keeps the time of players, and TT20 speeds up the rest of the world |
| FTB Ultimine 2001.1.7, FTB Library 2001.2.10, Architectury 9.2.14, together with TT20, on NeoForge 47.1.106 | Works. The tests break a whole vein when the player lets go of the key, turns or starts the next block before the server is done |
| FTB Ultimine 2001.1.8, FTB Library 2001.2.13, Architectury 9.2.14, together with TT20, on Forge 47.4.32 | Works. These versions do not start on NeoForge 47.1, with or without Networked |
| Players without any mods, on a server with Networked | Can join |
| Players with the client jar, on a server without any mods | Can join |

Not tested: whole modpacks, performance mods, and **Valkyrien Skies**. Networked has no code for moving ships on this version. If
players slide on ships, try it with `realTimePlayers` set to false in the server config.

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
