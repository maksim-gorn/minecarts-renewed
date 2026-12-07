package com.minecartsrenewed.gametest;

import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestSequence;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;

public class VanillaCartGameTest {
	private static final double GAP = 1.25;
	private static final int Z = 3;

	@GameTest(maxTicks = 90)
	public void testCargoAndPassengersStillWorkInMixedTrain(GameTestHelper helper) {
		track(helper);
		var rideable = helper.spawn(EntityTypes.MINECART, cartPos(0));
		var chest = helper.spawn(EntityTypes.CHEST_MINECART, cartPos(1));
		var hopper = helper.spawn(EntityTypes.HOPPER_MINECART, cartPos(2));
		var furnace = helper.spawn(EntityTypes.FURNACE_MINECART, cartPos(3));
		List<AbstractMinecart> train = List.of(rideable, chest, hopper, furnace);
		Player player = player(helper, GameType.SURVIVAL, train.size() - 1);
		chest.setItem(0, new ItemStack(Items.DIAMOND, 3));
		double startingX = rideable.getX();
		couple(helper, player, train)
			.thenExecute(() -> helper.spawnItem(Items.IRON_INGOT, helper.relativeVec(hopper.position()).add(0, 0.1, 0)))
			.thenWaitUntil(() -> helper.assertValueEqual(1, hopper.countItem(Items.IRON_INGOT),
				"The coupled hopper should still pick up items"))
			.thenExecute(() -> {
				var passenger = helper.spawn(EntityTypes.PIG, new Vec3(1.5, 1, Z + 2.5));
				helper.assertTrue(passenger.startRiding(rideable, true, true), "The regular minecart should accept a passenger");
				for (AbstractMinecart cart : train) {
					cart.setDeltaMovement(new Vec3(0.15, 0, 0));
				}
			})
			.thenWaitUntil(() -> helper.assertTrue(rideable.getX() > startingX + 0.35, "The four vanilla types should travel as one train"))
			.thenExecute(() -> {
				assertGaps(helper, train);
				helper.assertTrue(rideable.hasPassenger(entity -> entity.getType() == EntityTypes.PIG),
					"The ordinary cart must retain its passenger while moving");
				helper.assertValueEqual(3, chest.getItem(0).getCount(), "The chest should retain its inventory");
				helper.assertValueEqual(1, hopper.countItem(Items.IRON_INGOT), "The hopper should retain its inventory");
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 80)
	public void testTechnicalCartsCoupleAndActivatorPrimesTnt(GameTestHelper helper) {
		track(helper);
		var command = helper.spawn(EntityTypes.COMMAND_BLOCK_MINECART, cartPos(0));
		var spawner = helper.spawn(EntityTypes.SPAWNER_MINECART, cartPos(1));
		var tnt = helper.spawn(EntityTypes.TNT_MINECART, cartPos(2));
		List<AbstractMinecart> train = List.of(command, spawner, tnt);
		Player player = player(helper, GameType.SURVIVAL, train.size() - 1);
		couple(helper, player, train)
			.thenExecute(() -> {
				assertGaps(helper, train);
				helper.setBlock(4, 0, Z, Blocks.REDSTONE_BLOCK);
				helper.setBlock(4, 1, Z, Blocks.ACTIVATOR_RAIL.defaultBlockState()
					.setValue(PoweredRailBlock.SHAPE, RailShape.EAST_WEST).setValue(PoweredRailBlock.POWERED, true));
			})
			.thenWaitUntil(() -> helper.assertTrue(tnt.isPrimed(), "An activator rail must still prime a coupled TNT cart"))
			.thenExecute(tnt::discard)
			.thenSucceed();
	}

	@GameTest(maxTicks = 60)
	public void testCreativeLinkCostsAndRefundsNothing(GameTestHelper helper) {
		track(helper);
		var first = helper.spawn(EntityTypes.MINECART, cartPos(0));
		var second = helper.spawn(EntityTypes.MINECART, cartPos(1));
		Player player = player(helper, GameType.CREATIVE, 1);
		player.getAbilities().instabuild = true;
		double startingX = second.getX();
		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> {
				click(player, first);
				click(player, second);
			})
			.thenExecuteAfter(4, () -> first.setDeltaMovement(new Vec3(0.2, 0, 0)))
			.thenWaitUntil(() -> helper.assertTrue(second.getX() > startingX + 0.2, "The creative link should really transmit motion"))
			.thenExecute(() -> {
				helper.assertValueEqual(1, chainCount(player), "Creative coupling must leave the chain in hand");
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
				click(player, first);
				helper.assertValueEqual(0, chainCount(player), "Cutting a free link must not create a new chain");
			})
			.thenSucceed();
	}

	private static GameTestSequence couple(GameTestHelper helper, Player player, List<AbstractMinecart> carts) {
		var sequence = helper.startSequence().thenIdle(2);
		for (int index = 1; index < carts.size(); index++) {
			AbstractMinecart rear = carts.get(index - 1);
			AbstractMinecart front = carts.get(index);
			int remaining = carts.size() - index - 1;
			sequence.thenExecute(() -> {
				click(player, rear);
				click(player, front);
			}).thenWaitUntil(() -> helper.assertValueEqual(remaining, chainCount(player), "The selected vanilla types should couple"));
		}
		return sequence;
	}

	private static void assertGaps(GameTestHelper helper, List<AbstractMinecart> carts) {
		for (int index = 1; index < carts.size(); index++) {
			helper.assertTrue(Math.abs(carts.get(index).getX() - carts.get(index - 1).getX() - GAP) < 0.045,
				"The vanilla carts should retain the standard spacing");
		}
	}

	private static Vec3 cartPos(int index) {
		return new Vec3(1.5 + GAP * index, 1, Z + 0.5);
	}

	private static void track(GameTestHelper helper) {
		for (int x = 0; x < 8; x++) {
			helper.setBlock(x, 0, Z, Blocks.STONE);
			helper.setBlock(x, 1, Z, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
		}
	}

	private static Player player(GameTestHelper helper, GameType mode, int chains) {
		Player player = helper.makeMockPlayer(mode);
		player.setPos(helper.absoluteVec(new Vec3(3.5, 1, Z + 2.5)));
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_CHAIN, chains));
		return player;
	}

	private static void click(Player player, AbstractMinecart cart) {
		player.interactOn(cart, InteractionHand.MAIN_HAND, cart.position());
	}

	private static int chainCount(Player player) {
		return player.getInventory().countItem(Items.IRON_CHAIN);
	}
}
