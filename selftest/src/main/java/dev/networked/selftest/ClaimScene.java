package dev.networked.selftest;

import dev.networked.common.protocol.ClaimResultPayload;
import dev.networked.common.protocol.ClaimStatus;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/** A stone floor with {@link #COUNT} dirt lying in the middle, Alice at a chosen place, and Bob next to the dirt. */
final class ClaimScene {
    static final Item DIRT = Items.DIRT;
    static final int COUNT = 5;
    static final Vec3 ITEM = new Vec3(4.5, 2, 4.5);
    static final BlockPos UNDER_ITEM = new BlockPos(4, 1, 4);
    static final Vec3 WEST_OF_ITEM = ITEM.add(-0.5, 0, 0);
    /** Close enough to claim, but too far for vanilla's own pickup. */
    static final Vec3 APPROACHING = ITEM.add(-1.8, 0, 0);
    static final Vec3 CORNER = new Vec3(0.5, 2, 0.5);

    /** Lets the server publish a new item, or run whatever is queued. */
    static final int A_FEW_TICKS = 3;

    final GameTestHelper helper;
    final MockClient alice;
    final MockClient bob;
    ItemEntity item;

    ClaimScene(GameTestHelper helper, Vec3 alicePosition) {
        this.helper = helper;
        BlockPos.betweenClosed(0, 1, 0, 8, 1, 8).forEach(pos -> helper.setBlock(pos, Blocks.STONE));
        this.alice = new MockClient(helper.getLevel(), "alice", helper.absoluteVec(alicePosition));
        this.bob = new MockClient(helper.getLevel(), "bob", helper.absoluteVec(ITEM.add(0.5, 0, 0)));
        this.item = this.drop(ITEM, COUNT);
    }

    /** Starts a test once the server has had time to notice the item. */
    GameTestSequence afterAFewTicks(Runnable action) {
        return this.helper.startSequence().thenIdle(A_FEW_TICKS).thenExecute(action);
    }

    /** Dirt that stays exactly where it is put. */
    ItemEntity drop(Vec3 position, int count) {
        Vec3 absolute = this.helper.absoluteVec(position);
        ItemEntity dirt = new ItemEntity(this.helper.getLevel(), absolute.x, absolute.y, absolute.z, new ItemStack(DIRT, count));
        dirt.setNoGravity(true);
        dirt.setDeltaMovement(Vec3.ZERO);
        this.helper.getLevel().addFreshEntity(dirt);
        return dirt;
    }

    static void fillInventory(MockClient client) {
        for (int slot = 0; slot < 36; slot++) {
            client.player.getInventory().setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
        }
    }

    ClaimResultPayload expectFirstAnswer(MockClient client, ClaimStatus expected) {
        ClaimResultPayload answer = client.claimDuringThisTick(this.item);
        this.helper.assertValueEqual(answer.status(), expected, "the first answer");
        this.helper.assertValueEqual(answer.entityId(), this.item.getId(), "the entity in the answer");
        this.helper.assertTrue(expected == ClaimStatus.TOO_EARLY || answer.retryAfterMillis() == 0, expected + " came with a retry time");
        return answer;
    }

    void expectAnswers(MockClient client, ClaimStatus... expected) {
        this.helper.assertValueEqual(client.answers(), List.of(expected), "the answers");
    }

    void expectNoGrant(MockClient client) {
        this.helper.assertTrue(!client.answers().contains(ClaimStatus.GRANTED), "The claim was granted");
    }

    void expectNobodyHasIt() {
        this.helper.assertValueEqual(this.alice.count(DIRT) + this.bob.count(DIRT), 0, "items in inventories");
        this.helper.assertTrue(this.item.isAlive(), "The item is gone");
        this.helper.assertValueEqual(this.inWorld(), COUNT, "items in the world");
    }

    void expectOnlyOwner(MockClient owner) {
        this.helper.assertValueEqual(owner.count(DIRT), COUNT, "items the owner has");
        this.expectTotal(COUNT);
    }

    void expectTotal(int expected) {
        this.helper.assertValueEqual(this.alice.count(DIRT) + this.bob.count(DIRT) + this.inWorld(), expected, "items in total");
    }

    int inWorld() {
        return this.helper.getLevel().getEntitiesOfClass(ItemEntity.class, this.helper.getBounds().inflate(2), entity -> entity.getItem().is(DIRT))
                .stream().mapToInt(entity -> entity.getItem().getCount()).sum();
    }

    void end() {
        this.alice.leave();
        this.bob.leave();
    }
}
