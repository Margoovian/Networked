package dev.networked.server.sim;

import static dev.networked.server.sim.VirtualTime.MILLISECOND;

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
 *
 * <p>The order of random draws and of scheduled events decides what each seed means.
 */
final class PickupSim {
    private static final int TICK_MILLIS = 50;
    private static final long TICK = TICK_MILLIS * MILLISECOND;
    /** Vanilla sends player positions every second tick. */
    private static final int TICKS_PER_POSITION_UPDATE = 2;

    /** Half a player, plus the block vanilla adds around it, plus half an item. */
    private static final double TOUCH_DISTANCE = 0.3 + 1.0 + 0.125;

    private static final long VISIBLE_LONG_ENOUGH = 40 * TICK;
    private static final long BACK_OFF = 500 * MILLISECOND;
    private static final int ASK_AGAIN_MILLIS = 50;

    private static final long CLIENTS_STOP = 8_000 * MILLISECOND;
    private static final long END = 11_000 * MILLISECOND;
    /** Whoever has stood on a free item for this long should have it. */
    private static final long TIME_TO_GET_ITEM = 2_000 * MILLISECOND;

    private static final int NOBODY = -1;
    private static final int GONE = -2;
    /** Stands in for the time an item can be picked up, until the server first publishes the item. */
    private static final long NOT_PUBLISHED = Long.MAX_VALUE;

    /** Keeps this class from drawing the same numbers as {@link Scenario}, which starts from the same seed. */
    private static final long SEED_SCRAMBLER = 0x5DEECE66DL;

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
        Random random = new Random(scenario.seed() ^ SEED_SCRAMBLER);

        // Clients look at the items when they are created, so the items come first.
        for (Scenario.Drop drop : scenario.items()) {
            this.items.add(new Item(this.items.size(), drop));
        }

        for (Scenario.Walker walker : scenario.players()) {
            this.clients.add(new Client(this.clients.size(), walker, random));
        }

        this.scheduleFirstEvents(random);
    }

    private void scheduleFirstEvents(Random random) {
        for (Client client : this.clients) {
            long firstClientTick = (long) (random.nextDouble() * TICK_MILLIS * MILLISECOND);
            this.time.at(firstClientTick, client::tick);
        }

        for (Item item : this.items) {
            if (!item.exists) {
                long spawnsAt = item.drop.spawnMillis() * MILLISECOND;
                this.time.at(spawnsAt, () -> this.onMainThread(() -> this.spawn(item)));
            }
        }

        long serverPeriod = Math.max(TICK_MILLIS, this.scenario.tickWorkMillis()) * MILLISECOND;
        long firstServerTick = (long) (random.nextDouble() * serverPeriod);
        this.time.at(firstServerTick, this::startTick);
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

        long now = this.time.now();
        long nextTick = now + TICK;
        long workDone = now + this.scenario.tickWorkMillis() * MILLISECOND;
        this.time.at(workDone, () -> this.finishTick(nextTick));
    }

    private void finishTick(long nextTick) {
        this.ticks++;

        if (this.ticks % TICKS_PER_POSITION_UPDATE == 0) {
            this.sendPlayerPositions();
        }

        for (Item item : this.items) {
            if (item.exists) {
                this.tickItem(item);
            }
        }

        if (this.scenario.mode() != Mode.ASK) {
            this.letPlayersPickUpItems();
        }

        this.inTick = false;

        while (!this.mainThreadQueue.isEmpty()) {
            this.mainThreadQueue.poll().run();
        }

        this.time.at(nextTick, this::startTick);
    }

    private void sendPlayerPositions() {
        for (Client mover : this.clients) {
            // Read now, not when the packet arrives.
            double sentX = mover.serverX;
            this.broadcast(client -> client.seenX[mover.index] = sentX);
        }
    }

    private void tickItem(Item item) {
        if (item.delayTicks > 0) {
            item.delayTicks--;
        }

        long nowMillis = this.time.now() / MILLISECOND;

        if (nowMillis >= item.drop.burnsAtMillis()) {
            this.remove(item, GONE);
        } else if (nowMillis >= item.drop.hopperFromMillis() && this.table.holder(item.id) == null) {
            // Hoppers ignore the pickup delay
            this.remove(item, GONE);
        }
    }

    private void letPlayersPickUpItems() {
        for (Client player : this.clients) {
            for (Item item : this.items) {
                if (this.canPickUp(player, item)) {
                    this.remove(item, player.index);
                }
            }
        }
    }

    private boolean canPickUp(Client player, Item item) {
        if (!item.exists || item.delayTicks != 0 || !item.touches(player.serverX)) {
            return false;
        }

        UUID holder = this.table.holder(item.id);
        return holder == null || holder.equals(player.uuid);
    }

    private void onMainThread(Runnable task) {
        if (this.inTick) {
            this.mainThreadQueue.add(task);
        } else {
            task.run();
        }
    }

    private void publish() {
        long now = this.time.now();
        Map<Integer, ClaimTable.Item> publishedItems = new HashMap<>();
        Map<UUID, ClaimTable.PlayerSpot> spots = new HashMap<>();

        for (Item item : this.items) {
            if (!item.exists) {
                continue;
            }

            if (item.pickableAt == NOT_PUBLISHED) {
                item.pickableAt = now + item.delayTicks * TICK;
            }

            publishedItems.put(item.id, new ClaimTable.Item(item.id, "world", item.drop.x(), 0, 0, item.pickableAt, null));
        }

        for (Client client : this.clients) {
            spots.put(client.uuid, new ClaimTable.PlayerSpot("world", client.serverX, 0, 0));
        }

        this.table.publish(publishedItems, spots, now);
    }

    private void spawn(Item item) {
        item.exists = true;

        this.broadcast(client -> {
            View view = client.views[item.id];
            view.exists = true;
            view.visibleSince = this.time.now();
        });
    }

    /** The item leaves the ground, for good. The new owner's slot update travels with the news. */
    private void remove(Item item, int owner) {
        boolean respectsClaim = owner == GONE || item.grantedTo == NOBODY || item.grantedTo == owner;
        this.require(item.exists, "item handed out twice");
        this.require(respectsClaim, "a claimed item went to someone else");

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

    /** Settles a claim against the real world. {@code wasGone} says whether the item had left when the claim arrived. */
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
            // The winner had left. Start over.
            this.broadcast(client -> client.views[item.id].yielded = false);
        }

        this.table.release(item.id, player.uuid);

        if (item.grantedTo == player.index) {
            item.grantedTo = NOBODY;
        }
    }

    // ---- Server, network thread ----

    private void onClaim(Client player, Item item) {
        ClaimTable.Decision decision = this.table.claim(player.uuid, item.id, this.time.now());
        ClaimStatus status = decision.status();

        if (status == ClaimStatus.GRANTED) {
            this.grant(player, item);
            return;
        }

        boolean denied = status == ClaimStatus.DENIED;

        if (denied && item.owner == player.index) {
            player.answer(item, ClaimStatus.COMMITTED, 0);
            return;
        }

        boolean free = item.exists && item.grantedTo == NOBODY && item.pickableAt != NOT_PUBLISHED;

        if (denied && free) {
            this.wrongDenials++;
        }

        player.answer(item, status, decision.retryAfterMillis());
    }

    private void grant(Client player, Item item) {
        this.require(item.grantedTo == NOBODY, "granted to two players at once");
        this.require(this.time.now() >= item.pickableAt, "granted too early");

        item.grantedTo = player.index;
        boolean wasGone = !item.exists;
        player.answer(item, ClaimStatus.GRANTED, 0);
        this.onMainThread(() -> this.commit(player, item, wasGone));
    }

    /** Ask mode. Passes the question on to everyone else. */
    private void onAsk(Client asker, Item item) {
        if (!item.exists) {
            asker.answer(item, ClaimStatus.DENIED, 0);
            return;
        }

        if (this.time.now() < item.pickableAt) {
            asker.answer(item, ClaimStatus.TOO_EARLY, ASK_AGAIN_MILLIS);
            return;
        }

        for (Client other : this.clients) {
            if (other != asker) {
                other.toClient.send(() -> other.onAsked(asker, item));
            }
        }
    }

    private interface Packet {
        void arriveAt(Client client);
    }

    private void broadcast(Packet packet) {
        for (Client client : this.clients) {
            client.toClient.send(() -> packet.arriveAt(client));
        }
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

        /** Ask mode: gave way to someone else. */
        boolean yielded;
        /** Ask mode: the number of others who gave way to us. */
        int yesCount;

        long touchedAt = -1;
        long resultAt = -1;
        long truthAt = -1;
        int takenBack;

        void show(long now) {
            this.overlay = true;
            this.noteFirstResult(now);
        }

        void undo() {
            if (this.overlay) {
                this.takenBack++;
            }

            this.overlay = false;
        }

        /** The server's word on who has it. Only a change of mind moves the time. */
        void learn(boolean mine, long now) {
            boolean touched = this.touchedAt >= 0;
            boolean isNews = this.truthAt < 0 || this.owned != mine;

            if (touched && isNews) {
                this.truthAt = now;
                this.noteFirstResult(now);
            }

            this.owned |= mine;
        }

        private void noteFirstResult(long now) {
            if (this.resultAt < 0) {
                this.resultAt = now;
            }
        }
    }

    /** One player's game, including where the server thinks that player is. */
    final class Client {
        final int index;
        final UUID uuid;
        final View[] views;

        private final Scenario.Walker walker;
        private final VirtualTime.Link toServer;
        private final VirtualTime.Link toClient;

        /** Where this client last saw each player. */
        private final double[] seenX;
        private double x;
        private double serverX;

        private int claims;
        private int finalAnswers;

        Client(int index, Scenario.Walker walker, Random random) {
            int pingMillis = walker.pingMillis();
            int jitterMillis = PickupSim.this.scenario.jitterMillis();

            this.index = index;
            this.uuid = new UUID(0, index);
            this.walker = walker;
            this.toServer = PickupSim.this.time.new Link(pingMillis, jitterMillis, random);
            this.toClient = PickupSim.this.time.new Link(pingMillis, jitterMillis, random);

            this.x = walker.from();
            this.serverX = walker.from();
            this.seenX = PickupSim.this.scenario.players().stream().mapToDouble(Scenario.Walker::from).toArray();
            this.views = PickupSim.this.items.stream().map(Item::firstView).toArray(View[]::new);
        }

        private void tick() {
            long now = PickupSim.this.time.now();
            this.move(now);

            for (Item item : PickupSim.this.items) {
                View view = this.views[item.id];

                if (view.exists && item.touches(this.x)) {
                    this.touch(item, view, now);
                }
            }

            long nextTick = now + TICK;

            if (nextTick < CLIENTS_STOP) {
                PickupSim.this.time.at(nextTick, this::tick);
            }
        }

        private void move(long now) {
            double newX = this.walker.xAt((double) now / MILLISECOND);

            if (newX != this.x) {
                this.x = newX;
                this.toServer.send(() -> PickupSim.this.onMainThread(() -> this.serverX = newX));
            }
        }

        private void touch(Item item, View view, long now) {
            if (view.touchedAt < 0) {
                view.touchedAt = now;
            }

            if (view.yielded) {
                view.learn(false, now);
            }

            Mode mode = PickupSim.this.scenario.mode();
            boolean neverClaims = mode == Mode.VANILLA || (mode == Mode.NETWORKED && !this.walker.hasMod());
            boolean notNow = view.waiting || view.yielded || now < view.retryAt;

            if (!neverClaims && !notNow) {
                this.claim(item, view, now);
            }
        }

        private void claim(Item item, View view, long now) {
            view.waiting = true;
            this.claims++;

            boolean visibleLongEnough = now - view.visibleSince >= VISIBLE_LONG_ENOUGH;

            if (visibleLongEnough && !this.contested(item)) {
                view.show(now);
            }

            if (PickupSim.this.scenario.mode() == Mode.NETWORKED) {
                this.toServer.send(() -> PickupSim.this.onClaim(this, item));
            } else {
                this.askEveryone(item, view);
            }
        }

        private boolean contested(Item item) {
            for (int i = 0; i < this.seenX.length; i++) {
                double distance = Math.abs(this.seenX[i] - item.drop.x());

                if (i != this.index && distance <= PickupSim.this.scenario.contestedRadius()) {
                    return true;
                }
            }

            return false;
        }

        private void answer(Item item, ClaimStatus status, int retryAfterMillis) {
            this.toClient.send(() -> this.onAnswer(item, status, retryAfterMillis));
        }

        private void onAnswer(Item item, ClaimStatus status, int retryAfterMillis) {
            View view = this.views[item.id];
            long now = PickupSim.this.time.now();

            if (status == ClaimStatus.GRANTED) {
                view.show(now);
                return;
            }

            if (PickupSim.this.scenario.mode() == Mode.ASK && !view.waiting) {
                // Already gave way to someone else before the server refused
                return;
            }

            boolean tooEarly = status == ClaimStatus.TOO_EARLY;
            this.finalAnswers++;
            view.waiting = false;
            view.retryAt = now + (tooEarly ? retryAfterMillis * MILLISECOND : BACK_OFF);

            if (status == ClaimStatus.COMMITTED) {
                view.overlay = false;
                view.learn(true, now);
                return;
            }

            view.undo();

            if (!tooEarly) {
                view.learn(false, now);
            }
        }

        private void onItemGone(int id, int owner) {
            View view = this.views[id];
            boolean mine = owner == this.index;
            view.exists = false;

            if (mine) {
                view.overlay = false;
            }

            view.learn(mine, PickupSim.this.time.now());
        }

        // Ask mode. If two players ask at the same time, the one who joined first has priority.

        private void askEveryone(Item item, View view) {
            view.yesCount = 0;

            if (PickupSim.this.clients.size() > 1) {
                this.toServer.send(() -> PickupSim.this.onAsk(this, item));
            }

            this.takeIfEveryoneAgrees(item, view);
        }

        private void onAsked(Client asker, Item item) {
            View view = this.views[item.id];
            boolean givesWay = !view.waiting || this.index >= asker.index;

            if (givesWay && !view.yielded) {
                view.yielded = true;

                if (view.waiting) {
                    this.giveUp(view);
                }
            }

            this.toServer.send(() -> asker.toClient.send(() -> asker.onReply(item, givesWay)));
        }

        private void onReply(Item item, boolean yes) {
            View view = this.views[item.id];

            if (!view.waiting) {
                return;
            }

            if (yes) {
                view.yesCount++;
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
            int others = PickupSim.this.clients.size() - 1;

            if (view.yesCount == others) {
                view.show(PickupSim.this.time.now());
                this.toServer.send(() -> PickupSim.this.onMainThread(() -> PickupSim.this.commit(this, item, false)));
            }
        }
    }

    /** An item as the server knows it. */
    private static final class Item {
        final int id;
        final Scenario.Drop drop;
        boolean exists;
        int owner = NOBODY;
        int delayTicks;
        long pickableAt = NOT_PUBLISHED;
        int grantedTo = NOBODY;

        Item(int id, Scenario.Drop drop) {
            this.id = id;
            this.drop = drop;
            this.exists = drop.spawnMillis() == Scenario.LONG_AGO;
            this.delayTicks = drop.pickupDelayTicks();
        }

        boolean touches(double playerX) {
            return Math.abs(playerX - this.drop.x()) <= TOUCH_DISTANCE;
        }

        /** What every client knows at the start: items from long ago have been in view for long enough. */
        View firstView() {
            View view = new View();
            view.exists = this.exists;
            view.visibleSince = -VISIBLE_LONG_ENOUGH;
            return view;
        }
    }

    // ---- Checks ----

    private void checkInvariants() {
        for (Client client : this.clients) {
            String message = client.claims + " claims but " + client.finalAnswers + " final answers";
            this.require(client.claims == client.finalAnswers, message);
        }

        for (Item item : this.items) {
            this.require(item.exists == (item.owner == NOBODY), "item both on the ground and taken, or neither");
            this.require(this.table.holder(item.id) == null, "claim never released");

            for (Client client : this.clients) {
                this.checkView(client, item);
            }
        }
    }

    private void checkView(Client client, Item item) {
        View view = client.views[item.id];
        String name = "client " + client.index;

        this.require(view.owned == (item.owner == client.index), name + " is wrong about owning the item");
        this.require(!view.overlay && !view.waiting, name + " still has a prediction");
        this.require(view.exists == item.exists, name + " is wrong about the item being there");
        this.require(!this.shouldHaveGot(client, item), name + " stands on an item nobody gets");
    }

    private boolean shouldHaveGot(Client client, Item item) {
        double arrivesAt = client.walker.arrivesAtMillis() * MILLISECOND;
        boolean hadTime = Math.max(arrivesAt, item.pickableAt) + TIME_TO_GET_ITEM < CLIENTS_STOP;
        boolean ready = item.delayTicks == 0 || this.scenario.mode() == Mode.ASK;

        return item.exists && ready && hadTime && item.touches(client.x);
    }

    private void require(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message + " in " + this.scenario);
        }
    }
}
