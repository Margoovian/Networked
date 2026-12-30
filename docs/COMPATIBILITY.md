# Compatibility with other mods

What was tested, what came out, and how to repeat it.

## Performance mods

Tested on 2026-12-30, on Minecraft 26.4.1. "Works" means that all game tests pass, and for the mods marked with * also the action
test with a real client.

| Mod | Result |
|---|---|
| Lithium 0.27.1*, FerriteCore 9.0.0*, ServerCore 1.6.2*, ScalableLux 0.3.0-alpha.0.19*, AI Improvements 0.5.5*, Alternate Current 1.9.0* | Works, all together |
| Sodium 0.9.4*, Entity Culling 1.12.3*, ImmediatelyFast 1.18.1*, BadOptimizations 3.0.2* | Works, together with the above |
| C2ME 0.4.2-alpha.0.118* | Works, also together with the above |
| TT20 0.9.4* | Works, also together with the above. Networked keeps the time of players, and TT20 speeds up the rest of the world |
| Async | **Do not combine**, once it is out for 26.4.1. On Minecraft 1.21.1 items got lost, also with all of Networked's settings off |

## Lithostitched

Tested on 2026-12-30 with Lithostitched 2.0.9. By itself, it stops the server after teleports into new land until that is made.
Networked prevents this, but on Minecraft 26.4.1 the server still stops there for another reason: Minecraft moves the player when
their game confirms the teleport, and waits for the chunk.

## Not on this version

FTB Ultimine, Sable, Create Aeronautics and Waves are not out for Minecraft 26.4.1, so the code that supports them on other
versions is not in this one. ModernFix was not on Modrinth for it either. No whole modpack was tested on 26.4.1.

## Testing other mods

1. Put the jars in `run/compat/<name>/mods`, or in `run/compat/<name>/client-mods` if they only work in a client. `<name>` is
   any name you like. The `run` folder is not in git, so download the jars yourself.
2. Run `./gradlew :selftest:runCompatGameTest_<name> :selftest:runCompatActions_<name>`. Gradle makes these tasks for every such folder.
3. If the client stops at a screen with warnings about a mod, set `showLoadWarnings` to false in
   `run/compat/<name>/actions/config/neoforge-client.toml`. The test does not get past that screen by itself.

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
