package com.minecartsrenewed.gametest;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;

public class TrainContactGameTest {
	private static final double GAP = 1.25;
	private static final double CART_WIDTH = 0.98;

	@GameTest(maxTicks = 80)
	public void testEqualTrainsShareMomentum(GameTestHelper helper) {
		track(helper, 3, 8);
		var rear = cart(helper, 0.75, 3);
		var lead = cart(helper, 2, 3);
		var obstacle = cart(helper, 3.65, 3);
		var obstacleLead = cart(helper, 4.9, 3);
		Player player = player(helper, 2);

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, rear, lead))
			.thenWaitUntil(() -> assertChains(helper, player, 1))
			.thenExecute(() -> couple(player, obstacle, obstacleLead))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				rear.setDeltaMovement(new Vec3(0.4, 0, 0));
				lead.setDeltaMovement(new Vec3(0.4, 0, 0));
				helper.onEachTick(() -> {
					assertGap(helper, rear, lead);
					assertGap(helper, obstacle, obstacleLead);
					assertSeparated(helper, lead, obstacle);
				});
			})
			.thenWaitUntil(() -> helper.assertTrue(obstacle.getDeltaMovement().x > 0.04, "The stopped train should be pushed"))
			.thenExecute(() -> {
				double speed = obstacle.getDeltaMovement().x;
				helper.assertTrue(speed > 0.13 && speed < 0.23, "Equal masses should share momentum after contact, speed: " + speed);
				helper.assertTrue(Math.abs(lead.getDeltaMovement().x - speed) < 0.035,
					"Contact must not bounce either train back or leave different speeds");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 120)
	public void testFurnacePushesTwoLooseCartsUntilBlocked(GameTestHelper helper) {
		track(helper, 3, 7);
		helper.setBlock(7, 1, 3, Blocks.STONE);
		var furnace = helper.spawn(EntityTypes.FURNACE_MINECART, new Vec3(0.75, 1, 3.5));
		var lead = cart(helper, 2, 3);
		var firstLoose = cart(helper, 3.4, 3);
		var lastLoose = cart(helper, 4.85, 3);
		double initialLast = lastLoose.getX();
		Player player = player(helper, 1);

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, furnace, lead))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				player.setPos(furnace.position().add(-1, 0, 1));
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COAL));
				click(player, furnace);
				helper.assertTrue(player.getItemInHand(InteractionHand.MAIN_HAND).isEmpty(), "The furnace should accept fuel");
				helper.onEachTick(() -> {
					assertGap(helper, furnace, lead);
					assertSeparated(helper, lead, firstLoose);
					assertSeparated(helper, firstLoose, lastLoose);
				});
			})
			.thenWaitUntil(() -> helper.assertTrue(lastLoose.getX() - initialLast > 1, "The far cart should move when the nearer cart reaches it"))
			.thenWaitUntil(() -> {
				helper.assertTrue(helper.relativeVec(lastLoose.position()).x > 6, "The far cart should reach the wall");
				for (AbstractMinecart cart : new AbstractMinecart[]{furnace, lead, firstLoose, lastLoose}) {
					helper.assertTrue(Math.abs(cart.getDeltaMovement().x) < 0.01, "The wall should stop every contacting cart");
				}
			})
			.thenExecuteFor(6, () -> helper.assertTrue(helper.relativeVec(lastLoose.position()).x <= 6.53,
				"Continued thrust must not push the far cart into the wall"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 75)
	public void testTwoCartsTransferTwoThirdsOfImpactSpeed(GameTestHelper helper) {
		track(helper, 3, 8);
		var rear = cart(helper, 0.75, 3);
		var lead = cart(helper, 2, 3);
		var standalone = cart(helper, 3.25, 3);
		Player player = player(helper, 1);
		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, rear, lead))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				rear.setDeltaMovement(new Vec3(0.4, 0, 0));
				lead.setDeltaMovement(new Vec3(0.4, 0, 0));
			})
			.thenWaitUntil(() -> helper.assertTrue(standalone.getDeltaMovement().x > 0.04, "The single cart should move"))
			.thenExecute(() -> {
				double speed = standalone.getDeltaMovement().x;
				helper.assertTrue(Math.abs(speed - 0.256) < 0.02, "Two empty carts should retain two thirds of impact speed, got " + speed);
				assertGap(helper, rear, lead);
				assertSeparated(helper, lead, standalone);
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 70)
	public void testParallelTrackDoesNotTransferMomentum(GameTestHelper helper) {
		track(helper, 3, 8);
		track(helper, 4, 8);
		for (int x = 0; x < 8; x++) {
			setStraightRail(helper, x, 3);
			setStraightRail(helper, x, 4);
		}
		var rear = cart(helper, 0.75, 3);
		var lead = cart(helper, 2, 3);
		var neighboring = cart(helper, 3, 4);
		Vec3 initialNeighbor = neighboring.position();
		Player player = player(helper, 1);

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, rear, lead))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				rear.setDeltaMovement(new Vec3(0.3, 0, 0));
				lead.setDeltaMovement(new Vec3(0.3, 0, 0));
				helper.onEachTick(() -> helper.assertTrue(neighboring.position().horizontal().distanceTo(initialNeighbor.horizontal()) < 0.02,
					"A cart on a different track must not receive the train's momentum"));
			})
			.thenWaitUntil(() -> helper.assertTrue(lead.getX() > initialNeighbor.x + 0.5,
				"The train should pass the neighboring cart"))
			.thenSucceed();
	}

	private static void track(GameTestHelper helper, int z, int length) {
		for (int x = 0; x < length; x++) {
			helper.getLevel().setBlock(helper.absolutePos(new BlockPos(x, 0, z)), Blocks.STONE.defaultBlockState(), Block.UPDATE_KNOWN_SHAPE);
			setStraightRail(helper, x, z);
		}
	}

	private static void setStraightRail(GameTestHelper helper, int x, int z) {
		helper.getLevel().setBlock(helper.absolutePos(new BlockPos(x, 1, z)),
			Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST), Block.UPDATE_KNOWN_SHAPE);
	}

	private static AbstractMinecart cart(GameTestHelper helper, double x, int z) {
		return helper.spawn(EntityTypes.MINECART, new Vec3(x, 1, z + 0.5));
	}

	private static Player player(GameTestHelper helper, int chains) {
		Player player = helper.makeMockPlayer(GameType.SURVIVAL);
		player.setPos(helper.absoluteVec(new Vec3(2.5, 1, 5.5)));
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_CHAIN, chains));
		return player;
	}

	private static void couple(Player player, AbstractMinecart rear, AbstractMinecart lead) {
		click(player, rear);
		click(player, lead);
	}

	private static void click(Player player, AbstractMinecart cart) {
		player.interactOn(cart, InteractionHand.MAIN_HAND, cart.position());
	}

	private static void assertChains(GameTestHelper helper, Player player, int expected) {
		helper.assertValueEqual(expected, player.getInventory().countItem(Items.IRON_CHAIN), "Coupling should consume a chain");
	}

	private static void assertGap(GameTestHelper helper, AbstractMinecart rear, AbstractMinecart lead) {
		helper.assertTrue(Math.abs(lead.getX() - rear.getX() - GAP) < 0.04, "Linked carts should keep their internal gap");
	}

	private static void assertSeparated(GameTestHelper helper, AbstractMinecart rear, AbstractMinecart lead) {
		helper.assertTrue(lead.getX() - rear.getX() >= CART_WIDTH - 0.02, "Contact must not overlap carts");
	}
}
