package com.minecartsrenewed.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToDoubleFunction;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;

public class TrainMotionGameTest {
	private static final double GAP = 1.25;
	private static final double QUARTER_ARC_LENGTH = Math.PI / 4;

	@GameTest(maxTicks = 120)
	public void testTrainFollowsSCurve(GameTestHelper helper) {
		for (int x = 0; x < 3; x++) {
			rail(helper, x, 1, 3, RailShape.EAST_WEST);
		}
		rail(helper, 3, 1, 3, RailShape.SOUTH_WEST);
		rail(helper, 3, 1, 4, RailShape.NORTH_SOUTH);
		rail(helper, 3, 1, 5, RailShape.NORTH_EAST);
		for (int x = 4; x < 8; x++) {
			rail(helper, x, 1, 5, RailShape.EAST_WEST);
		}
		List<AbstractMinecart> train = List.of(
			helper.spawn(EntityTypes.MINECART, new Vec3(0.75, 1, 3.5)),
			helper.spawn(EntityTypes.FURNACE_MINECART, new Vec3(2, 1, 3.5)),
			helper.spawn(EntityTypes.MINECART, new Vec3(3.35, 1, 3.85))
		);
		couple(helper, train)
			.thenExecute(() -> {
				fuelFrom(helper, train.get(1), -1);
				helper.onEachTick(() -> assertGaps(helper, train, position -> sDistance(checkedSCurvePoint(helper, position))));
			})
			.thenWaitUntil(() -> helper.assertTrue(helper.relativeVec(train.getFirst().position()).x > 4.1,
				"All three carts should reach the straight after both turns, got "
					+ train.stream().map(cart -> helper.relativeVec(cart.position())).toList()))
			.thenSucceed();
	}

	@GameTest(maxTicks = 100)
	public void testTrainRollsBackOnSlope(GameTestHelper helper) {
		for (int x = 0; x < 4; x++) {
			rail(helper, x, 1, 3, RailShape.EAST_WEST);
		}
		rail(helper, 4, 1, 3, RailShape.ASCENDING_EAST);
		for (int x = 5; x < 8; x++) {
			rail(helper, x, 2, 3, RailShape.EAST_WEST);
		}
		var train = flatTrain(helper);
		var lead = train.getLast();
		couple(helper, train)
			.thenExecute(() -> {
				setVelocity(train, 0.3);
				helper.onEachTick(() -> assertGaps(helper, train, position -> slopeDistance(helper.relativeVec(position).x)));
			})
			.thenWaitUntil(() -> helper.assertTrue(helper.relativeVec(lead.position()).y > 1.35,
				"The leading cart should climb the ascending rail"))
			.thenExecute(() -> setVelocity(train, 0))
			.thenWaitUntil(() -> helper.assertTrue(helper.relativeVec(lead.position()).x < 3.95,
				"Gravity should roll the train back off the slope when it is stopped"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 70)
	public void testMiddlePoweredRailAcceleratesTrain(GameTestHelper helper) {
		poweredRailAcceleratesTrain(helper, 2);
	}

	@GameTest(maxTicks = 70)
	public void testFrontPoweredRailAcceleratesTrain(GameTestHelper helper) {
		poweredRailAcceleratesTrain(helper, 3);
	}

	@GameTest(maxTicks = 70)
	public void testRearPoweredRailAcceleratesTrain(GameTestHelper helper) {
		poweredRailAcceleratesTrain(helper, 0);
	}

	private static void poweredRailAcceleratesTrain(GameTestHelper helper, int railX) {
		straightTrack(helper);
		var train = flatTrain(helper);
		double start = train.getFirst().getX();
		couple(helper, train)
			.thenExecute(() -> {
				put(helper, railX, 0, 3, Blocks.REDSTONE_BLOCK.defaultBlockState());
				put(helper, railX, 1, 3, Blocks.POWERED_RAIL.defaultBlockState()
					.setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST)
					.setValue(PoweredRailBlock.POWERED, true));
				setVelocity(train, 0.015);
			})
			.thenExecuteAfter(6, () -> {
				helper.assertTrue(train.getFirst().getX() - start > 0.18,
					"A powered rail under any cart should accelerate the entire train");
				assertGaps(helper, train, position -> position.x);
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 90)
	public void testMiddleFurnaceStartsTrain(GameTestHelper helper) {
		furnaceStartsTrain(helper, 1);
	}

	@GameTest(maxTicks = 90)
	public void testFrontFurnaceStartsTrain(GameTestHelper helper) {
		furnaceStartsTrain(helper, 2);
	}

	@GameTest(maxTicks = 90)
	public void testRearFurnaceStartsTrain(GameTestHelper helper) {
		furnaceStartsTrain(helper, 0);
	}

	private static void furnaceStartsTrain(GameTestHelper helper, int furnaceIndex) {
		straightTrack(helper);
		List<AbstractMinecart> train = new ArrayList<>();
		for (int index = 0; index < 3; index++) {
			Vec3 position = new Vec3(0.75 + index * GAP, 1, 3.5);
			train.add(index == furnaceIndex ? helper.spawn(EntityTypes.FURNACE_MINECART, position)
				: helper.spawn(EntityTypes.MINECART, position));
		}
		var first = train.getFirst();
		var furnace = train.get(furnaceIndex);
		double start = first.getX();
		couple(helper, train)
			.thenExecute(() -> fuelFrom(helper, furnace, -1))
			.thenWaitUntil(() -> {
				helper.assertTrue(first.getX() - start > 0.6, "The furnace should start the entire train from rest");
				assertGaps(helper, train, position -> position.x);
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 90)
	public void testOpposingFurnaceReversesTrain(GameTestHelper helper) {
		straightTrack(helper);
		List<AbstractMinecart> train = List.of(
			helper.spawn(EntityTypes.MINECART, new Vec3(1.75, 1, 3.5)),
			helper.spawn(EntityTypes.FURNACE_MINECART, new Vec3(3, 1, 3.5)),
			helper.spawn(EntityTypes.MINECART, new Vec3(4.25, 1, 3.5))
		);
		double start = train.getFirst().getX();
		couple(helper, train)
			.thenExecute(() -> {
				setVelocity(train, 0.08);
				fuelFrom(helper, train.get(1), 1);
				helper.onEachTick(() -> assertGaps(helper, train, position -> position.x));
			})
			.thenWaitUntil(() -> helper.assertTrue(train.getFirst().getX() < start - 0.15,
				"The opposing furnace should reverse the train without changing the order"))
			.thenSucceed();
	}

	@GameTest(maxTicks = 90)
	public void testLoadedTrainAcceleratesMoreSlowly(GameTestHelper helper) {
		var empty = cargoTrain(helper, 2, false);
		var loaded = cargoTrain(helper, 5, true);
		boolean[] emptyCoupled = {false};
		couple(helper, empty).thenExecute(() -> emptyCoupled[0] = true);
		couple(helper, loaded)
			.thenWaitUntil(() -> helper.assertTrue(emptyCoupled[0], "The empty train should be coupled"))
			.thenExecute(() -> {
				fuelFrom(helper, empty.get(1), -1);
				fuelFrom(helper, loaded.get(1), -1);
			})
			.thenExecuteAfter(6, () -> {
				helper.assertTrue(empty.getFirst().getX() - loaded.getFirst().getX() > 0.03,
					"The same furnace should accelerate a loaded train more slowly");
				assertGaps(helper, empty, position -> position.x);
				assertGaps(helper, loaded, position -> position.x);
			})
			.thenSucceed();
	}

	private static List<AbstractMinecart> cargoTrain(GameTestHelper helper, int z, boolean loaded) {
		for (int x = 0; x < 8; x++) {
			rail(helper, x, 1, z, RailShape.EAST_WEST);
		}
		var chest = helper.spawn(EntityTypes.CHEST_MINECART, new Vec3(0.75, 1, z + 0.5));
		if (loaded) {
			for (int slot = 0; slot < chest.getContainerSize(); slot++) {
				chest.setItem(slot, new ItemStack(Items.COBBLESTONE, 64));
			}
		}
		return List.of(chest, helper.spawn(EntityTypes.FURNACE_MINECART, new Vec3(2, 1, z + 0.5)),
			helper.spawn(EntityTypes.MINECART, new Vec3(3.25, 1, z + 0.5)));
	}

	private static void fuelFrom(GameTestHelper helper, AbstractMinecart furnace, int playerSide) {
		Player stoker = helper.makeMockPlayer(GameType.SURVIVAL);
		stoker.setPos(furnace.position().add(playerSide, 0, 1));
		stoker.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COAL));
		click(stoker, furnace);
		helper.assertTrue(stoker.getItemInHand(InteractionHand.MAIN_HAND).isEmpty(), "The furnace should accept coal");
	}

	private static GameTestSequence couple(GameTestHelper helper, List<AbstractMinecart> train) {
		Player player = helper.makeMockPlayer(GameType.SURVIVAL);
		player.setPos(helper.absoluteVec(new Vec3(2, 1, 5.5)));
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_CHAIN, 2));
		return helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> {
				click(player, train.get(0));
				click(player, train.get(1));
			})
			.thenWaitUntil(() -> helper.assertValueEqual(1, player.getInventory().countItem(Items.IRON_CHAIN), "First coupling"))
			.thenExecute(() -> {
				click(player, train.get(1));
				click(player, train.get(2));
			})
			.thenWaitUntil(() -> helper.assertValueEqual(0, player.getInventory().countItem(Items.IRON_CHAIN), "Second coupling"));
	}

	private static List<AbstractMinecart> flatTrain(GameTestHelper helper) {
		return List.of(
			helper.spawn(EntityTypes.MINECART, new Vec3(0.75, 1, 3.5)),
			helper.spawn(EntityTypes.MINECART, new Vec3(2, 1, 3.5)),
			helper.spawn(EntityTypes.MINECART, new Vec3(3.25, 1, 3.5))
		);
	}

	private static void click(Player player, AbstractMinecart cart) {
		player.interactOn(cart, InteractionHand.MAIN_HAND, cart.position());
	}

	private static void setVelocity(List<AbstractMinecart> train, double speed) {
		for (AbstractMinecart cart : train) {
			cart.setDeltaMovement(new Vec3(speed, 0, 0));
		}
	}

	private static void assertGaps(GameTestHelper helper, List<AbstractMinecart> train, ToDoubleFunction<Vec3> distance) {
		for (int i = 1; i < train.size(); i++) {
			double separation = distance.applyAsDouble(train.get(i).position()) - distance.applyAsDouble(train.get(i - 1).position());
			helper.assertTrue(Math.abs(separation - GAP) < 0.07, "Carts should preserve order and a 1.25-block path gap");
			helper.assertTrue(train.get(i).distanceTo(train.get(i - 1)) > 0.98, "Cart centers should stay at least one cart width apart");
		}
	}

	private static double slopeDistance(double x) {
		if (x < 4) {
			return x;
		}
		return 4 + Math.min(x - 4, 1) * Math.sqrt(2) + Math.max(x - 5, 0);
	}

	private static Vec3 checkedSCurvePoint(GameTestHelper helper, Vec3 point) {
		Vec3 pos = helper.relativeVec(point);
		double error;
		if (pos.x < 3) {
			error = Math.abs(pos.z - 3.5);
		} else if (pos.z < 4) {
			error = Math.abs(Math.hypot(pos.x - 3, pos.z - 4) - 0.5);
		} else if (pos.z < 5) {
			error = Math.abs(pos.x - 3.5);
		} else if (pos.x < 4) {
			error = Math.abs(Math.hypot(pos.x - 4, pos.z - 5) - 0.5);
		} else {
			error = Math.abs(pos.z - 5.5);
		}
		helper.assertTrue(error < 0.08 && Math.abs(pos.y - 1) < 0.2, "All carts should stay on the S-curve centerline");
		return pos;
	}

	private static double sDistance(Vec3 pos) {
		if (pos.x < 3) {
			return pos.x;
		}
		if (pos.z < 4) {
			return 3 + (Math.atan2(pos.z - 4, pos.x - 3) + Math.PI / 2) / 2;
		}
		if (pos.z < 5) {
			return pos.z - 1 + QUARTER_ARC_LENGTH;
		}
		if (pos.x < 4) {
			return 4 + QUARTER_ARC_LENGTH + (Math.PI - Math.atan2(pos.z - 5, pos.x - 4)) / 2;
		}
		return pos.x + 2 * QUARTER_ARC_LENGTH;
	}

	private static void straightTrack(GameTestHelper helper) {
		for (int x = 0; x < 8; x++) {
			rail(helper, x, 1, 3, RailShape.EAST_WEST);
		}
	}

	private static void rail(GameTestHelper helper, int x, int y, int z, RailShape shape) {
		put(helper, x, y - 1, z, Blocks.STONE.defaultBlockState());
		put(helper, x, y, z, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, shape));
	}

	private static void put(GameTestHelper helper, int x, int y, int z, BlockState state) {
		helper.getLevel().setBlock(helper.absolutePos(new BlockPos(x, y, z)), state,
			Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
	}
}
