package dev.networked.selftest;

import com.mojang.logging.LogUtils;
import java.nio.file.Path;
import net.minecraft.client.InactivityFpsLimit;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.AccessibilityOnboardingScreen;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.sounds.SoundSource;
import org.slf4j.Logger;

/** What both racing games share: the clock, a quiet window, and a guaranteed exit. */
final class RaceProcess {
    static final Logger LOGGER = LogUtils.getLogger();

    /** Not "localhost", which can mean the IPv6 address in one game and the IPv4 address in the other. */
    static final String ADDRESS = "127.0.0.1";

    static final int PORT = 25599;

    /** Where the two processes leave files for each other. Emptied before each run. */
    static final Path DIRECTORY = Path.of(System.getProperty("networked.race.dir", "race"));

    static final Path HOST_READY = DIRECTORY.resolve("host-ready");

    /** Exists during vanilla rounds, in which both clients must not predict either. */
    static final Path VANILLA_ROUND = DIRECTORY.resolve("vanilla-round");

    private static final int HARD_LIMIT_MILLIS = Integer.getInteger("networked.limit", 240) * 1_000;

    private RaceProcess() {}

    /** Microseconds of wall time. Both processes are on one machine, so their times can be compared. */
    static long now() {
        return Clock.now();
    }

    /** Kills this game if it is still running after the limit, even if it hangs. */
    static void startWatchdog() {
        Thread watchdog = new Thread(RaceProcess::killAfterLimit, "race watchdog");
        watchdog.setDaemon(true);
        watchdog.start();
    }

    private static void killAfterLimit() {
        try {
            Thread.sleep(HARD_LIMIT_MILLIS);
        } catch (InterruptedException exception) {
            return;
        }

        LOGGER.error("NETWORKED_RACE FAIL: still running after {} ms, killing this game", HARD_LIMIT_MILLIS);
        Runtime.getRuntime().halt(2);
    }

    static void quiet(Minecraft minecraft) {
        minecraft.options.pauseOnLostFocus = false;
        minecraft.options.getSoundSourceOptionInstance(SoundSource.MASTER).set(0.0);
        minecraft.options.enableVsync().set(false);
        minecraft.options.framerateLimit().set(120);
        // Without this the game counts as idle after a minute and draws only 30 frames per second.
        minecraft.options.inactivityFpsLimit().set(InactivityFpsLimit.MINIMIZED);
        minecraft.options.renderDistance().set(4);
    }

    static boolean atTitle(Minecraft minecraft) {
        if (minecraft.gui.overlay() != null) {
            return false;
        }

        return minecraft.gui.screen() instanceof TitleScreen || minecraft.gui.screen() instanceof AccessibilityOnboardingScreen;
    }

    /** An open chat keeps the real mouse and keyboard out of the test, and does not pause the game. */
    static void keepChatOpen(Minecraft minecraft) {
        if (!(minecraft.gui.screen() instanceof ChatScreen)) {
            minecraft.gui.setScreen(new ChatScreen("", false));
        }
    }

    /** Closes the game normally. A failed game exits with code 1, which also fails the Gradle task. */
    static void stop(Minecraft minecraft, boolean failed) {
        if (failed) {
            Runtime.getRuntime().addShutdownHook(new Thread(() -> Runtime.getRuntime().halt(1)));
        }

        minecraft.stop();
    }
}
