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

public class TrainDerailmentGameTest {
	private static final double GAP = 1.25;
	private static final double TOLERANCE = 0.045;
	private static final int Z = 3;

	@GameTest(maxTicks = 140)
	public void testTrainCoastsAndRerails(GameTestHelper helper) {
		floor(helper);
		track(helper, 0, 3);
		var rear = cart(helper, 1.25);
		var front = cart(helper, 2.5);
		Player player = player(helper, 1);
		double[] stoppedX = {0};

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, rear, front))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				launch(0.4, rear, front);
				helper.onEachTick(() -> assertGap(helper, rear, front));
			})
			.thenWaitUntil(() -> {
				helper.assertTrue(localX(helper, front) > 3.04, "The front cart should cross the rail end");
				helper.assertTrue(localX(helper, rear) < 3, "The rear cart should still be on rails during the transition");
			})
			.thenWaitUntil(() -> helper.assertTrue(localX(helper, rear) > 3.04, "The rear cart should also leave the rails"))
			.thenWaitUntil(() -> {
				assertStopped(helper, rear, front);
				stoppedX[0] = rear.getX();
			})
			.thenExecuteFor(4, () -> helper.assertTrue(Math.abs(rear.getX() - stoppedX[0]) < TOLERANCE,
				"The stopped train should stay off rail until rail is placed"))
			.thenExecute(() -> {
				double floor = helper.absoluteVec(new Vec3(0, 1, 0)).y;
				rear.setPos(rear.getX(), Math.nextDown(floor), rear.getZ());
				track(helper, 3, 8);
			})
			.thenExecuteAfter(4, () -> launch(-0.2, rear, front))
			.thenWaitUntil(() -> helper.assertTrue(rear.getX() < stoppedX[0] - 0.35,
				"The same linked train should move after the track is restored"))
			.thenExecute(() -> {
				useShears(player, rear);
				assertChains(helper, player, 1);
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 100)
	public void testReverseDerailmentCanBeCutDuringTheTransition(GameTestHelper helper) {
		floor(helper);
		track(helper, 3, 8);
		var first = cart(helper, 3.5);
		var middle = cart(helper, 4.75);
		var last = cart(helper, 6);
		Player player = player(helper, 2);

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, first, middle))
			.thenWaitUntil(() -> assertChains(helper, player, 1))
			.thenExecute(() -> couple(player, middle, last))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> launch(-0.4, first, middle, last))
			.thenWaitUntil(() -> {
				helper.assertTrue(localX(helper, first) < 2.94, "The first cart should leave the opposite rail end in reverse");
				helper.assertTrue(localX(helper, middle) > 3.05 && localX(helper, last) > 3.05,
					"The other two carts should remain on the track during partial derailment");
				helper.assertTrue(first.getDeltaMovement().x < -0.02, "The train should still be coasting in reverse");
			})
			.thenExecute(() -> {
				assertGap(helper, first, middle);
				assertGap(helper, middle, last);
				useShears(player, middle);
				assertChains(helper, player, 2);
				useShears(player, middle);
				assertChains(helper, player, 2);
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 100)
	public void testWallStopsDerailedTrain(GameTestHelper helper) {
		floor(helper);
		track(helper, 0, 3);
		helper.setBlock(5, 1, Z, Blocks.STONE);
		var rear = cart(helper, 1.25);
		var front = cart(helper, 2.5);
		Player player = player(helper, 1);

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, rear, front))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				launch(0.4, rear, front);
				helper.onEachTick(() -> {
					assertGap(helper, rear, front);
					helper.assertTrue(localX(helper, front) < 4.54, "The front cart must not enter the wall");
				});
			})
			.thenWaitUntil(() -> {
				helper.assertTrue(localX(helper, front) > 4.1, "The front cart should approach the wall after leaving the rail");
				assertStopped(helper, rear, front);
			})
			.thenExecuteFor(5, () -> assertStopped(helper, rear, front))
			.thenSucceed();
	}

	@GameTest(maxTicks = 130)
	public void testTrainDropsFromRaisedTrack(GameTestHelper helper) {
		floor(helper);
		for (int x = 0; x < 3; x++) {
			helper.setBlock(x, 1, Z, Blocks.STONE);
			helper.setBlock(x, 2, Z, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
		}
		var rear = helper.spawn(EntityTypes.MINECART, new Vec3(1.25, 2, Z + 0.5));
		var front = helper.spawn(EntityTypes.MINECART, new Vec3(2.5, 2, Z + 0.5));
		Player player = player(helper, 1);
		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, rear, front))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				launch(0.4, rear, front);
				helper.onEachTick(() -> helper.assertTrue(front.getX() >= rear.getX()
					&& front.distanceTo(rear) > 0.9, "Carts must not cross or bunch up during the drop"));
			})
			.thenWaitUntil(() -> {
				helper.assertTrue(helper.relativeVec(front.position()).y < 1.15 && helper.relativeVec(rear.position()).y < 1.15,
					"Both carts should land on the lower floor");
				helper.assertTrue(localX(helper, rear) > 3.5, "The rear cart should clear the raised platform");
			})
			.thenSucceed();
	}

	private static void floor(GameTestHelper helper) {
		for (int x = 0; x < 8; x++) {
			helper.setBlock(x, 0, Z, Blocks.STONE);
		}
	}

	private static void track(GameTestHelper helper, int from, int endExclusive) {
		for (int x = from; x < endExclusive; x++) {
			helper.setBlock(x, 1, Z, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
		}
	}

	private static AbstractMinecart cart(GameTestHelper helper, double x) {
		return helper.spawn(EntityTypes.MINECART, new Vec3(x, 1, Z + 0.5));
	}

	private static Player player(GameTestHelper helper, int chains) {
		Player player = helper.makeMockPlayer(GameType.SURVIVAL);
		player.setPos(helper.absoluteVec(new Vec3(3.5, 1, Z + 2.5)));
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_CHAIN, chains));
		return player;
	}

	private static void couple(Player player, AbstractMinecart first, AbstractMinecart second) {
		click(player, first);
		click(player, second);
	}

	private static void useShears(Player player, AbstractMinecart cart) {
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
		click(player, cart);
	}

	private static void click(Player player, AbstractMinecart cart) {
		player.interactOn(cart, InteractionHand.MAIN_HAND, cart.position());
	}

	private static void launch(double speed, AbstractMinecart... carts) {
		for (AbstractMinecart cart : carts) {
			cart.setDeltaMovement(new Vec3(speed, 0, 0));
		}
	}

	private static double localX(GameTestHelper helper, AbstractMinecart cart) {
		return helper.relativeVec(cart.position()).x;
	}

	private static void assertGap(GameTestHelper helper, AbstractMinecart first, AbstractMinecart second) {
		double distance = second.getX() - first.getX();
		helper.assertTrue(Math.abs(distance - GAP) < TOLERANCE, "The carts should maintain order and their linked gap, got " + distance);
	}

	private static void assertStopped(GameTestHelper helper, AbstractMinecart first, AbstractMinecart second) {
		helper.assertTrue(Math.abs(first.getDeltaMovement().x) < 0.005 && Math.abs(second.getDeltaMovement().x) < 0.005,
			"The whole train should be at rest");
	}

	private static void assertChains(GameTestHelper helper, Player player, int expected) {
		helper.assertValueEqual(expected, player.getInventory().countItem(Items.IRON_CHAIN), "Chain count");
	}
}
