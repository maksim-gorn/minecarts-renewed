package com.minecartsrenewed;

import java.util.ArrayList;
import java.util.List;

import com.minecartsrenewed.RailPath.Cursor;
import com.minecartsrenewed.TrainData.SavedDerailment;
import com.minecartsrenewed.Trains.Train;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

final class Derailment {
	private static final double EPSILON = 1.0E-6;
	private static final double DRAG = 0.94;
	private static final double GRAVITY = 0.04;
	private static final double MIN_SPEED = 0.012;

	private record Point(Vec3 position, double distance) {}

	record Pose(Vec3 position, Vec3 tangent, Cursor rail) {}

	private final Cursor edge;
	private final boolean forward;
	private final List<Point> trace;
	final double lead;
	private final double speed;
	private final double fall;

	private Derailment(Cursor edge, boolean forward, List<Point> trace, double lead, double speed, double fall) {
		this.edge = edge;
		this.forward = forward;
		this.trace = trace;
		this.lead = lead;
		this.speed = speed;
		this.fall = fall;
	}

	static Derailment start(ServerLevel level, Train train, double signedSpeed, double distance) {
		boolean forward = signedSpeed > 0;
		Cursor front = forward ? train.positions.getLast() : train.positions.getFirst().reversed();
		RailPath.End end = RailPath.endWithin(level, front, Math.abs(distance));
		if (end == null) {
			return null;
		}
		double advance = Math.abs(distance);
		double vertical = end.cursor().tangent().y * advance;
		return new Derailment(end.cursor(), forward, List.of(new Point(end.cursor().position(), 0)),
			-end.approach(), advance, vertical);
	}

	static Derailment restore(SavedDerailment saved) {
		List<Point> points = new ArrayList<>();
		double length = 0;
		for (Vec3 point : saved.points()) {
			if (!points.isEmpty()) {
				length += points.getLast().position().distanceTo(point);
			}
			points.add(new Point(point, length));
		}
		return new Derailment(RailPath.restore(saved.edge()), saved.forward(), List.copyOf(points), saved.lead(), 0, 0);
	}

	SavedDerailment save(Train train) {
		AbstractMinecart head = forward ? train.carts.getLast() : train.carts.getFirst();
		return new SavedDerailment(RailPath.save(head, edge), forward, trace.stream().map(Point::position).toList(), lead);
	}

	Derailment slice(int size, int from, int to) {
		double next = lead - Trains.GAP * (forward ? size - to : from);
		return next > EPSILON ? new Derailment(edge, forward, trace, next, speed, fall) : null;
	}

	Derailment stopped() {
		return new Derailment(edge, forward, trace, lead, 0, 0);
	}

	boolean atRest() {
		return speed == 0 && fall == 0;
	}

	Derailment advance(ServerLevel level, Train train) {
		Point end = trace.getLast();
		double available = end.distance() - lead;
		double nextSpeed = speed * DRAG;
		if (nextSpeed < MIN_SPEED) {
			nextSpeed = 0;
		}
		if (available > EPSILON && speed <= available) {
			return new Derailment(edge, forward, trace, lead + speed, nextSpeed, fall);
		}
		AbstractMinecart head = forward ? train.carts.getLast() : train.carts.getFirst();
		double horizontal = Math.max(0, speed - available);
		double gravity = Mth.clamp(fall - GRAVITY, -0.5, 0.5);
		Vec3 horizontalDirection = edge.tangent().horizontal().normalize();
		Vec3 desired = horizontalDirection.scale(horizontal).add(0, gravity, 0);
		AABB box = head.getBoundingBox().move(end.position().subtract(head.position()));
		if (!ticking(level, box.expandTowards(desired))) {
			return stopped();
		}
		Vec3 step = Entity.collideBoundingBox(head, desired, box, level, List.of());
		if (step.horizontalDistanceSqr() + EPSILON < desired.horizontalDistanceSqr()) {
			nextSpeed = 0;
		}
		double nextFall = Math.abs(step.y - gravity) > EPSILON ? 0 : gravity;
		if (step.lengthSqr() < EPSILON * EPSILON) {
			return new Derailment(edge, forward, trace, Math.max(0, lead), 0, nextFall);
		}
		List<Point> extended = new ArrayList<>(trace);
		double length = end.distance() + step.length();
		extended.add(new Point(end.position().add(step), length));
		return new Derailment(edge, forward, List.copyOf(extended), length, nextSpeed, nextFall);
	}

	Pose pose(ServerLevel level, double leadingDistance, int index, int size) {
		double distance = leadingDistance - Trains.GAP * (forward ? size - 1 - index : index);
		if (distance <= 0) {
			Cursor cursor = RailPath.advance(level, edge, distance);
			if (cursor == null) {
				return null;
			}
			return new Pose(cursor.position(), cursor.tangent(), forward ? cursor : cursor.reversed());
		}
		int low = 1;
		int high = trace.size() - 1;
		while (low < high) {
			int middle = (low + high) >>> 1;
			if (trace.get(middle).distance() < distance) {
				low = middle + 1;
			} else {
				high = middle;
			}
		}
		Point start = trace.get(low - 1);
		Point end = trace.get(low);
		double length = end.distance() - start.distance();
		double progress = Mth.clamp((distance - start.distance()) / length, 0, 1);
		return new Pose(start.position().lerp(end.position(), progress), end.position().subtract(start.position()).scale(1 / length), null);
	}

	Vec3 velocity(Pose pose) {
		return pose.tangent().scale(Math.hypot(speed, fall));
	}

	static boolean ticking(ServerLevel level, AABB bounds) {
		int y = Mth.floor(bounds.minY);
		int x = Mth.floor(bounds.minX);
		int z = Mth.floor(bounds.minZ);
		int endX = Mth.floor(bounds.maxX);
		int endZ = Mth.floor(bounds.maxZ);
		return level.isPositionEntityTicking(new BlockPos(x, y, z))
			&& level.isPositionEntityTicking(new BlockPos(x, y, endZ))
			&& level.isPositionEntityTicking(new BlockPos(endX, y, z))
			&& level.isPositionEntityTicking(new BlockPos(endX, y, endZ));
	}
}
