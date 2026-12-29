package dev.networked.selftest;

import com.electronwill.nightconfig.core.file.FileWatcher;
import java.util.List;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterGameTestsEvent;
import net.minecraftforge.event.server.ServerAboutToStartEvent;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.fml.loading.FMLEnvironment;
import net.minecraftforge.fml.loading.FMLPaths;

/** Starts the tests chosen with the system property {@code networked.selftest}, and registers the game tests. */
@Mod("networkedselftest")
public final class SelfTestMod {
    private static final String SERVER_MOD = "networked_server";

    public SelfTestMod() {
        EchoPayload.register();
        FMLJavaModLoadingContext.get().getModEventBus().addListener(SelfTestMod::registerGameTests);
        MinecraftForge.EVENT_BUS.addListener(SelfTestMod::stopReloadingSettings);

        String test = System.getProperty("networked.selftest", "");
        boolean needsActionStage = test.equals("actions") || test.equals("dedicated");

        if (needsActionStage && ModList.get().isLoaded(SERVER_MOD)) {
            MinecraftForge.EVENT_BUS.register(ActionStage.get());
        }

        if (test.equals("dedicated")) {
            MinecraftForge.EVENT_BUS.register(new Bots());
            MinecraftForge.EVENT_BUS.register(new PackTests());
        }

        if (FMLEnvironment.dist.isClient()) {
            registerClientTest(test);
        }
    }

    private static void registerGameTests(RegisterGameTestsEvent event) {
        testsForOtherMods().forEach(event::register);
    }

    /**
     * Forge saves a setting to its file as soon as a test changes it, and then reads the file again on another thread.
     * By then the test may have changed the setting once more, and would get the old value back.
     */
    private static void stopReloadingSettings(ServerAboutToStartEvent event) {
        FileWatcher.defaultInstance().removeWatch(FMLPaths.CONFIGDIR.get().resolve(SERVER_MOD + "-common.toml"));
    }

    /** The guest runs without the server jar, so only the chosen test's classes may be loaded. */
    private static void registerClientTest(String test) {
        switch (test) {
            case "mining" -> MinecraftForge.EVENT_BUS.register(new ClientMiningTest());
            case "actions" -> {
                ActionTest actions = new ActionTest();
                EchoPayload.onReport = actions::onReport;
                MinecraftForge.EVENT_BUS.register(actions);
            }
            case "race-host" -> {
                MinecraftForge.EVENT_BUS.register(new RaceHost());
                MinecraftForge.EVENT_BUS.register(new RaceView());
            }
            case "race-guest" -> {
                MinecraftForge.EVENT_BUS.register(new RaceGuest());
                MinecraftForge.EVENT_BUS.register(new RaceView());
            }
            default -> {}
        }
    }

    /** Tests that only make sense, and only load, together with another mod. */
    static List<Class<?>> testsForOtherMods() {
        ModList mods = ModList.get();
        boolean canTestUltimine = mods.isLoaded(SERVER_MOD) && mods.isLoaded("ftbultimine");

        return canTestUltimine ? List.of(UltimineTests.class) : List.of();
    }
}
