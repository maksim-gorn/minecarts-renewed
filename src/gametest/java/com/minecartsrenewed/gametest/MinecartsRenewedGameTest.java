package com.minecartsrenewed.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;

public class MinecartsRenewedGameTest {
	@GameTest
	public void testWorldLoads(GameTestHelper helper) {
		helper.assertBlockPresent(Blocks.AIR, 0, 0, 0);
		helper.succeed();
	}

	@GameTest(maxTicks = 80)
	public void testStraightTrain(GameTestHelper helper) {
		buildTrack(helper, 3);
		var first = helper.spawn(EntityTypes.MINECART, new Vec3(1.5, 1, 3.5));
		var second = helper.spawn(EntityTypes.MINECART, new Vec3(3.25, 1, 3.5));
		Player player = makePlayer(helper);
		double startX = first.getX();

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> {
				click(player, first);
				helper.assertValueEqual(1, countChains(player), "First click must leave the chain in hand");
				click(player, second);
				helper.assertTrue(second.getX() - first.getX() > 1.5, "Coupling should not snap to the final gap");
			})
			.thenWaitUntil(() -> {
				assertGap(helper, first, second);
				helper.assertValueEqual(0, countChains(player), "Completed coupling should consume one chain");
			})
			.thenExecute(() -> first.setDeltaMovement(new Vec3(0.15, 0, 0)))
			.thenExecuteFor(6, () -> assertGap(helper, first, second))
			.thenExecute(() -> {
				helper.assertTrue(first.getX() > startX + 0.2, "The train should move from the first cart's impulse");
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
				click(player, first);
				helper.assertValueEqual(1, countChains(player), "Shears should return the paid chain");
				click(player, first);
				helper.assertValueEqual(1, countChains(player), "A second cut must not duplicate the chain");
				first.setDeltaMovement(new Vec3(-0.15, 0, 0));
			})
			.thenExecuteAfter(4, () -> helper.assertTrue(second.getX() - first.getX() > 1.35,
				"Uncoupled carts should move independently"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 40)
	public void testParallelTracksCannotCouple(GameTestHelper helper) {
		buildTrack(helper, 3);
		buildTrack(helper, 4);
		var first = helper.spawn(EntityTypes.MINECART, new Vec3(2.5, 1, 3.5));
		var second = helper.spawn(EntityTypes.MINECART, new Vec3(2.5, 1, 4.5));
		Player player = makePlayer(helper);

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> {
				click(player, first);
				click(player, second);
			})
			.thenExecuteAfter(12, () -> {
				helper.assertValueEqual(1, countChains(player), "Carts on disconnected tracks must not consume a chain");
				helper.assertTrue(Math.abs(second.getZ() - first.getZ() - 1) < 0.03,
					"Carts on disconnected tracks must stay on their original tracks");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 80)
	public void testCutMiddleCart(GameTestHelper helper) {
		buildTrack(helper, 3);
		var first = helper.spawn(EntityTypes.MINECART, new Vec3(1.5, 1, 3.5));
		var middle = helper.spawn(EntityTypes.MINECART, new Vec3(3.25, 1, 3.5));
		var last = helper.spawn(EntityTypes.MINECART, new Vec3(4.5, 1, 3.5));
		Player player = makePlayer(helper);
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_CHAIN, 2));

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> {
				click(player, first);
				click(player, middle);
			})
			.thenWaitUntil(() -> helper.assertValueEqual(1, countChains(player), "First coupling should complete"))
			.thenExecute(() -> {
				click(player, middle);
				click(player, last);
			})
			.thenWaitUntil(() -> helper.assertValueEqual(0, countChains(player), "Second coupling should complete"))
			.thenExecute(() -> {
				assertGap(helper, first, middle);
				assertGap(helper, middle, last);
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
				click(player, middle);
				helper.assertValueEqual(2, countChains(player), "Cutting the middle cart should refund both chains");
				first.setDeltaMovement(new Vec3(-0.15, 0, 0));
			})
			.thenExecuteAfter(4, () -> helper.assertTrue(middle.getX() - first.getX() > 1.35,
				"The first cart should move independently after cutting the middle cart"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 60)
	public void testBrokenRailCancelsAlignment(GameTestHelper helper) {
		buildTrack(helper, 3);
		var first = helper.spawn(EntityTypes.MINECART, new Vec3(1.5, 1, 3.5));
		var second = helper.spawn(EntityTypes.MINECART, new Vec3(3.4, 1, 3.5));
		Player player = makePlayer(helper);
		double start = second.getX();
		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> {
				click(player, first);
				click(player, second);
			})
			.thenWaitUntil(() -> helper.assertTrue(second.getX() < start - 0.02,
				"Alignment should begin before the track is broken"))
			.thenExecute(() -> helper.setBlock(3, 1, 3, Blocks.AIR))
			.thenExecuteAfter(8, () -> {
				helper.assertValueEqual(1, countChains(player), "Cancelled alignment should leave the chain in the player's inventory");
				helper.assertTrue(second.getX() - first.getX() > 1.4, "Alignment should stop before reaching the standard gap");
			})
			.thenSucceed();
	}

	private static void buildTrack(GameTestHelper helper, int z) {
		for (int x = 0; x < 8; x++) {
			helper.setBlock(x, 0, z, Blocks.STONE);
			helper.setBlock(x, 1, z, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
		}
	}

	private static Player makePlayer(GameTestHelper helper) {
		Player player = helper.makeMockPlayer(GameType.SURVIVAL);
		player.setPos(helper.absoluteVec(new Vec3(2.5, 1, 5.5)));
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_CHAIN));
		return player;
	}

	private static void click(Player player, AbstractMinecart cart) {
		player.interactOn(cart, InteractionHand.MAIN_HAND, cart.position());
	}

	private static int countChains(Player player) {
		return player.getInventory().countItem(Items.IRON_CHAIN);
	}

	private static void assertGap(GameTestHelper helper, AbstractMinecart first, AbstractMinecart second) {
		helper.assertTrue(Math.abs(second.getX() - first.getX() - 1.25) < 0.03,
			"Train carts should keep their order and the standard gap");
	}
}
