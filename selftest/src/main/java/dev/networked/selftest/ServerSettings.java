package dev.networked.selftest;

import dev.networked.server.ServerConfig;
import java.util.List;

/** Not part of {@link RaceProcess}, because the guest runs without the server jar. */
final class ServerSettings {
    private ServerSettings() {}

    /** With everything off, the server behaves as in vanilla. */
    static void setAll(boolean on) {
        List.of(ServerConfig.PLAYER_LANE, ServerConfig.REAL_TIME_PLAYERS, ServerConfig.REAL_TIME_MINING, ServerConfig.FAST_ITEM_CLAIMS,
                ServerConfig.CHEAP_MOVEMENT)
                .forEach(setting -> setting.set(on));
    }
}
