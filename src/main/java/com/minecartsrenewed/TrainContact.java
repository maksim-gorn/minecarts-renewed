package com.minecartsrenewed;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import com.minecartsrenewed.RailPath.Cursor;
import com.minecartsrenewed.Trains.Train;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;

final class TrainContact {
	private static final double MAX_SPEED = 0.4;
	private static final double CONTACT_GAP = 1.05;
	private static final double TURN_GAP = 1.25;
	private static final double EPSILON = 1.0E-6;

	private record Part(Train train, int direction, double mass) {
		static Part of(Train train, int direction) {
			return new Part(train, direction, train.carts.stream().mapToDouble(TrainMotion::mass).sum());
		}

		Cursor front() {
			return direction > 0 ? train.positions.getLast() : train.positions.getFirst().reversed();
		}

		AbstractMinecart leadingCart() {
			return direction > 0 ? train.carts.getLast() : train.carts.getFirst();
		}

		Part reversed() {
			return new Part(train, -direction, mass);
		}
	}

	private record Contact(Part target, double speed, double time, double distance, double clearance) {}

	static void move(ServerLevel level, Train source, double signedSpeed,
			Map<AbstractMinecart, Train> membership, Set<Train> moved,
			Map<AbstractMinecart, Train> pushed, Set<Train> aligning, Predicate<AbstractMinecart> suspended) {
		List<Part> parts = new ArrayList<>();
		parts.add(Part.of(source, signedSpeed > 0 ? 1 : -1));
		Set<AbstractMinecart> members = new HashSet<>(source.carts);
		double speed = Math.abs(signedSpeed);
		double remaining = 1;
		double mass = parts.getFirst().mass();
		moved.add(source);

		while (remaining > EPSILON && speed > EPSILON) {
			Part lead = parts.getLast();
			Contact contact = nearest(level, lead, speed, remaining, membership, moved, pushed, aligning, suspended, members);
			if (contact == null) {
				List<List<Cursor>> plan = plan(level, parts, speed * remaining, members);
				if (plan == null) {
					if (parts.size() != 1 || !Trains.tryDerail(level, source, lead.direction() * speed, speed * remaining)) {
						stop(parts);
					}
				} else {
					apply(parts, plan, speed);
				}
				return;
			}

			Part target = contact.target();
			double momentum = mass * speed + target.mass() * contact.speed();
			mass += target.mass();
			double impactSpeed = momentum / mass;
			members.addAll(target.train().carts);
			if (contact.time() > EPSILON || contact.clearance() > EPSILON) {
				List<List<Cursor>> approach = plan(level, parts, speed * contact.time(), members);
				// shortcut: a newly encountered train advances from its current pose, use a level-wide time queue if simultaneous impacts need exact timing.
				double targetDistance = contact.speed() * contact.time() + contact.clearance();
				List<Cursor> targetPlan = Trains.planShift(level, target.train(), target.direction() * targetDistance, members);
				if (approach == null || targetPlan == null) {
					stop(parts);
					return;
				}
				apply(parts, approach, impactSpeed);
				Trains.apply(target.train(), targetPlan, target.direction() * impactSpeed);
			}
			moved.add(target.train());
			if (target.train().carts.size() == 1) {
				pushed.put(target.leadingCart(), target.train());
			}
			parts.add(target);
			remaining -= contact.time();
			speed = Math.abs(impactSpeed);
			if (impactSpeed < 0) {
				parts.replaceAll(Part::reversed);
				parts = new ArrayList<>(parts.reversed());
			}
		}
		for (Part part : parts) {
			Trains.setVelocity(part.train(), part.direction() * speed);
		}
	}

	private static Contact nearest(ServerLevel level, Part lead, double speed, double remaining,
			Map<AbstractMinecart, Train> membership, Set<Train> moved,
			Map<AbstractMinecart, Train> pushed, Set<Train> aligning, Predicate<AbstractMinecart> suspended,
			Set<AbstractMinecart> members) {
		Cursor front = lead.front();
		double limit = TURN_GAP + (speed + MAX_SPEED) * remaining;
		AbstractMinecart leadingCart = lead.leadingCart();
		Contact nearest = null;
		for (AbstractMinecart cart : level.getEntitiesOfClass(AbstractMinecart.class,
				leadingCart.getBoundingBox().inflate(limit),
				cart -> cart.isAlive() && !members.contains(cart) && !suspended.test(cart))) {
			Train target = membership.get(cart);
			if (target == null) {
				target = pushed.get(cart);
			}
			Cursor pose;
			if (target == null) {
				pose = RailPath.project(level, cart);
				if (pose == null) {
					continue;
				}
				target = new Train(List.of(cart), List.of(), List.of(pose));
			} else if (target.derailment != null || moved.contains(target) || aligning.contains(target)) {
				continue;
			} else if (target.carts.getFirst() == cart) {
				pose = target.positions.getFirst();
			} else if (target.carts.getLast() == cart) {
				pose = target.positions.getLast();
			} else {
				continue;
			}

			double distance = RailPath.distanceForward(level, front, pose, limit);
			if (Double.isNaN(distance)) {
				continue;
			}
			Cursor facing = RailPath.advance(level, front, distance);
			if (facing == null) {
				continue;
			}
			int direction = facing.tangent().dot(pose.tangent()) >= 0 ? 1 : -1;
			if ((direction > 0 ? target.carts.getFirst() : target.carts.getLast()) != cart) {
				continue;
			}
			double targetSpeed = direction * TrainMotion.speed(level, target.carts, target.positions);
			double closingSpeed = speed - targetSpeed;
			double gap = front.tangent().dot(facing.tangent()) > 0.99 ? CONTACT_GAP : TURN_GAP;
			double travel = Math.max(0, distance - gap);
			double time;
			if (closingSpeed > EPSILON) {
				time = travel / closingSpeed;
			} else if (closingSpeed >= -EPSILON && travel <= EPSILON) {
				time = 0;
			} else {
				continue;
			}
			if (time <= remaining && (nearest == null || time < nearest.time()
					|| (time == nearest.time() && distance < nearest.distance()))) {
				nearest = new Contact(Part.of(target, direction), targetSpeed, time, distance, Math.max(0, gap - distance));
			}
		}
		return nearest;
	}

	private static List<List<Cursor>> plan(ServerLevel level, List<Part> parts, double distance, Set<AbstractMinecart> ignored) {
		List<List<Cursor>> result = new ArrayList<>(parts.size());
		for (Part part : parts) {
			List<Cursor> poses = Trains.planShift(level, part.train(), part.direction() * distance, ignored);
			if (poses == null) {
				return null;
			}
			result.add(poses);
		}
		return result;
	}

	private static void apply(List<Part> parts, List<List<Cursor>> plan, double speed) {
		for (int i = 0; i < parts.size(); i++) {
			Part part = parts.get(i);
			Trains.apply(part.train(), plan.get(i), part.direction() * speed);
		}
	}

	private static void stop(List<Part> parts) {
		for (Part part : parts) {
			Trains.setVelocity(part.train(), 0);
		}
	}

	private TrainContact() {}
}
