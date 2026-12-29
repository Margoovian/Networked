package dev.networked.client.claims;

import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;

/** Lets {@link Overlay} work on a real player inventory. */
record InventorySlots(Inventory inventory) implements Overlay.Slots<ItemStack> {
    /** How long a slot bounces after a pickup, as in vanilla. */
    private static final int POP_TICKS = 5;

    @Override
    public int selected() {
        return this.inventory.selected;
    }

    @Override
    public int count(int slot) {
        return this.inventory.getItem(slot).getCount();
    }

    @Override
    public boolean holds(int slot, ItemStack item) {
        ItemStack held = this.inventory.getItem(slot);
        return !held.isEmpty() && ItemStack.isSameItemSameTags(held, item);
    }

    @Override
    public boolean stackable(ItemStack item) {
        return item.isStackable();
    }

    @Override
    public int limit(ItemStack item) {
        // Vanilla puts a damaged stack in one slot, whatever its size.
        return item.isDamaged() ? item.getCount() : Math.min(this.inventory.getMaxStackSize(), item.getMaxStackSize());
    }

    @Override
    public void add(int slot, ItemStack item, int amount) {
        ItemStack held = this.inventory.getItem(slot);

        if (held.isEmpty()) {
            held = item.copyWithCount(amount);
            this.inventory.setItem(slot, held);
        } else {
            held.grow(amount);
        }

        held.setPopTime(POP_TICKS);
    }

    @Override
    public void remove(int slot, int amount) {
        this.inventory.getItem(slot).shrink(amount);
    }
}
