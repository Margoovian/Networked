package dev.networked.selftest;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

/** Starts the tests chosen with the system property {@code networked.selftest}, and registers the game tests. */
@Mod("networkedselftest")
public final class SelfTestMod {
    private static final String SERVER_MOD = "networked_server";

    public SelfTestMod(IEventBus modBus, Dist dist) {
        modBus.addListener(EchoPayload::register);

        if (ModList.get().isLoaded(SERVER_MOD)) {
            modBus.addListener(GameTests::registerFunctions);
        }

        // Clients are told about all tests, and the guest of the race would not know them.
        if (dist.isDedicatedServer()) {
            modBus.addListener(GameTests::registerTests);
        }

        String test = System.getProperty("networked.selftest", "");
        boolean needsActionStage = test.equals("actions") || test.equals("dedicated");

        if (needsActionStage && ModList.get().isLoaded(SERVER_MOD)) {
            NeoForge.EVENT_BUS.register(ActionStage.get());
        }

        if (test.equals("dedicated")) {
            NeoForge.EVENT_BUS.register(new Bots());
            NeoForge.EVENT_BUS.register(new PackTests());
        }

        if (dist.isClient()) {
            registerClientTest(test);
        }
    }

    /** The guest runs without the server jar, so only the chosen test's classes may be loaded. */
    private static void registerClientTest(String test) {
        switch (test) {
            case "mining" -> NeoForge.EVENT_BUS.register(new ClientMiningTest());
            case "actions" -> {
                ActionTest actions = new ActionTest();
                EchoPayload.onReport = actions::onReport;
                NeoForge.EVENT_BUS.register(actions);
            }
            case "race-host" -> {
                NeoForge.EVENT_BUS.register(new RaceHost());
                NeoForge.EVENT_BUS.register(new RaceView());
            }
            case "race-guest" -> {
                NeoForge.EVENT_BUS.register(new RaceGuest());
                NeoForge.EVENT_BUS.register(new RaceView());
            }
            default -> {}
        }
    }
}
