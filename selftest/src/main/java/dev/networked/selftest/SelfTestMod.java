package dev.networked.selftest;

import java.util.ArrayList;
import java.util.List;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterGameTestsEvent;

@Mod("networkedselftest")
public final class SelfTestMod {
    public SelfTestMod(IEventBus modBus, Dist dist) {
        modBus.addListener(EchoPayload::register);
        modBus.addListener((RegisterGameTestsEvent event) -> testsForOtherMods().forEach(event::register));
        String test = System.getProperty("networked.selftest", "");
        if ((test.equals("actions") || test.equals("dedicated")) && ModList.get().isLoaded("networked_server")) {
            NeoForge.EVENT_BUS.register(ActionStage.get());
        }
        if (test.equals("dedicated")) {
            NeoForge.EVENT_BUS.register(new Bots());
            NeoForge.EVENT_BUS.register(new PackTests());
        }
        if (!dist.isClient()) {
            return;
        }
        // The guest runs without the server jar, so only the chosen test's classes may be loaded.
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

    /** Tests that only make sense, and only load, together with another mod. */
    static List<Class<?>> testsForOtherMods() {
        List<Class<?>> tests = new ArrayList<>();
        if (ModList.get().isLoaded("networked_server")) {
            boolean ships = ModList.get().isLoaded("sable");
            boolean ultimine = ModList.get().isLoaded("ftbultimine");
            if (ships) {
                tests.add(ShipTests.class);
            }
            if (ultimine) {
                tests.add(UltimineTests.class);
            }
            if (ships && ModList.get().isLoaded("simulated")) {
                tests.add(AeronauticsTests.class);
            }
            if (ships && ultimine) {
                tests.add(ShipUltimineTests.class);
            }
        }
        return tests;
    }
}
