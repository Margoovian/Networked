package dev.networked.client.claims;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * Random play against a small model of the server: claims are answered on arrival, everything else waits for a tick,
 * and only slots that differ from what the server thinks the client shows are sent. When all messages have arrived,
 * the client must show exactly what the server has.
 */
class OverlaySimulationTest {
    private static final int RUNS = 20_000;
    private static final int STEPS_PER_RUN = 60;

    /** Fewer than this would mean the runs hardly test anything. */
    private static final int MIN_PREDICTED = 50_000;

    /** Slots 0 to 4 are played with. The rest of the main inventory is full. */
    private static final int PLAYED_SLOTS = 5;

    private static final int ARMOR = 38;

    private final TestSlots client = new TestSlots();
    private final Overlay<Character> overlay = new Overlay<>(this.client);
    private final Set<Integer> openClaims = new HashSet<>();
    private int clientState;
    private int resyncsUnderWay;

    private final TestSlots server = new TestSlots();

    /** What the server thinks the client shows. */
    private final TestSlots remote = new TestSlots();

    private int serverState;

    private final ArrayDeque<Runnable> toServer = new ArrayDeque<>();
    private final ArrayDeque<Runnable> serverTasks = new ArrayDeque<>();
    private final ArrayDeque<Runnable> toClient = new ArrayDeque<>();

    private final Random random = new Random();
    private int predicted;

    OverlaySimulationTest() {
        this.client.overlay = this.overlay;

        // Leaves little room, so that slots are shared and the inventory fills up.
        for (TestSlots slots : new TestSlots[] {this.client, this.server, this.remote}) {
            slots.fill('x', PLAYED_SLOTS, Overlay.MAIN_SLOTS);
            slots.set(1, 'a', 3);
        }
    }

    @Test
    void endsWithTheServersInventory() {
        int totalPredicted = 0;

        for (int seed = 0; seed < RUNS; seed++) {
            // Vanilla itself goes wrong when a drop crosses the update caused by an earlier click or use, so these
            // are not mixed.
            boolean drops = seed % 2 == 0;

            OverlaySimulationTest run = new OverlaySimulationTest();
            run.play(drops, seed);
            totalPredicted += run.predicted;
        }

        assertTrue(totalPredicted > MIN_PREDICTED, "predicted only " + totalPredicted);
    }

    /** @param drops whether the player drops items in this run, instead of clicking and equipping */
    private void play(boolean drops, int seed) {
        this.random.setSeed(seed);

        for (int step = 0; step < STEPS_PER_RUN; step++) {
            this.playStep(drops, step);
            assertTrue(this.overlay.total() <= this.client.total());
        }

        while (this.anythingUnderWay()) {
            this.deliver(this.toServer);
            this.tick();
            this.deliver(this.toClient);
        }

        assertEquals(this.server.toString(), this.client.toString(), "seed " + seed);
        assertEquals(0, this.overlay.total(), "seed " + seed);
    }

    private void playStep(boolean drops, int step) {
        // Clicks are the actions from 5 up, so runs with drops never get there.
        int actions = drops ? 5 : 7;

        switch (this.random.nextInt(actions)) {
            case 0 -> this.claim(step, !drops);
            case 1 -> this.deliver(this.toServer);
            case 2 -> this.deliver(this.toClient);
            case 3 -> this.tick();
            case 4 -> {
                if (drops) {
                    this.drop(this.randomSlot());
                } else {
                    this.equip(this.randomSlot());
                }
            }
            default -> this.click(this.randomSlot(), this.randomSlot());
        }
    }

    private int randomSlot() {
        return this.random.nextInt(PLAYED_SLOTS);
    }

    private boolean anythingUnderWay() {
        return !this.toServer.isEmpty() || !this.serverTasks.isEmpty() || !this.toClient.isEmpty();
    }

    /** Lets one to four messages arrive. */
    private void deliver(ArrayDeque<Runnable> messages) {
        int count = 1 + this.random.nextInt(4);

        for (int i = 0; i < count && !messages.isEmpty(); i++) {
            messages.poll().run();
        }
    }

    private void tick() {
        while (!this.serverTasks.isEmpty()) {
            this.serverTasks.poll().run();
        }

        this.broadcast();
    }

    // Client

    private void claim(int id, boolean mayTimeOut) {
        char item = "abC".charAt(this.random.nextInt(3));
        int amount = item == 'C' ? 1 : 1 + this.random.nextInt(6);
        this.openClaims.add(id);

        boolean predictAtOnce = this.random.nextInt(4) != 0;

        if (predictAtOnce) {
            this.predicted += this.overlay.add(id, item, amount);
        }

        this.toServer.add(() -> this.answer(id, item, amount));

        if (mayTimeOut && this.random.nextInt(5) == 0) {
            this.end(id);
        }
    }

    private void end(int id) {
        boolean wasOpen = this.openClaims.remove(id);

        if (wasOpen && this.overlay.remove(id)) {
            this.resync();
        }
    }

    private void drop(int slot) {
        takeOne(this.client, slot);
        this.overlay.trim();

        this.sendForNextTick(() -> {
            takeOne(this.server, slot);
            this.remote.set(slot, this.server.items[slot], this.server.counts[slot]);
        });

        if (!this.openClaims.isEmpty() || this.resyncsUnderWay > 0) {
            this.resync();
        }
    }

    /** Equipable.swapWithEquipmentSlot, run by both sides. It writes to the lists directly, so no setItem. */
    private void equip(int slot) {
        if (!this.client.holds(slot, 'C')) {
            return;
        }

        this.swap(this.client, slot);
        this.overlay.trim();

        this.sendForNextTick(() -> {
            if (this.server.holds(slot, 'C')) {
                this.swap(this.server, slot);
                // As in ServerPlayerGameMode.useItem.
                this.sendAll();
            }
        });
    }

    private void swap(TestSlots slots, int slot) {
        boolean alreadyWorn = slots.holds(ARMOR, 'C');

        if (alreadyWorn) {
            return;
        }

        slots.items[ARMOR] = 'C';
        slots.counts[ARMOR] = 1;
        slots.items[slot] = 0;
        slots.counts[slot] = 0;
    }

    private void click(int from, int to) {
        TestSlots before = copy(this.client);
        boolean touched = this.overlay.click(() -> this.client.moveHalf(from, to));
        TestSlots after = copy(this.client);
        int stateAtClick = this.clientState;

        this.sendForNextTick(() -> this.handleClick(from, to, before, after, stateAtClick));

        if (touched) {
            this.resync();
        }
    }

    private void resync() {
        this.resyncsUnderWay++;

        this.sendForNextTick(() -> {
            this.sendAll();
            this.toClient.add(() -> this.resyncsUnderWay--);
        });
    }

    /** Sends a message that the server handles in the first tick after it arrives. */
    private void sendForNextTick(Runnable task) {
        this.toServer.add(() -> this.serverTasks.add(task));
    }

    // Server

    /** @param before what the client showed before the click. The packet lists the slots that differ in {@code after}. */
    private void handleClick(int from, int to, TestSlots before, TestSlots after, int stateAtClick) {
        this.server.moveHalf(from, to);

        for (int slot = 0; slot < TestSlots.SIZE; slot++) {
            if (!before.sameSlot(after, slot)) {
                this.remote.set(slot, after.items[slot], after.counts[slot]);
            }
        }

        if (stateAtClick != this.serverState) {
            this.sendAll();
        } else {
            this.broadcast();
        }
    }

    private void answer(int id, char item, int amount) {
        boolean denied = this.random.nextInt(3) == 0;

        if (denied) {
            this.toClient.add(() -> this.end(id));
            return;
        }

        this.serverTasks.add(() -> {
            this.handOver(id, item, amount);
            this.broadcast();
            this.toClient.add(() -> this.end(id));
        });
    }

    private void handOver(int id, char item, int amount) {
        switch (this.random.nextInt(4)) {
            case 0 -> {
                // Revoked.
            }
            case 1 -> this.giveSomewhere(item, amount);
            case 2 -> new Overlay<>(this.server).add(id, item, 1 + this.random.nextInt(amount));
            default -> new Overlay<>(this.server).add(id, item, amount);
        }
    }

    private void giveSomewhere(char item, int amount) {
        for (int slot = PLAYED_SLOTS - 1; slot >= 0; slot--) {
            if (this.server.counts[slot] == 0) {
                this.server.set(slot, item, amount);
                return;
            }
        }
    }

    private void broadcast() {
        for (int slot = 0; slot < TestSlots.SIZE; slot++) {
            if (!this.server.sameSlot(this.remote, slot)) {
                this.send(slot);
            }
        }
    }

    private void sendAll() {
        for (int slot = 0; slot < TestSlots.SIZE; slot++) {
            this.send(slot);
        }
    }

    private void send(int slot) {
        char item = this.server.items[slot];
        int count = this.server.counts[slot];

        this.serverState++;
        int state = this.serverState;

        this.remote.set(slot, item, count);

        this.toClient.add(() -> {
            this.client.set(slot, item, count);
            this.clientState = state;
        });
    }

    private static void takeOne(TestSlots slots, int slot) {
        if (slots.counts[slot] > 0) {
            slots.counts[slot]--;
        }
    }

    private static TestSlots copy(TestSlots slots) {
        TestSlots copy = new TestSlots();
        System.arraycopy(slots.items, 0, copy.items, 0, TestSlots.SIZE);
        System.arraycopy(slots.counts, 0, copy.counts, 0, TestSlots.SIZE);
        return copy;
    }
}
