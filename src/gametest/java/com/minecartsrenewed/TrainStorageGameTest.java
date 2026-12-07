package com.minecartsrenewed;

import java.util.List;

import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.storage.SavedDataStorage;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;
import net.minecraft.world.phys.Vec3;

public class TrainStorageGameTest {
	@GameTest(maxTicks = 90)
	public void testSavedTrainWaitsForRecreatedCart(GameTestHelper helper) {
		track(helper);
		ServerLevel level = helper.getLevel();
		var first = helper.spawn(EntityTypes.MINECART, new Vec3(1.5, 1, 3.5));
		var second = helper.spawn(EntityTypes.MINECART, new Vec3(2.75, 1, 3.5));
		var restored = EntityTypes.MINECART.create(level, EntitySpawnReason.LOAD);
		Player player = player(helper, 1);
		Vec3 start = first.position();

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, first, second))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				TrainData.SavedTrain saved = readSaved(helper, first, second);
				helper.assertTrue(saved.paidLinks().equals(List.of(true)), "Disk data must retain the paid link");
				var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
				second.saveWithoutId(output);
				restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
				second.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
				first.setDeltaMovement(new Vec3(0.3, 0, 0));
			})
			.thenExecuteAfter(6, () -> {
				helper.assertTrue(Math.abs(first.getX() - start.x) < 0.02, "The remaining cart must wait during a partial unload");
				helper.assertTrue(level.addFreshEntity(restored), "The entity must load again with its original UUID");
			})
			.thenExecuteAfter(3, () -> first.setDeltaMovement(new Vec3(0.3, 0, 0)))
			.thenExecuteAfter(5, () -> {
				helper.assertTrue(first.getX() > start.x + 0.3, "The reloaded train must be able to move");
				helper.assertTrue(Math.abs(restored.getX() - first.getX() - 1.25) < 0.03, "The reloaded cart must preserve its spacing");
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
				click(player, restored);
				assertChains(helper, player, 1);
			})
			.thenSucceed();
	}

	@GameTest(maxTicks = 130)
	public void testDerailedTrainSavesAndReloadsItsRoute(GameTestHelper helper) {
		for (int x = 0; x < 8; x++) {
			helper.setBlock(x, 0, 3, Blocks.STONE);
			if (x < 3) {
				helper.setBlock(x, 1, 3, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
			}
		}
		ServerLevel level = helper.getLevel();
		var first = helper.spawn(EntityTypes.MINECART, new Vec3(1.25, 1, 3.5));
		var second = helper.spawn(EntityTypes.MINECART, new Vec3(2.5, 1, 3.5));
		var restored = EntityTypes.MINECART.create(level, EntitySpawnReason.LOAD);
		Player player = player(helper, 1);
		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, first, second))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(() -> {
				first.setDeltaMovement(new Vec3(0.4, 0, 0));
				second.setDeltaMovement(new Vec3(0.4, 0, 0));
			})
			.thenWaitUntil(() -> helper.assertTrue(helper.relativeVec(first.position()).x > 3.1,
				"Both carts must be off the rails before saving"))
			.thenExecute(() -> {
				var saved = readSaved(helper, first, second);
				helper.assertTrue(saved.derailment().isPresent() && saved.derailment().get().lead() > 1.25,
					"Disk data must preserve the shared off-rail trajectory");
				var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
				second.saveWithoutId(output);
				restored.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
				second.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
			})
			.thenExecuteAfter(2, () -> helper.assertTrue(level.addFreshEntity(restored), "Reload the off-rail cart with its original UUID"))
			.thenExecuteAfter(4, () -> {
				helper.assertTrue(Trains.manages(level, first) && Trains.manages(level, restored),
					"The reloaded off-rail train must remain linked");
				player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.SHEARS));
				click(player, restored);
				assertChains(helper, player, 1);
			})
			.thenSucceed();
	}

	private static TrainData.SavedTrain readSaved(GameTestHelper helper, AbstractMinecart first, AbstractMinecart second) {
		ServerLevel level = helper.getLevel();
		level.getDataStorage().saveAndJoin();
		try (SavedDataStorage reading = new SavedDataStorage(
				DimensionType.getStorageFolder(level.dimension(), level.getServer().getWorldPath(LevelResource.ROOT)).resolve("data"),
				level.getServer().getFixerUpper(), level.registryAccess())) {
			TrainData read = reading.get(TrainData.TYPE);
			helper.assertTrue(read != null, "Disk data must contain saved trains");
			return read.trains().stream()
				.filter(train -> train.carts().stream().map(TrainData.SavedCart::id).toList().equals(List.of(first.getUUID(), second.getUUID())))
				.findFirst().orElseThrow(() -> new IllegalStateException("Disk data must retain the train in UUID order"));
		}
	}

	@GameTest(maxTicks = 90)
	public void testDestroyingMiddleCartRefundsItsTwoLinks(GameTestHelper helper) {
		track(helper);
		var first = helper.spawn(EntityTypes.MINECART, new Vec3(1.5, 1, 3.5));
		var middle = helper.spawn(EntityTypes.MINECART, new Vec3(2.75, 1, 3.5));
		var last = helper.spawn(EntityTypes.MINECART, new Vec3(4, 1, 3.5));
		Player player = player(helper, 2);

		helper.startSequence()
			.thenIdle(2)
			.thenExecute(() -> couple(player, first, middle))
			.thenWaitUntil(() -> assertChains(helper, player, 1))
			.thenExecute(() -> couple(player, middle, last))
			.thenWaitUntil(() -> assertChains(helper, player, 0))
			.thenExecute(middle::discard)
			.thenExecuteAfter(3, () -> {
				int count = helper.getLevel().getEntitiesOfClass(ItemEntity.class, middle.getBoundingBox().inflate(2),
					item -> item.getItem().is(Items.IRON_CHAIN)).stream().mapToInt(item -> item.getItem().getCount()).sum();
				helper.assertValueEqual(2, count, "Destruction must refund each paid link exactly once");
				helper.assertTrue(!Trains.manages(helper.getLevel(), first) && !Trains.manages(helper.getLevel(), last),
					"Both surviving singleton carts must be released");
			})
			.thenSucceed();
	}

	private static void track(GameTestHelper helper) {
		for (int x = 0; x < 8; x++) {
			helper.setBlock(x, 0, 3, Blocks.STONE);
			helper.setBlock(x, 1, 3, Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, RailShape.EAST_WEST));
		}
	}

	private static Player player(GameTestHelper helper, int chains) {
		Player player = helper.makeMockPlayer(GameType.SURVIVAL);
		player.setPos(helper.absoluteVec(new Vec3(2.5, 1, 5.5)));
		player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_CHAIN, chains));
		return player;
	}

	private static void couple(Player player, AbstractMinecart first, AbstractMinecart second) {
		click(player, first);
		click(player, second);
	}

	private static void click(Player player, AbstractMinecart cart) {
		player.interactOn(cart, InteractionHand.MAIN_HAND, cart.position());
	}

	private static void assertChains(GameTestHelper helper, Player player, int expected) {
		helper.assertValueEqual(expected, player.getInventory().countItem(Items.IRON_CHAIN), "Chain count");
	}
}
