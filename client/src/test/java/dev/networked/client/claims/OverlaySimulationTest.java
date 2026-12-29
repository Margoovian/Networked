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
    private final TestSlots client = new TestSlots();
    private final Overlay<Character> overlay = new Overlay<>(this.client);
    private final Set<Integer> openClaims = new HashSet<>();
    private int clientState;
    private int resyncsUnderWay;

    private final TestSlots server = new TestSlots();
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
            slots.fill('x', 5, 36);
            slots.set(1, 'a', 3);
        }
    }

    @Test
    void endsWithTheServersInventory() {
        int predicted = 0;
        for (int seed = 0; seed < 20_000; seed++) {
            OverlaySimulationTest run = new OverlaySimulationTest();
            // Vanilla itself goes wrong when a drop crosses the update caused by an earlier click or use, so these
            // are not mixed.
            run.play(seed % 2 == 0, seed);
            predicted += run.predicted;
        }
        assertTrue(predicted > 50_000, "predicted only " + predicted);
    }

    private void play(boolean drops, int seed) {
        this.random.setSeed(seed);
        for (int step = 0; step < 60; step++) {
            switch (this.random.nextInt(drops ? 5 : 7)) {
                case 0 -> this.claim(step, !drops);
                case 1 -> this.deliver(this.toServer);
                case 2 -> this.deliver(this.toClient);
                case 3 -> this.tick();
                case 4 -> {
                    if (drops) {
                        this.drop(this.random.nextInt(5));
                    } else {
                        this.equip(this.random.nextInt(5));
                    }
                }
                default -> this.click(this.random.nextInt(5), this.random.nextInt(5));
            }
            assertTrue(this.overlay.total() <= this.client.total());
        }
        while (!this.toServer.isEmpty() || !this.serverTasks.isEmpty() || !this.toClient.isEmpty()) {
            this.deliver(this.toServer);
            this.tick();
            this.deliver(this.toClient);
        }
        assertEquals(this.server.toString(), this.client.toString(), "seed " + seed);
        assertEquals(0, this.overlay.total(), "seed " + seed);
    }

    private void deliver(ArrayDeque<Runnable> messages) {
        for (int i = this.random.nextInt(4); i >= 0 && !messages.isEmpty(); i--) {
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
        if (this.random.nextInt(4) != 0) {
            this.predicted += this.overlay.add(id, item, amount);
        }
        this.toServer.add(() -> this.answer(id, item, amount));
        if (mayTimeOut && this.random.nextInt(5) == 0) {
            this.end(id);
        }
    }

    private void end(int id) {
        if (this.openClaims.remove(id)) {
            if (this.overlay.remove(id)) {
                this.resync();
            }
        }
    }

    private void drop(int slot) {
        if (this.client.counts[slot] > 0) {
            this.client.counts[slot]--;
        }
        this.overlay.trim();
        this.toServer.add(() -> this.serverTasks.add(() -> {
            if (this.server.counts[slot] > 0) {
                this.server.counts[slot]--;
            }
            this.remote.set(slot, this.server.items[slot], this.server.counts[slot]);
        }));
        if (!this.openClaims.isEmpty() || this.resyncsUnderWay > 0) {
            this.resync();
        }
    }

    private void use(int slot) {
        if (this.client.counts[slot] == 0) {
            return;
        }
        this.client.counts[slot]--;
        this.overlay.trim();
        this.toServer.add(() -> this.serverTasks.add(() -> {
            if (this.server.counts[slot] > 0) {
                this.server.counts[slot]--;
            }
            this.broadcast();
        }));
    }

    private static final int ARMOR = 38;

    /** Equipable.swapWithEquipmentSlot, run by both sides. It writes to the lists directly, so no setItem. */
    private void equip(int slot) {
        if (!this.client.holds(slot, 'C')) {
            return;
        }
        this.swap(this.client, slot);
        this.overlay.trim();
        this.toServer.add(() -> this.serverTasks.add(() -> {
            if (this.server.holds(slot, 'C')) {
                this.swap(this.server, slot);
                this.sendAll(); // As in ServerPlayerGameMode.useItem.
            }
        }));
    }

    private void swap(TestSlots slots, int slot) {
        if (slots.holds(ARMOR, 'C')) {
            return; // The same item is already worn.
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
        int state = this.clientState;
        this.toServer.add(() -> this.serverTasks.add(() -> {
            this.server.moveHalf(from, to);
            for (int slot = 0; slot < TestSlots.SIZE; slot++) {
                if (!before.sameSlot(after, slot)) {
                    this.remote.set(slot, after.items[slot], after.counts[slot]);
                }
            }
            if (state != this.serverState) {
                this.sendAll();
            } else {
                this.broadcast();
            }
        }));
        if (touched) {
            this.resync();
        }
    }

    private void resync() {
        this.resyncsUnderWay++;
        this.toServer.add(() -> this.serverTasks.add(() -> {
            this.sendAll();
            this.toClient.add(() -> this.resyncsUnderWay--);
        }));
    }

    // Server

    private void answer(int id, char item, int amount) {
        if (this.random.nextInt(3) == 0) {
            this.toClient.add(() -> this.end(id));
            return;
        }
        this.serverTasks.add(() -> {
            switch (this.random.nextInt(4)) {
                case 0 -> {} // Revoked.
                case 1 -> this.giveSomewhere(item, amount);
                case 2 -> new Overlay<>(this.server).add(id, item, 1 + this.random.nextInt(amount));
                default -> new Overlay<>(this.server).add(id, item, amount);
            }
            this.broadcast();
            this.toClient.add(() -> this.end(id));
        });
    }

    private void giveSomewhere(char item, int amount) {
        for (int slot = 4; slot >= 0; slot--) {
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
        int state = ++this.serverState;
        this.remote.set(slot, item, count);
        this.toClient.add(() -> {
            this.client.set(slot, item, count);
            this.clientState = state;
        });
    }

    private static TestSlots copy(TestSlots slots) {
        TestSlots copy = new TestSlots();
        System.arraycopy(slots.items, 0, copy.items, 0, TestSlots.SIZE);
        System.arraycopy(slots.counts, 0, copy.counts, 0, TestSlots.SIZE);
        return copy;
    }
}
