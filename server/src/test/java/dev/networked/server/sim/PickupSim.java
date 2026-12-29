package dev.networked.server.sim;

import static dev.networked.server.sim.VirtualTime.MS;

import dev.networked.common.protocol.ClaimStatus;
import dev.networked.server.claims.ClaimTable;
import dev.networked.server.sim.Scenario.Mode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

/**
 * Plays one {@link Scenario} on virtual time. Only {@link ClaimTable} is the mod's real code. The server around it and
 * the clients are models of docs/DESIGN.md, so a green run says the design works, not that the mod follows it.
 *
 * <p>Copied from vanilla: packets wait in a first-in, first-out queue that is not touched during a tick. In a tick,
 * items count down their delay and hoppers act first, then players pick things up in the order they joined, then
 * everything is sent.
 *
 * <p>Simplified: the world is a line. An item is one thing, not a stack. Inventories never fill up. All of a tick's
 * work happens before the interesting part, and the queue then drains in no time. Clients act 20 times a second, answer
 * packets instantly and see others where the last packet put them, without the usual smoothing. Nobody disconnects,
 * cheats or loses a packet.
 */
final class PickupSim {
    /** Half a player, plus the block vanilla adds around it, plus half an item. */
    private static final double TOUCH = 0.3 + 1.0 + 0.125;
    private static final long VISIBLE_LONG_ENOUGH = 40 * 50 * MS;
    private static final long BACK_OFF = 500 * MS;
    private static final long CLIENTS_STOP = 8_000 * MS;
    private static final long END = 11_000 * MS;
    private static final int NOBODY = -1;
    private static final int GONE = -2;

    private final Scenario scenario;
    private final VirtualTime time = new VirtualTime();
    private final ClaimTable table = new ClaimTable();
    private final ArrayDeque<Runnable> mainThreadQueue = new ArrayDeque<>();
    private final List<Client> clients = new ArrayList<>();
    private final List<Item> items = new ArrayList<>();
    private boolean inTick;
    private int ticks;

    /** Grants that ended in REVOKED because the item had already gone when the claim arrived. */
    int staleGrants;
    /** Denials although the item was free and really within reach. */
    int wrongDenials;

    PickupSim(Scenario scenario) {
        this.scenario = scenario;
        Random random = new Random(scenario.seed() ^ 0x5DEECE66DL);
        scenario.items().forEach(drop -> this.items.add(new Item(this.items.size(), drop)));
        scenario.players().forEach(walker -> this.clients.add(new Client(this.clients.size(), walker, random)));
        this.clients.forEach(client -> this.time.at((long) (random.nextDouble() * 50 * MS), client::tick));
        for (Item item : this.items) {
            if (!item.exists) {
                this.time.at(item.drop.spawnMillis() * MS, () -> this.onMainThread(() -> this.spawn(item)));
            }
        }
        long period = Math.max(50, scenario.tickWorkMillis()) * MS;
        this.time.at((long) (random.nextDouble() * period), this::startTick);
    }

    PickupSim run() {
        this.time.runUntil(END);
        this.checkInvariants();
        return this;
    }

    Client client(int index) {
        return this.clients.get(index);
    }

    List<Client> clients() {
        return this.clients;
    }

    int owner(int item) {
        return this.items.get(item).owner;
    }

    // ---- Server, main thread ----

    private void startTick() {
        this.publish();
        this.inTick = true;
        long next = this.time.now() + 50 * MS;
        this.time.at(this.time.now() + this.scenario.tickWorkMillis() * MS, () -> this.finishTick(next));
    }

    private void finishTick(long next) {
        if (++this.ticks % 2 == 0) { // Vanilla sends player positions every second tick
            for (Client mover : this.clients) {
                double x = mover.serverX;
                this.broadcast(client -> client.seenX[mover.index] = x);
            }
        }
        for (Item item : this.items) {
            if (item.exists) {
                this.tickItem(item);
            }
        }
        if (this.scenario.mode() != Mode.ASK) {
            for (Client player : this.clients) {
                for (Item item : this.items) {
                    UUID holder = this.table.holder(item.id);
                    if (item.exists && item.delayTicks == 0 && item.touches(player.serverX) && (holder == null || holder.equals(player.uuid))) {
                        this.remove(item, player.index);
                    }
                }
            }
        }
        this.inTick = false;
        while (!this.mainThreadQueue.isEmpty()) {
            this.mainThreadQueue.poll().run();
        }
        this.time.at(next, this::startTick);
    }

    private void tickItem(Item item) {
        if (item.delayTicks > 0) {
            item.delayTicks--;
        }
        if (this.time.now() / MS >= item.drop.burnsAtMillis()) {
            this.remove(item, GONE);
        } else if (this.time.now() / MS >= item.drop.hopperFromMillis() && this.table.holder(item.id) == null) {
            this.remove(item, GONE); // Hoppers ignore the pickup delay
        }
    }

    private void onMainThread(Runnable task) {
        if (this.inTick) {
            this.mainThreadQueue.add(task);
        } else {
            task.run();
        }
    }

    private void publish() {
        Map<Integer, ClaimTable.Item> publishedItems = new HashMap<>();
        for (Item item : this.items) {
            if (item.exists) {
                if (item.pickableAt == Long.MAX_VALUE) {
                    item.pickableAt = this.time.now() + item.delayTicks * 50 * MS;
                }
                publishedItems.put(item.id, new ClaimTable.Item(item.id, "world", item.drop.x(), 0, 0, item.pickableAt, null));
            }
        }
        Map<UUID, ClaimTable.PlayerSpot> spots = new HashMap<>();
        this.clients.forEach(client -> spots.put(client.uuid, new ClaimTable.PlayerSpot("world", client.serverX, 0, 0)));
        this.table.publish(publishedItems, spots, this.time.now());
    }

    private void spawn(Item item) {
        item.exists = true;
        this.broadcast(client -> {
            client.views[item.id].exists = true;
            client.views[item.id].visibleSince = this.time.now();
        });
    }

    /** The item leaves the ground, for good. The new owner's slot update travels with the news. */
    private void remove(Item item, int owner) {
        this.require(item.exists, "item handed out twice");
        this.require(owner == GONE || item.grantedTo == NOBODY || item.grantedTo == owner, "a claimed item went to someone else");
        item.exists = false;
        item.owner = owner;
        this.broadcast(client -> client.onItemGone(item.id, owner));
        if (this.scenario.forgetAtOnce()) {
            if (owner != GONE) {
                this.table.markTaken(item.id, this.clients.get(owner).uuid, this.time.now());
            }
            this.table.markGone(item.id);
        }
    }

    private void commit(Client player, Item item, boolean wasGone) {
        ClaimStatus status = ClaimStatus.REVOKED;
        if (item.owner == player.index) {
            status = ClaimStatus.COMMITTED;
        } else if (item.exists && this.time.now() >= item.pickableAt && item.touches(player.serverX)) {
            this.remove(item, player.index);
            status = ClaimStatus.COMMITTED;
        } else if (wasGone) {
            this.staleGrants++;
        }
        player.answer(item, status, 0);
        if (this.scenario.mode() == Mode.ASK && item.exists) {
            this.broadcast(client -> client.views[item.id].yielded = false); // The winner had left. Start over.
        }
        this.table.release(item.id, player.uuid);
        if (item.grantedTo == player.index) {
            item.grantedTo = NOBODY;
        }
    }

    // ---- Server, network thread ----

    private void onClaim(Client player, Item item) {
        ClaimTable.Decision decision = this.table.claim(player.uuid, item.id, this.time.now());
        if (decision.status() == ClaimStatus.GRANTED) {
            this.require(item.grantedTo == NOBODY, "granted to two players at once");
            this.require(this.time.now() >= item.pickableAt, "granted too early");
            item.grantedTo = player.index;
            boolean wasGone = !item.exists;
            player.answer(item, ClaimStatus.GRANTED, 0);
            this.onMainThread(() -> this.commit(player, item, wasGone));
        } else if (decision.status() == ClaimStatus.DENIED && item.owner == player.index) {
            player.answer(item, ClaimStatus.COMMITTED, 0);
        } else {
            if (decision.status() == ClaimStatus.DENIED && item.exists && item.grantedTo == NOBODY && item.pickableAt != Long.MAX_VALUE) {
                this.wrongDenials++;
            }
            player.answer(item, decision.status(), decision.retryAfterMillis());
        }
    }

    private void onAsk(Client asker, Item item) {
        if (!item.exists) {
            asker.answer(item, ClaimStatus.DENIED, 0);
        } else if (this.time.now() < item.pickableAt) {
            asker.answer(item, ClaimStatus.TOO_EARLY, 50);
        } else {
            for (Client other : this.clients) {
                if (other != asker) {
                    other.down.send(() -> other.onAsked(asker, item));
                }
            }
        }
    }

    private interface Packet {
        void arriveAt(Client client);
    }

    private void broadcast(Packet packet) {
        this.clients.forEach(client -> client.down.send(() -> packet.arriveAt(client)));
    }

    // ---- Clients ----

    /** What one client believes about one item, and when it found out. Times are -1 until they happen. */
    static final class View {
        boolean exists;
        long visibleSince;
        /** Shown in the inventory without the server having confirmed it. */
        boolean overlay;
        boolean owned;
        boolean waiting;
        long retryAt;
        /** Ask mode: gave way to someone else, and the number of others who gave way to us. */
        boolean yielded;
        int yes;

        long touchedAt = -1;
        long resultAt = -1;
        long truthAt = -1;
        int takenBack;

        void show(long now) {
            this.overlay = true;
            this.resultAt = this.resultAt < 0 ? now : this.resultAt;
        }

        void undo() {
            this.takenBack += this.overlay ? 1 : 0;
            this.overlay = false;
        }

        /** The server's word on who has it. Only a change of mind moves the time. */
        void learn(boolean mine, long now) {
            if (this.touchedAt >= 0 && (this.truthAt < 0 || this.owned != mine)) {
                this.truthAt = now;
                this.resultAt = this.resultAt < 0 ? now : this.resultAt;
            }
            this.owned |= mine;
        }
    }

    final class Client {
        final int index;
        final UUID uuid;
        final View[] views;
        private final Scenario.Walker walker;
        private final VirtualTime.Link up;
        private final VirtualTime.Link down;
        private final double[] seenX;
        private double x;
        private double serverX;
        private int claims;
        private int finalAnswers;

        Client(int index, Scenario.Walker walker, Random random) {
            this.index = index;
            this.uuid = new UUID(0, index);
            this.walker = walker;
            this.up = PickupSim.this.time.new Link(walker.pingMillis(), PickupSim.this.scenario.jitterMillis(), random);
            this.down = PickupSim.this.time.new Link(walker.pingMillis(), PickupSim.this.scenario.jitterMillis(), random);
            this.x = this.serverX = walker.from();
            this.seenX = PickupSim.this.scenario.players().stream().mapToDouble(Scenario.Walker::from).toArray();
            this.views = PickupSim.this.items.stream().map(item -> {
                View view = new View();
                view.exists = item.exists;
                view.visibleSince = -VISIBLE_LONG_ENOUGH;
                return view;
            }).toArray(View[]::new);
        }

        private void tick() {
            long now = PickupSim.this.time.now();
            double newX = this.walker.xAt((double) now / MS);
            if (newX != this.x) {
                this.x = newX;
                this.up.send(() -> PickupSim.this.onMainThread(() -> this.serverX = newX));
            }
            for (Item item : PickupSim.this.items) {
                View view = this.views[item.id];
                if (view.exists && item.touches(this.x)) {
                    this.touch(item, view, now);
                }
            }
            if (now + 50 * MS < CLIENTS_STOP) {
                PickupSim.this.time.at(now + 50 * MS, this::tick);
            }
        }

        private void touch(Item item, View view, long now) {
            view.touchedAt = view.touchedAt < 0 ? now : view.touchedAt;
            if (view.yielded) {
                view.learn(false, now);
            }
            Mode mode = PickupSim.this.scenario.mode();
            if (mode == Mode.VANILLA || mode == Mode.NETWORKED && !this.walker.hasMod() || view.waiting || view.yielded || now < view.retryAt) {
                return;
            }
            view.waiting = true;
            this.claims++;
            if (!this.contested(item) && now - view.visibleSince >= VISIBLE_LONG_ENOUGH) {
                view.show(now);
            }
            if (mode == Mode.NETWORKED) {
                this.up.send(() -> PickupSim.this.onClaim(this, item));
            } else {
                view.yes = 0;
                if (PickupSim.this.clients.size() > 1) {
                    this.up.send(() -> PickupSim.this.onAsk(this, item));
                }
                this.takeIfEveryoneAgrees(item, view);
            }
        }

        private boolean contested(Item item) {
            for (int i = 0; i < this.seenX.length; i++) {
                if (i != this.index && Math.abs(this.seenX[i] - item.drop.x()) <= PickupSim.this.scenario.contestedRadius()) {
                    return true;
                }
            }
            return false;
        }

        private void answer(Item item, ClaimStatus status, int retryAfterMillis) {
            this.down.send(() -> this.onAnswer(item, status, retryAfterMillis));
        }

        private void onAnswer(Item item, ClaimStatus status, int retryAfterMillis) {
            View view = this.views[item.id];
            long now = PickupSim.this.time.now();
            if (status == ClaimStatus.GRANTED) {
                view.show(now);
                return;
            }
            if (PickupSim.this.scenario.mode() == Mode.ASK && !view.waiting) {
                return; // Already gave way to someone else before the server refused
            }
            this.finalAnswers++;
            view.waiting = false;
            view.retryAt = now + (status == ClaimStatus.TOO_EARLY ? retryAfterMillis * MS : BACK_OFF);
            if (status == ClaimStatus.COMMITTED) {
                view.overlay = false;
                view.learn(true, now);
            } else {
                view.undo();
                if (status != ClaimStatus.TOO_EARLY) {
                    view.learn(false, now);
                }
            }
        }

        private void onItemGone(int id, int owner) {
            View view = this.views[id];
            view.exists = false;
            if (owner == this.index) {
                view.overlay = false;
            }
            view.learn(owner == this.index, PickupSim.this.time.now());
        }

        // Ask mode. If two players ask at the same time, the one who joined first has priority.

        private void onAsked(Client asker, Item item) {
            View view = this.views[item.id];
            boolean mine = view.waiting && this.index < asker.index;
            if (!mine && !view.yielded) {
                view.yielded = true;
                if (view.waiting) {
                    this.giveUp(view);
                }
            }
            this.up.send(() -> asker.down.send(() -> asker.onReply(item, !mine)));
        }

        private void onReply(Item item, boolean yes) {
            View view = this.views[item.id];
            if (!view.waiting) {
                return;
            }
            if (yes) {
                view.yes++;
                this.takeIfEveryoneAgrees(item, view);
            } else {
                view.yielded = true;
                this.giveUp(view);
            }
        }

        private void giveUp(View view) {
            view.waiting = false;
            this.finalAnswers++;
            view.undo();
            view.learn(false, PickupSim.this.time.now());
        }

        private void takeIfEveryoneAgrees(Item item, View view) {
            if (view.yes == PickupSim.this.clients.size() - 1) {
                view.show(PickupSim.this.time.now());
                this.up.send(() -> PickupSim.this.onMainThread(() -> PickupSim.this.commit(this, item, false)));
            }
        }
    }

    private static final class Item {
        final int id;
        final Scenario.Drop drop;
        boolean exists;
        int owner = NOBODY;
        int delayTicks;
        long pickableAt = Long.MAX_VALUE;
        int grantedTo = NOBODY;

        Item(int id, Scenario.Drop drop) {
            this.id = id;
            this.drop = drop;
            this.exists = drop.spawnMillis() == Scenario.LONG_AGO;
            this.delayTicks = drop.pickupDelayTicks();
        }

        boolean touches(double playerX) {
            return Math.abs(playerX - this.drop.x()) <= TOUCH;
        }
    }

    // ---- Checks ----

    private void checkInvariants() {
        for (Client client : this.clients) {
            this.require(client.claims == client.finalAnswers, client.claims + " claims but " + client.finalAnswers + " final answers");
        }
        for (Item item : this.items) {
            this.require(item.exists == (item.owner == NOBODY), "item both on the ground and taken, or neither");
            this.require(this.table.holder(item.id) == null, "claim never released");
            for (Client client : this.clients) {
                View view = client.views[item.id];
                this.require(view.owned == (item.owner == client.index), "client " + client.index + " is wrong about owning the item");
                this.require(!view.overlay && !view.waiting, "client " + client.index + " still has a prediction");
                this.require(view.exists == item.exists, "client " + client.index + " is wrong about the item being there");
                boolean hadTime = Math.max(client.walker.arrivesAtMillis() * MS, item.pickableAt) + 2_000 * MS < CLIENTS_STOP;
                boolean ready = item.delayTicks == 0 || this.scenario.mode() == Mode.ASK;
                this.require(!(item.exists && ready && hadTime && item.touches(client.x)), "client " + client.index + " stands on an item nobody gets");
            }
        }
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message + " in " + this.scenario);
        }
    }
}
