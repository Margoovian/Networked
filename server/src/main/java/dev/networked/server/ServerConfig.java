package dev.networked.server;

import net.minecraftforge.common.ForgeConfigSpec;

/** The settings of the server jar. Each one turns a single feature on or off. */
public final class ServerConfig {
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();

    public static final ForgeConfigSpec.BooleanValue PLAYER_LANE = BUILDER
            .comment("Handle what players do during a slow tick instead of after it, and send the results at once. Covers every",
                    "action, including those of other mods.")
            .define("playerLane", true);

    public static final ForgeConfigSpec.BooleanValue REAL_TIME_PLAYERS = BUILDER
            .comment("Keep players ticking 20 times a second while the world is slower: eating, bows, cooldowns, effects, and",
                    "the player timers of other mods.")
            .define("realTimePlayers", true);

    public static final ForgeConfigSpec.BooleanValue REAL_TIME_MINING = BUILDER
            .comment("Time mining by the clock instead of by server ticks, so a slow server does not slow it down.")
            .define("realTimeMining", true);

    public static final ForgeConfigSpec.BooleanValue FAST_ITEM_CLAIMS = BUILDER
            .comment("Decide who picks up a dropped item as soon as the request arrives, instead of on the next tick.")
            .define("fastItemClaims", true);

    public static final ForgeConfigSpec.BooleanValue CHEAP_MOVEMENT = BUILDER
            .comment("Look for entities that came into a player's view once per tick instead of after every movement packet. Makes",
                    "slow servers with many players and entities faster.")
            .define("cheapMovement", true);

    public static final ForgeConfigSpec.BooleanValue HOLD_AT_MISSING_CHUNKS = BUILDER
            .comment("When a player moves, teleports or goes through a portal into chunks that are not ready, let only that player wait",
                    "for them, and not the whole server. Movement also needs playerLane.")
            .define("holdAtMissingChunks", true);

    public static final ForgeConfigSpec.BooleanValue LOAD_CHUNKS_AHEAD = BUILDER
            .comment("Load the chunks that fast players, such as those who fly, move towards and see before the others.")
            .define("loadChunksAhead", true);

    public static final ForgeConfigSpec.BooleanValue SEND_MOB_PATHS = BUILDER
            .comment("Tell clients where mobs plan to walk and whom they are after, so that they can show it while the server is frozen.")
            .define("sendMobPaths", true);

    public static final ForgeConfigSpec.BooleanValue DEV_TOOLS = BUILDER
            .comment("Add the commands /networked ticklag and /networked ping, which fake server lag and ping. Keep this off on real servers.")
            .worldRestart()
            .define("devTools", false);

    static final ForgeConfigSpec SPEC = BUILDER.build();

    private ServerConfig() {}
}
