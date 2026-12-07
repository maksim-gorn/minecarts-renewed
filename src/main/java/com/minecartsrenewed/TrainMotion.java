package com.minecartsrenewed;

import java.util.List;

import com.minecartsrenewed.RailPath.Cursor;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecartContainer;
import net.minecraft.world.entity.vehicle.minecart.MinecartFurnace;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.PoweredRailBlock;
import net.minecraft.world.phys.Vec3;

final class TrainMotion {
	private static final double MAX_SPEED = 0.4;

	static double speed(ServerLevel level, List<AbstractMinecart> carts, List<Cursor> positions) {
		double totalMass = 0;
		double momentum = 0;
		double force = 0;
		double brakingMass = 0;
		int boosters = 0;
		double startForce = 0;
		for (int i = 0; i < carts.size(); i++) {
			AbstractMinecart cart = carts.get(i);
			Cursor cursor = positions.get(i);
			Vec3 tangent = cursor.tangent();
			double mass = mass(cart);
			totalMass += mass;
			momentum += mass * cart.getDeltaMovement().dot(tangent.horizontal()) / tangent.horizontalDistanceSqr();
			force -= 0.0078125 * mass * Math.signum(tangent.y);
			if (cart instanceof MinecartFurnace furnace) {
				double push = furnace.push.dot(tangent.horizontal());
				if (Math.abs(push) > 1.0E-6) {
					force += Math.copySign(0.06, push);
				}
			}
			if (!level.isLoaded(cursor.block())) {
				return 0;
			}
			var state = level.getBlockState(cursor.block());
			if (state.is(Blocks.POWERED_RAIL)) {
				if (state.getValue(PoweredRailBlock.POWERED)) {
					boosters++;
					startForce += 0.02 * Math.signum(cart.getRedstoneDirection(cursor.block()).dot(tangent));
				} else {
					brakingMass += mass;
				}
			}
		}
		double speed = momentum / totalMass;
		if (Math.abs(speed) > 0.01) {
			force += Math.copySign(0.06 * boosters, speed);
		} else {
			force += startForce;
		}
		double brakeShare = brakingMass / totalMass;
		double next = (speed * 0.96 + force / totalMass) * (1 - 0.5 * brakeShare);
		if (Math.abs(next) < 0.03 * brakeShare || (force == 0 && Math.abs(next) < 0.002)) {
			return 0;
		}
		return Mth.clamp(next, -MAX_SPEED, MAX_SPEED);
	}

	static double mass(AbstractMinecart cart) {
		double cargo = 0;
		if (cart instanceof AbstractMinecartContainer container && container.getContainerLootTable() == null) {
			cargo = AbstractContainerMenu.getRedstoneSignalFromContainer(container) / 15.0;
		}
		return 1 + cargo + 0.5 * cart.getPassengers().size();
	}

	static void turnFurnace(AbstractMinecart cart, Vec3 previous, Vec3 next) {
		if (cart instanceof MinecartFurnace furnace) {
			double direction = furnace.push.dot(previous.horizontal());
			if (Math.abs(direction) > 1.0E-6) {
				furnace.push = next.horizontal().normalize().scale(Math.copySign(furnace.push.horizontalDistance(), direction));
			}
		}
	}

	private TrainMotion() {}
}
