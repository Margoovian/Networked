package dev.networked.client.claims;

import java.util.Arrays;

/** An inventory of letters. At most {@link #LIMIT} per slot, capital letters do not stack, and digits fit nowhere. */
final class TestSlots implements Overlay.Slots<Character> {
    static final int SIZE = 41;
    static final int LIMIT = 8;

    final char[] items = new char[SIZE];
    final int[] counts = new int[SIZE];
    int selected;

    /** Stands in for the mixin on Inventory.setItem. */
    Overlay<Character> overlay;

    void set(int slot, char item, int count) {
        if (this.overlay != null) {
            this.overlay.forget(slot);
        }

        this.items[slot] = count == 0 ? 0 : item;
        this.counts[slot] = count;
    }

    void fill(char item, int from, int to) {
        for (int slot = from; slot < to; slot++) {
            this.set(slot, item, LIMIT);
        }
    }

    boolean sameSlot(TestSlots other, int slot) {
        if (this.counts[slot] != other.counts[slot]) {
            return false;
        }

        // The item left behind in an empty slot does not matter.
        return this.counts[slot] == 0 || this.items[slot] == other.items[slot];
    }

    /** Puts half of one slot into another, like a pair of clicks. */
    void moveHalf(int from, int to) {
        char item = this.items[from];
        int half = (this.counts[from] + 1) / 2;
        int room = LIMIT - this.counts[to];
        int moved = Math.min(half, room);
        boolean holdsOtherItem = this.counts[to] > 0 && !this.holds(to, item);

        if (from == to || moved <= 0 || holdsOtherItem) {
            return;
        }

        if (this.counts[to] == 0) {
            this.set(to, item, moved);
        } else {
            this.counts[to] += moved;
        }

        this.counts[from] -= moved;
    }

    @Override
    public int selected() {
        return this.selected;
    }

    @Override
    public int count(int slot) {
        return this.counts[slot];
    }

    @Override
    public boolean holds(int slot, Character item) {
        return this.counts[slot] > 0 && this.items[slot] == item;
    }

    @Override
    public boolean stackable(Character item) {
        return Character.isLowerCase(item);
    }

    @Override
    public int limit(Character item) {
        if (Character.isDigit(item)) {
            return 0;
        }

        return this.stackable(item) ? LIMIT : 1;
    }

    @Override
    public void add(int slot, Character item, int amount) {
        if (this.counts[slot] == 0) {
            this.set(slot, item, amount);
        } else {
            this.counts[slot] += amount;
        }
    }

    @Override
    public void remove(int slot, int amount) {
        this.counts[slot] -= amount;

        if (this.counts[slot] < 0) {
            throw new AssertionError("Removed more than slot " + slot + " held");
        }
    }

    @Override
    public String toString() {
        StringBuilder text = new StringBuilder();

        for (int slot = 0; slot < SIZE; slot++) {
            if (this.counts[slot] > 0) {
                text.append(slot).append('=').append(this.counts[slot]).append(this.items[slot]).append(' ');
            }
        }

        return text.toString();
    }

    int total() {
        return Arrays.stream(this.counts).sum();
    }
}
