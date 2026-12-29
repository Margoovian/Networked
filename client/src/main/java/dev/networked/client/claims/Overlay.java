package dev.networked.client.claims;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Remembers which items in the inventory are only predicted: "claim C added N to slot S". A slot's record ends when
 * the server or a click replaces what is in the slot.
 */
final class Overlay<I> {
    static final int MAIN_SLOTS = 36;
    static final int OFFHAND = 40;

    /** The parts of an inventory this class needs. {@code I} is an item with its components; its count is ignored. */
    interface Slots<I> {
        int selected();

        int count(int slot);

        boolean holds(int slot, I item);

        boolean stackable(I item);

        /** The most of this item that adding may put in one slot. */
        int limit(I item);

        void add(int slot, I item, int amount);

        void remove(int slot, int amount);
    }

    private static final class Entry<I> {
        final int claimId;
        final int slot;
        final I item;
        int amount;

        Entry(int claimId, int slot, I item, int amount) {
            this.claimId = claimId;
            this.slot = slot;
            this.item = item;
            this.amount = amount;
        }
    }

    private final Slots<I> slots;
    private final List<Entry<I>> entries = new ArrayList<>();
    /** Claims whose predicted items the player used, for example as armor. What they turned into cannot be taken back. */
    private final Set<Integer> used = new HashSet<>();

    Overlay(Slots<I> slots) {
        this.slots = slots;
    }

    boolean fits(I item) {
        return this.slotFor(item) >= 0;
    }

    /** Adds as many as fit, and returns how many that was. */
    int add(int claimId, I item, int amount) {
        this.trim();
        int left = amount;
        while (left > 0) {
            int slot = this.slotFor(item);
            if (slot < 0) {
                break;
            }
            int moved = Math.min(left, this.slots.limit(item) - this.slots.count(slot));
            this.slots.add(slot, item, moved);
            // After the slot changed, because changing it may call forget(slot).
            this.entries.add(new Entry<>(claimId, slot, item, moved));
            left -= moved;
        }
        return amount - left;
    }

    /** Takes back whatever is still predicted for a claim. @return whether the player had already used some of it */
    boolean remove(int claimId) {
        this.trim();
        List<Entry<I>> ended = this.entries.stream().filter(entry -> entry.claimId == claimId).toList();
        this.entries.removeAll(ended);
        ended.forEach(entry -> this.slots.remove(entry.slot, entry.amount));
        return this.used.remove(claimId);
    }

    void clear() {
        this.trim();
        this.entries.forEach(entry -> this.slots.remove(entry.slot, entry.amount));
        this.entries.clear();
        this.used.clear();
    }

    /** The slot now holds something that is not our prediction. */
    void forget(int slot) {
        this.entries.removeIf(entry -> entry.slot == slot);
    }

    /**
     * Items the player spent no longer need taking back. Without this, real items that reach the slot later would be
     * taken instead.
     */
    void trim() {
        Map<Integer, Integer> unclaimed = new HashMap<>();
        for (Entry<I> entry : this.entries) {
            int available = this.slots.holds(entry.slot, entry.item) ? unclaimed.getOrDefault(entry.slot, this.slots.count(entry.slot)) : 0;
            if (available < entry.amount) {
                entry.amount = available;
                this.used.add(entry.claimId);
            }
            unclaimed.put(entry.slot, available - entry.amount);
        }
        this.entries.removeIf(entry -> entry.amount == 0);
    }

    /**
     * Runs a menu click. The click packet tells the server what we now show in each slot it changed, and the server
     * corrects those, so their records end here. Taking the leftover back as well could remove real items.
     *
     * @return whether the click changed a slot with predicted items
     */
    boolean click(Runnable click) {
        this.trim();
        Map<Integer, Integer> before = new HashMap<>();
        this.entries.forEach(entry -> before.put(entry.slot, this.slots.count(entry.slot)));
        click.run();
        boolean touched = false;
        for (Map.Entry<Integer, Integer> slot : before.entrySet()) {
            boolean replaced = this.entries.stream().noneMatch(entry -> entry.slot == slot.getKey());
            if (replaced || this.slots.count(slot.getKey()) != slot.getValue()) {
                this.forget(slot.getKey());
                touched = true;
            }
        }
        return touched;
    }

    int total() {
        return this.entries.stream().mapToInt(entry -> entry.amount).sum();
    }

    /** The slot {@code Inventory.add} would use next, or -1. */
    private int slotFor(I item) {
        if (this.slots.stackable(item)) {
            if (this.hasRoom(this.slots.selected(), item)) {
                return this.slots.selected();
            }
            if (this.hasRoom(OFFHAND, item)) {
                return OFFHAND;
            }
            for (int slot = 0; slot < MAIN_SLOTS; slot++) {
                if (this.hasRoom(slot, item)) {
                    return slot;
                }
            }
        }
        for (int slot = 0; slot < MAIN_SLOTS; slot++) {
            if (this.slots.count(slot) == 0) {
                return slot;
            }
        }
        return -1;
    }

    private boolean hasRoom(int slot, I item) {
        return this.slots.holds(slot, item) && this.slots.count(slot) < this.slots.limit(item);
    }
}
