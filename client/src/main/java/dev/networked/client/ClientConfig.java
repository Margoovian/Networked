package dev.networked.client;

import net.neoforged.neoforge.common.ModConfigSpec;

public final class ClientConfig {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    public static final ModConfigSpec.BooleanValue PREDICT_PICKUPS = BUILDER
            .comment("Show dropped items as picked up before the server confirms it.")
            .define("predictPickups", true);

    static final ModConfigSpec SPEC = BUILDER.build();

    private ClientConfig() {}
}
