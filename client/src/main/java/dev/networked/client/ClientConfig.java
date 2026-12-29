package dev.networked.client;

import net.minecraftforge.common.ForgeConfigSpec;

/** The client's config file. */
public final class ClientConfig {
    private static final ForgeConfigSpec.Builder BUILDER = new ForgeConfigSpec.Builder();

    public static final ForgeConfigSpec.BooleanValue PREDICT_PICKUPS = BUILDER
            .comment("Show dropped items as picked up before the server confirms it.")
            .define("predictPickups", true);

    public static final ForgeConfigSpec.BooleanValue SMOOTH_MOTION = BUILDER
            .comment("Keep mobs and other players moving evenly while the server is slow or freezes. Off: they move as in vanilla.")
            .define("smoothMotion", true);

    // Must stay below the options, because building ends the list.
    static final ForgeConfigSpec SPEC = BUILDER.build();

    private ClientConfig() {}
}
