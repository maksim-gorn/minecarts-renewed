package com.minecartsrenewed.gametest;

import java.nio.file.Path;
import java.util.Properties;
import java.util.Set;

import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerConnection;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Eula;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RailBlock;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;

@SuppressWarnings("UnstableApiUsage")
public final class TrainClientGameTest implements FabricClientGameTest {
	private static final int Y = 180;

	private record Carts(int rear, int furnace) {}

	@Override
	public void runTest(ClientGameTestContext context) {
		try (var singleplayer = context.worldBuilder().create()) {
			rideTrain(context, singleplayer.getServer(), singleplayer.getConnection(), "singleplayer");
		}
		if (new Eula(Path.of("eula.txt")).hasAgreedToEULA()) {
			Properties properties = new Properties();
			properties.setProperty("server-ip", "127.0.0.1");
			try (var dedicated = context.worldBuilder().createServer(properties); var connection = dedicated.connect()) {
				rideTrain(context, dedicated, connection, "dedicated");
			}
		}
	}

	private static void rideTrain(ClientGameTestContext context, TestServerContext server, TestServerConnection connection,
			String name) {
		Carts carts = server.computeOnServer(ignored -> {
			var level = connection.getServerLevel();
			var player = connection.getServerPlayer();
			for (int x = 0; x < 13; x++) {
				for (int z = 2; z < 7; z++) {
					level.setBlockAndUpdate(new BlockPos(x, Y - 1, z), Blocks.STONE.defaultBlockState());
				}
			}
			for (int x = 0; x < 4; x++) {
				rail(level, x, 3, RailShape.EAST_WEST);
			}
			rail(level, 4, 3, RailShape.SOUTH_WEST);
			rail(level, 4, 4, RailShape.NORTH_SOUTH);
			rail(level, 4, 5, RailShape.NORTH_EAST);
			for (int x = 5; x < 13; x++) {
				rail(level, x, 5, RailShape.EAST_WEST);
			}
			var rear = EntityTypes.MINECART.create(level, EntitySpawnReason.LOAD);
			var furnace = EntityTypes.FURNACE_MINECART.create(level, EntitySpawnReason.LOAD);
			spawn(level, rear, 1.5);
			spawn(level, furnace, 2.95);
			player.setGameMode(GameType.SURVIVAL);
			player.teleportTo(level, 2.25, Y, 5.4, Set.of(), 180, 15, true);
			player.setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.IRON_CHAIN));
			return new Carts(rear.getId(), furnace.getId());
		});
		server.runCommand("time set noon");
		server.runCommand("weather clear");
		connection.waitForChunksRender();
		context.waitFor(client -> cart(client, carts.rear()) != null && cart(client, carts.furnace()) != null
			&& client.player.getMainHandItem().is(Items.IRON_CHAIN));
		click(context, carts.rear());
		connection.waitForServerboundPackets();
		click(context, carts.furnace());
		context.waitFor(client -> client.player.getMainHandItem().isEmpty());

		click(context, carts.rear());
		context.waitFor(client -> client.player.getVehicle() == cart(client, carts.rear()));
		server.runOnServer(ignored -> connection.getServerPlayer().setItemInHand(InteractionHand.MAIN_HAND, new ItemStack(Items.COAL)));
		context.waitFor(client -> client.player.getMainHandItem().is(Items.COAL));
		context.runOnClient(client -> client.options.setCameraType(CameraType.THIRD_PERSON_BACK));
		click(context, carts.furnace());
		context.waitFor(client -> client.player.getMainHandItem().isEmpty());

		var ride = new Ride(carts);
		context.waitFor(client -> ride.check(client).z > 4);
		context.takeScreenshot("minecarts-" + name + "-curve");
		ride.previous = null;
		context.waitFor(client -> ride.check(client).x > 5.3);
		context.takeScreenshot("minecarts-" + name + "-exit");
		context.runOnClient(client -> client.options.setCameraType(CameraType.FIRST_PERSON));
	}

	private static final class Ride {
		private final Carts carts;
		private Vec3 previous;
		private float previousYaw;

		Ride(Carts carts) {
			this.carts = carts;
		}

		Vec3 check(Minecraft client) {
			AbstractMinecart rear = cart(client, carts.rear());
			AbstractMinecart front = cart(client, carts.furnace());
			if (rear == null || front == null || client.player.getVehicle() != rear) {
				throw new AssertionError("The client must keep both carts and the rider in the train");
			}
			Vec3 position = rear.position();
			if (previous != null && (previous.distanceTo(position) > 0.85
					|| Math.abs(Mth.wrapDegrees(rear.getYRot() - previousYaw)) > 95)) {
				throw new AssertionError("Client moved or rotated the cart abruptly on the curve");
			}
			double separation = position.distanceTo(front.position());
			if (separation < 0.90 || separation > 1.55) {
				throw new AssertionError("Client rendered carts outside their expected separation: " + separation);
			}
			previous = position;
			previousYaw = rear.getYRot();
			return position;
		}
	}

	private static void rail(ServerLevel level, int x, int z, RailShape shape) {
		BlockPos pos = new BlockPos(x, Y, z);
		var state = Blocks.RAIL.defaultBlockState().setValue(RailBlock.SHAPE, shape);
		level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
		level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
	}

	private static void spawn(ServerLevel level, AbstractMinecart cart, double x) {
		cart.setPos(x, Y + 0.0625, 3.5);
		if (!level.addFreshEntity(cart)) {
			throw new AssertionError("Could not spawn a minecart");
		}
	}

	private static AbstractMinecart cart(Minecraft client, int id) {
		Entity entity = client.level.getEntity(id);
		return entity instanceof AbstractMinecart minecart ? minecart : null;
	}

	private static void click(ClientGameTestContext context, int id) {
		context.runOnClient(client -> {
			AbstractMinecart cart = cart(client, id);
			client.gameMode.interact(client.player, cart, new EntityHitResult(cart, cart.position()), InteractionHand.MAIN_HAND);
		});
	}
}
