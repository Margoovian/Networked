![Networked! For servers with way too many cows](branding/banners/banner-farm.jpg)

# Networked!

A NeoForge mod that makes a slow server feel normal to play on, including for actions from other mods. It does not raise
the TPS, but players no longer have to wait for the next tick. The server keeps the final say.

**Minecraft 26.1.2 · NeoForge 26.1.2.71 or later · [MIT license](LICENSE) · [Discord](https://discord.gg/34NChFBPzA)**

## What it does

### For everyone, with only the server jar

Vanilla finishes all the mobs and farms of a tick before it looks at what players did. Networked handles players in between, and
times them by the clock instead of by ticks. Chests open right away, and mining, eating and cooldowns keep their normal speed.

![Without Networked, the server handles every cow before the chest opens. With it, the chest opens after the first cow](branding/diagrams/1-waiting-for-cows.jpg)

When somebody walks, teleports or takes a Nether portal into chunks that are not ready, only that player waits, and not the whole
server. Players who keep walking while the server is frozen are not put back.

![Without Networked, everyone waits for a missing chunk. With it, only the player who needs the chunk waits](branding/diagrams/11-steve-finds-new-land.jpg)

### With the client jar too

Items are picked up at once, mining is smoother, and mobs and other players keep moving while the server is slow or frozen.

![Without Networked, a cow stops while the server is frozen and then teleports. With it, the cow keeps walking](branding/diagrams/6-when-the-server-freezes.jpg)

### What it does not do

- Mobs, furnaces, crops and redstone still run at the speed of the server.
- Some freezes remain, and actions wait for those.
- Networked only hides ping for mining and item pickup, and that needs the client jar.

[docs/DESIGN.md](docs/DESIGN.md) explains how all of this works.

## Installing

Use `networked-26.1.2-<version>.jar` everywhere: on the server, for each player and in singleplayer. It contains
both parts, and each part only works where it is needed. Players do not have to install it, and it does nothing on servers
without Networked.

The two parts are also available as separate jars. Do not install them next to the combined jar.

| Where | Separate jar |
|---|---|
| Server | `networked-server` |
| Each player | `networked-client`, optional |
| Singleplayer | Both |

- **Do not combine it with Async**, which loses items. Most other performance mods work. See
  [docs/COMPATIBILITY.md](docs/COMPATIBILITY.md) for what was tested, and with which modpack.
- If you used Better Client Prediction, this mod's old name, delete its `bcp-*.jar` files first.

## Settings

Every part can be switched off by itself, which helps to find out where a bug comes from.

**Server**, in `config/networked_server-common.toml`:

| Setting | Default | What it does |
|---|---|---|
| `playerLane` | true | Handles actions during a slow tick instead of after it |
| `realTimePlayers` | true | Keeps eating, bows, cooldowns and effects at normal speed, and does not put players back who moved during a freeze |
| `realTimeMining` | true | Times mining by the clock |
| `fastItemClaims` | true | Decides who gets a dropped item as soon as the request arrives |
| `cheapMovement` | true | Makes movement packets cheaper for the server |
| `holdAtMissingChunks` | true | Lets only the player wait who moves, teleports or takes a portal into missing chunks. Movement also needs `playerLane` |
| `loadChunksAhead` | true | Loads the chunks that fast players fly towards and see before the others |
| `sendMobPaths` | true | Tells clients where mobs plan to walk and whom they are after, for `smoothMotion` |
| `devTools` | false | Adds the lag and ping commands. Keep it off on real servers |

**Client**, in `config/networked_client-client.toml`, or while playing under *Mods* > *Networked! (client)* > *Config*:

| Setting | Default | What it does |
|---|---|---|
| `predictPickups` | true | Shows items as picked up before the server confirms it |
| `smoothMotion` | true | Keeps mobs and other players moving evenly while the server is slow or freezes. Off: they move as in vanilla |

Operators can use `/networked status` to see how much of the server's time Networked uses.

## Building

You need Git and a Java 25 JDK. Gradle downloads the rest, including Minecraft and NeoForge.

```sh
git clone https://github.com/Margoovian/Networked.git
cd Networked
./gradlew build
```

On Windows, use `.\gradlew` in PowerShell. To work in an IDE, open the folder as a Gradle project.

The jars end up in `server/build/libs`, `client/build/libs` and `combined/build/libs`, named like
`networked-server-26.1.2-0.4.1.jar`. The server and client jars already contain the `common` module, and the combined jar,
`networked-26.1.2-0.4.1.jar`, contains those two.

## Releasing

1. Set `mod_version` in `gradle.properties` on this branch, `mc/26.1.2-neoforge`.
2. Publish a [new release](https://github.com/Margoovian/Networked/releases/new) on GitHub from this branch, with a new tag like
   `v0.4.1-26.1.2-neoforge`.

The [release workflow](.github/workflows/release.yml) then builds the server, client and combined jars and attaches
them to the release. The jars get their version from the tag.

## Project layout

| Folder | What is in it |
|---|---|
| `common` | The network messages that the server and client share |
| `server` | Handling actions during a tick, player timers, mining, item claims, waiting for chunks, mob paths, fixes for other mods, lag simulator |
| `client` | Showing results early, and undoing them if the server disagrees. Smooth movement of mobs and other players |
| `combined` | No code. Bundles the server and client jars into one jar |
| `selftest` | Tests that need a running game. A separate mod that is never released |
| `docs` | [How it works and why](docs/DESIGN.md), and [compatibility tests](docs/COMPATIBILITY.md) |
| `branding` | Logo, icons, banners, diagrams and their source files |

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

There is no Gradle task for simply playing. Put the combined jar in the `mods` folder of a NeoForge 26.1.2 instance,
set `devTools` to true in the server config and restart the world. Operators can then use:

| Command | What it does |
|---|---|
| `/networked ticklag 200` | Simulates 5 TPS caused by too many mobs. Needs entities around: 40 or more for 200 ms |
| `/networked ticklag 200 frozen` | Simulates a server that freezes in one piece |
| `/networked ping 100 [players]` | Adds 100 ms of ping, for everybody or for some players |

Use 0 to switch the lag or the ping off again.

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

[MIT](LICENSE). You may use, change, share and sell the mod, as long as you keep the copyright and license notice.
This does not cover the Minecraft textures in `branding`, which belong to Mojang.

## Made with AI

AI (Claude) was used to make this mod, including the code, the art and this page. The source is all on GitHub if you want to check it yourself.
