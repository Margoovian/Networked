![Networked! For servers with way too many cows](branding/banners/banner-farm.jpg)

# Networked! (prototype)

A NeoForge mod that makes everything a player does feel instant on a slow server, including things from other mods. The
server keeps the final say.

On a server at 5 TPS, vanilla makes players wait for the next tick to open a chest, break a block or pick up an item.
Networked handles those actions during the tick, and times players by the clock instead of by ticks.

| Jar | Goes on | What it does |
|---|---|---|
| `networked-server` | The server | Most of the work, for every player, with or without the client jar |
| `networked-client` | Each player, optional | Instant item pickup, smoother mining, and mobs and players that move evenly on a slow server. Does nothing without the server jar |

Singleplayer needs both. Requires Minecraft 1.21.1 and NeoForge 21.1.268 or later. If you used Better Client Prediction, this
mod's old name, delete its `bcp-*.jar` files first.

It works with most performance mods, but **do not combine it with Async**, which loses items. See
[docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) for the mods and the modpack it was tested with.

## Getting started

You need Git and a Java 21 JDK. Gradle downloads the rest, including Minecraft and NeoForge.

```sh
git clone https://github.com/Margoovian/Networked.git
cd Networked
./gradlew build
```

On Windows, use `.\gradlew` in PowerShell. To work in an IDE, open the folder as a Gradle project.

The jars end up in `server/build/libs` and `client/build/libs`. Each already contains the `common` module.

## Project layout

| Folder | What is in it |
|---|---|
| `common` | The network messages that the server and client share |
| `server` | Handling actions during a tick, player timers, mining, item claims, fixes for other mods, lag simulator |
| `client` | Showing results early, and undoing them if the server disagrees. Smooth movement of mobs and other players |
| `selftest` | Tests that need a running game. A separate mod that is never released |
| `docs` | [How it works and why](docs/DESIGN.md), and [compatibility tests](docs/COMPATIBILITY.md) |
| `branding` | Logo, icons, banners and their source files |

Versions of the mod, Minecraft, NeoForge and mappings are in `gradle.properties`.

## Testing

| Command | What it does | Takes about |
|---|---|---|
| `./gradlew build` | Builds the jars and runs the unit tests and the pickup simulation | 15 s |
| `./gradlew :selftest:runGameTestServer` | Checks the rules inside a real server | 40 s |
| `./gradlew :selftest:runMiningTest` | A real client mines on a slow server, with and without Networked | 90 s |
| `./gradlew :selftest:runActionTest` | A real client opens chests, eats, fights, shoots and more, with and without Networked | 2 min |
| `./gradlew :selftest:raceTest --no-daemon` | Two real clients race for one item, with and without Networked | 2 min |

The last three open game windows that take over the mouse, close them by themselves, and fail if Networked is not clearly faster than vanilla.
Look for `NETWORKED_TEST SUMMARY`, `NETWORKED_ACTION SUMMARY` and `NETWORKED_RACE SUMMARY` in the output.

To test together with other mods or on a dedicated server, see [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md).

### Trying it by hand

There is no Gradle task for simply playing. Put both jars in the `mods` folder of a NeoForge 1.21.1 instance, set `devTools`
to true in the server config and restart the world. Operators can then use:

| Command | What it does |
|---|---|
| `/networked ticklag 200` | Simulates 5 TPS caused by too many mobs. Needs entities around: 40 or more for 200 ms |
| `/networked ticklag 200 frozen` | Simulates a server that freezes in one piece |
| `/networked ping 100 [players]` | Adds 100 ms of ping, for everybody or for some players |
| `/networked status` | Shows how much of the server's time Networked uses. Works without `devTools` |

Use 0 to switch the lag or the ping off again.

## Settings

Every part can be switched off by itself, which helps to find out where a bug comes from.

| Setting | Default | What it does |
|---|---|---|
| `playerLane` | true | Handles actions during a slow tick instead of after it |
| `realTimePlayers` | true | Keeps eating, bows, cooldowns and effects at normal speed, and does not put players back who moved during a freeze |
| `realTimeMining` | true | Times mining by the clock |
| `fastItemClaims` | true | Decides who gets a dropped item as soon as the request arrives |
| `cheapMovement` | true | Makes movement packets cheaper for the server |
| `holdAtMissingChunks` | true | When a player moves, teleports or goes through a portal into chunks that are not ready, only that player waits, and not the whole server |
| `sendMobPaths` | true | Tells clients where mobs plan to walk and whom they are after, for `smoothMotion` |
| `devTools` | false | Adds the lag and ping commands. Keep it off on real servers |
| `predictPickups` | true | Shows items as picked up before the server confirms it |
| `smoothMotion` | true | Keeps mobs and other players moving evenly while the server is slow or freezes. Off: they move as in vanilla |

The last two are in `config/networked_client-client.toml`. They can also be changed while playing, under *Mods* > *Networked!
(client)* > *Config*, and take effect at once. The others are in `config/networked_server-common.toml`.

## Contributing

Pull requests are welcome. By opening one you agree to the [contribution terms](CONTRIBUTING.md). Read
[docs/DESIGN.md](docs/DESIGN.md) first, and keep to these rules:

- The server has the final say. Clients only show results early, and every prediction can be undone.
- Players without the client jar must still be able to join.
- Never raise `PROTOCOL_VERSION`. Add a new message instead
  ([why](docs/DESIGN.md#changing-the-protocol)).
- Do not use the same Java package in two modules, or NeoForge crashes.
- Run `./gradlew build` and `:selftest:runGameTestServer` before you open a pull request, and the client test for what you changed.

## License

[FSL-1.1-MIT](LICENSE), the Functional Source License. In short:

- You may use, change and share the mod, also on servers that make money.
- You may not offer it, or something that does much the same, to others as part of a commercial product or service.
- Two years after a version is made available, that version is also available under the MIT license.

This makes the project source-available, not open source. The [license text](LICENSE) is what counts.

## Made with AI

AI was used to make this mod, including the code, the art and this page. The source is all on GitHub if you want to check it yourself.
