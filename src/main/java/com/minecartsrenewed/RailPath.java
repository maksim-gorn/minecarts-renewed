package com.minecartsrenewed;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.level.block.BaseRailBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.phys.Vec3;
import com.minecartsrenewed.TrainData.SavedCart;

final class RailPath {
	private static final double EPSILON = 1.0E-6;
	private static final double QUARTER_TURN = Math.PI / 2;

	record Cursor(Segment segment, double distance) {
		Cursor reversed() {
			return new Cursor(segment.reversed(), segment.length - distance);
		}

		Vec3 position() {
			return segment.position(distance);
		}

		Vec3 tangent() {
			return segment.tangent(distance);
		}

		BlockPos block() {
			return segment.block;
		}
	}

	record End(Cursor cursor, double approach) {}

	static End endWithin(ServerLevel level, Cursor start, double distance) {
		Segment segment = start.segment;
		double approach = segment.length - start.distance;
		while (approach < distance && segment.valid(level)) {
			Segment next = segment.next(level);
			if (next == null) {
				BlockPos exit = segment.exitBlock();
				if (level.isPositionEntityTicking(exit) && shape(level, exit) == null && shape(level, exit.below()) == null) {
					return new End(new Cursor(segment, segment.length), approach);
				}
				return null;
			}
			approach += next.length;
			segment = next;
		}
		return null;
	}

	static Cursor project(ServerLevel level, AbstractMinecart cart) {
		return project(level, cart.position(), cart.getCurrentBlockPosOrRailBelow());
	}

	static Cursor projectForRerail(ServerLevel level, AbstractMinecart cart, double tolerance) {
		Cursor cursor = project(level, cart);
		Cursor above = project(level, cart.position(), BlockPos.containing(cart.position().add(0, tolerance, 0)));
		if (cursor == null || (above != null && above.position().distanceToSqr(cart.position())
				< cursor.position().distanceToSqr(cart.position()))) {
			return above;
		}
		return cursor;
	}

	private static Cursor project(ServerLevel level, Vec3 point, BlockPos block) {
		RailShape shape = shape(level, block);
		if (shape == null) {
			return null;
		}
		var exits = AbstractMinecart.exits(shape);
		Segment segment = new Segment(block, shape, exits.getFirst(), exits.getSecond());
		return new Cursor(segment, segment.project(point));
	}

	static Cursor restore(SavedCart cart) {
		var exits = AbstractMinecart.exits(cart.shape());
		Segment segment = new Segment(cart.block(), cart.shape(), exits.getFirst(), exits.getSecond());
		if (cart.reversed()) {
			segment = segment.reversed();
		}
		return new Cursor(segment, Math.min(cart.distance(), segment.length));
	}

	static SavedCart save(AbstractMinecart cart, Cursor cursor) {
		Segment segment = cursor.segment;
		boolean reversed = segment.entry.equals(AbstractMinecart.exits(segment.shape).getSecond());
		return new SavedCart(cart.getUUID(), segment.block, segment.shape, reversed, cursor.distance);
	}

	static Cursor advance(ServerLevel level, Cursor start, double distance) {
		if (distance < 0) {
			Cursor walked = advance(level, start.reversed(), -distance);
			return walked == null ? null : walked.reversed();
		}
		Segment segment = start.segment;
		double along = start.distance + distance;
		if (!segment.valid(level)) {
			return null;
		}
		while (along > segment.length + EPSILON) {
			along -= segment.length;
			segment = segment.next(level);
			if (segment == null) {
				return null;
			}
		}
		return new Cursor(segment, Math.min(along, segment.length));
	}

	static double distanceForward(ServerLevel level, Cursor from, Cursor to, double limit) {
		Segment segment = from.segment;
		double distanceToStart = -from.distance;
		while (distanceToStart <= limit && segment != null && segment.valid(level)) {
			if (segment.block.equals(to.block()) && segment.shape == to.segment.shape) {
				double target = segment.entry.equals(to.segment.entry) ? to.distance : segment.length - to.distance;
				double distance = distanceToStart + target;
				if (distance >= -EPSILON && distance <= limit + EPSILON) {
					return Math.max(0, distance);
				}
			}
			distanceToStart += segment.length;
			if (distanceToStart > limit) {
				break;
			}
			segment = segment.next(level);
		}
		return Double.NaN;
	}

	static boolean isSlopeSupport(ServerLevel level, Cursor cursor, BlockPos collision) {
		Segment segment = cursor.segment;
		if (segment.shape.isSlope() && segment.highSupport().equals(collision)) {
			return true;
		}
		// Near the crest the cart's box can reach the last support before its center clears it.
		Segment following = segment.next(level);
		Segment preceding = segment.reversed().next(level);
		return (following != null && following.shape.isSlope() && following.highSupport().equals(collision))
			|| (preceding != null && preceding.shape.isSlope() && preceding.highSupport().equals(collision));
	}

	private static RailShape shape(ServerLevel level, BlockPos block) {
		if (!level.isLoaded(block)) {
			return null;
		}
		BlockState state = level.getBlockState(block);
		return BaseRailBlock.isRail(state) && state.getBlock() instanceof BaseRailBlock rail
			? state.getValue(rail.getShapeProperty()) : null;
	}

	static final class Segment {
		private final BlockPos block;
		private final RailShape shape;
		private final Vec3i entry;
		private final Vec3i exit;
		private final Vec3 from;
		private final Vec3 to;
		private final Vec3 center;
		private final double length;

		private Segment(BlockPos block, RailShape shape, Vec3i entry, Vec3i exit) {
			this.block = block;
			this.shape = shape;
			this.entry = entry;
			this.exit = exit;
			this.from = port(entry);
			this.to = port(exit);
			boolean corner = entry.getX() != -exit.getX() && entry.getZ() != -exit.getZ();
			this.center = corner ? new Vec3(block.getX() + 0.5 + (entry.getX() + exit.getX()) * 0.5,
				from.y, block.getZ() + 0.5 + (entry.getZ() + exit.getZ()) * 0.5) : null;
			this.length = corner ? QUARTER_TURN / 2 : from.distanceTo(to);
		}

		private Vec3 port(Vec3i direction) {
			return new Vec3(block.getX() + 0.5 + direction.getX() * 0.5,
				block.getY() + 0.0625 + rise(direction), block.getZ() + 0.5 + direction.getZ() * 0.5);
		}

		private int rise(Vec3i direction) {
			return shape.isSlope() ? 1 + direction.getY() : 0;
		}

		private BlockPos highSupport() {
			Vec3i high = rise(entry) > rise(exit) ? entry : exit;
			return block.offset(high.getX(), 0, high.getZ());
		}

		private Segment reversed() {
			return new Segment(block, shape, exit, entry);
		}

		private boolean valid(ServerLevel level) {
			return shape(level, block) == shape;
		}

		private Segment next(ServerLevel level) {
			BlockPos high = exitBlock();
			Segment next = entering(level, high);
			return next != null ? next : entering(level, high.below());
		}

		private BlockPos exitBlock() {
			return block.offset(exit.getX(), rise(exit), exit.getZ());
		}

		private Segment entering(ServerLevel level, BlockPos block) {
			RailShape neighbor = shape(level, block);
			if (neighbor == null) {
				return null;
			}
			var exits = AbstractMinecart.exits(neighbor);
			Segment next = new Segment(block, neighbor, exits.getFirst(), exits.getSecond());
			if (to.equals(next.from)) {
				return next;
			}
			return to.equals(next.to) ? next.reversed() : null;
		}

		private Vec3 position(double distance) {
			if (center == null) {
				return from.lerp(to, distance / length);
			}
			double angle = distance * 2;
			return center.add(from.subtract(center).scale(Math.cos(angle))).add(to.subtract(center).scale(Math.sin(angle)));
		}

		private Vec3 tangent(double distance) {
			if (center == null) {
				return to.subtract(from).scale(1 / length);
			}
			double angle = distance * 2;
			return from.subtract(center).scale(-2 * Math.sin(angle)).add(to.subtract(center).scale(2 * Math.cos(angle)));
		}

		private double project(Vec3 position) {
			if (center == null) {
				Vec3 flat = to.subtract(from).horizontal();
				return Mth.clamp(position.subtract(from).dot(flat), 0, 1) * length;
			}
			Vec3 radial = position.subtract(center);
			double angle = Math.atan2(radial.dot(to.subtract(center)), radial.dot(from.subtract(center)));
			return Mth.clamp(angle, 0, QUARTER_TURN) / 2;
		}
	}
}
