package dev.networked.client;

import net.neoforged.neoforge.common.ModConfigSpec;

/** The client's config file. */
public final class ClientConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue PREDICT_PICKUPS = BUILDER
            .comment("Show dropped items as picked up before the server confirms it.")
            .define("predictPickups", true);

    public static final ModConfigSpec.BooleanValue SMOOTH_MOTION = BUILDER
            .comment("Keep mobs and other players moving evenly while the server is slow or freezes. Off: they move as in vanilla.")
            .define("smoothMotion", true);

    // Must stay below the options, because building ends the list.
    static final ModConfigSpec SPEC = BUILDER.build();

    private ClientConfig() {}
}
