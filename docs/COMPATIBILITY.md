# Compatibility with other mods

What was tested, what came out, and how to repeat it.

## Performance mods

Tested on 2026-12-30, on Minecraft 26.1.2. "Works" means that all game tests pass, and for the mods marked with * also the action
test with a real client.

| Mod | Result |
|---|---|
| Lithium 0.24.7*, ModernFix 5.29.2*, FerriteCore 9.0.0*, ServerCore 1.5.19*, Krypton Reno 26.3.2*, ScalableLux 0.3.0-alpha.0.18*, AI Improvements 0.5.4*, Alternate Current 1.9.0* | Works, all together |
| Sodium 0.9.4*, Entity Culling 1.12.3*, ImmediatelyFast 1.15.5*, BadOptimizations 3.0.3* | Works, together with the above |
| C2ME 0.4.0-alpha.0.103* | Works, also together with the above |
| TT20 0.9.4* | Works, also together with the above. Networked keeps the time of players, and TT20 speeds up the rest of the world |
| Async 0.2.6-hotfix | **Do not combine.** The game tests pass, but on Minecraft 1.21.1 items got lost, also with all of Networked's settings off. That was not tested again |

With NeoForge 26.1.2.71, some of the client mods and Async crash while the game starts. That has nothing to do with Networked: the
MixinExtras 0.5.4 in that NeoForge cannot read them. NeoForge 26.1.2.130 has 0.5.5, and was used for the tests with these mods.

## FTB Ultimine

Tested on 2026-12-30 with FTB Ultimine 26.1.2.8, FTB Library 26.1.2.13 and simulated players. The tests break a whole vein while the
player lets go of the key, turns or starts the next block before the server is done.

`./gradlew :selftest:runCompatGameTest_ultimine` runs them with both mods in `run/compat/ultimine/mods`.

## Not on this version

Sable, Create Aeronautics and Waves are not out for Minecraft 26.1.2, so the code that supports them on 1.21.1 is not in this version.

No whole modpack was tested on 26.1.2. On 1.21.1 one with 361 mods was, and **Distant Horizons** mattered more than anything else
there: with the pack's settings it made far terrain with 8 threads as soon as somebody joined. If a server with few cores
is slow, lower `numberOfThreads` and `threadRunTimeRatio` in its `config/DistantHorizons.toml`.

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
