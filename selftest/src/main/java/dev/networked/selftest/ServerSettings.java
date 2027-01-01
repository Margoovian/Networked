package dev.networked.selftest;

import dev.networked.server.ServerConfig;
import java.util.List;

/** Switches the server mod's features on and off. Not part of {@link RaceProcess}, because the guest runs without the server jar. */
final class ServerSettings {
    private ServerSettings() {}

    /** With everything off, the server behaves as in vanilla. */
    static void setAll(boolean on) {
        var settings = List.of(
                ServerConfig.PLAYER_LANE,
                ServerConfig.REAL_TIME_PLAYERS,
                ServerConfig.REAL_TIME_MINING,
                ServerConfig.FAST_ITEM_CLAIMS,
                ServerConfig.CHEAP_MOVEMENT,
                ServerConfig.LOAD_CHUNKS_AHEAD);

        settings.forEach(setting -> setting.set(on));
    }
}
