package dev.networked.selftest;

import net.minecraft.client.Minecraft;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.LevelSettings;
import net.minecraft.world.level.LevelSettings.DifficultySettings;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;

/** The flat and empty singleplayer world that the client tests run in. */
final class TestWorld {
    private TestWorld() {}

    static void create(Minecraft minecraft, String name) {
        NeoForge.EVENT_BUS.addListener(TestWorld::onServerStarting);

        DifficultySettings difficulty = new DifficultySettings(Difficulty.PEACEFUL, false, false);
        LevelSettings settings = new LevelSettings("Networked " + name, GameType.SURVIVAL, difficulty, true, WorldDataConfiguration.DEFAULT);

        minecraft.createWorldOpenFlows().createFreshLevel(
                name + "-" + System.currentTimeMillis(),
                settings,
                new WorldOptions(0L, false, false),
                TestWorld::flatWorld,
                minecraft.gui.screen());
    }

    private static WorldDimensions flatWorld(HolderLookup.Provider registries) {
        return registries.lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(WorldPresets.FLAT).value().createWorldDimensions();
    }

    private static void onServerStarting(ServerStartingEvent event) {
        MinecraftServer server = event.getServer();
        server.getGameRules().set(GameRules.SPAWN_MOBS, false, server);
    }
}
