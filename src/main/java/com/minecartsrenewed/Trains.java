package com.minecartsrenewed;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

import com.minecartsrenewed.RailPath.Cursor;
import com.minecartsrenewed.TrainData.SavedCart;
import com.minecartsrenewed.TrainData.SavedDerailment;
import com.minecartsrenewed.TrainData.SavedTrain;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class Trains {
	static final double GAP = 1.25;
	private static final double RERAIL_TOLERANCE = 0.25;
	private static final double MAX_LINK_DISTANCE = 2.0;
	private static final double ALIGNMENT_STEP = 0.125;
	private static final double STOP_SPEED = 0.002;
	private static final Map<ServerLevel, Trains> LEVELS = new HashMap<>();

	private final TrainData data;
	private final Map<Player, AbstractMinecart> selections = new WeakHashMap<>();
	private final Map<AbstractMinecart, Train> membership = new HashMap<>();
	private final Set<Train> trains = new HashSet<>();
	private final List<Alignment> alignments = new ArrayList<>();
	private final Map<AbstractMinecart, Train> pushed = new HashMap<>();
	private final Set<SavedTrain> suspended = new HashSet<>();
	private final Map<UUID, SavedTrain> suspendedCarts = new HashMap<>();
	private final Set<SavedTrain> resumeCandidates = new HashSet<>();
	private boolean changed;

	static final class Train {
		final List<AbstractMinecart> carts;
		private final List<Boolean> paidLinks;
		List<Cursor> positions;
		Derailment derailment;
		private boolean moved;

		Train(List<AbstractMinecart> carts, List<Boolean> paidLinks, List<Cursor> positions) {
			this.carts = carts;
			this.paidLinks = paidLinks;
			this.positions = positions;
		}

		Train reversed() {
			return new Train(carts.reversed(), paidLinks.reversed(), positions.reversed().stream().map(Cursor::reversed).toList());
		}
	}

	private record Alignment(Player player, InteractionHand hand, Train first, Train second, double remaining) {}

	private Trains(ServerLevel level) {
		data = TrainData.get(level);
		data.trains().forEach(this::suspend);
	}

	public static void load(ServerLevel level) {
		LEVELS.computeIfAbsent(level, Trains::new);
	}

	public static void unload(ServerLevel level) {
		LEVELS.remove(level);
	}

	public static boolean manages(ServerLevel level, AbstractMinecart cart) {
		Trains state = LEVELS.get(level);
		return state != null && (state.membership.containsKey(cart) || state.pushed.containsKey(cart)
			|| state.suspendedCarts.containsKey(cart.getUUID()));
	}

	public static void entityLoaded(ServerLevel level, Entity entity) {
		Trains state = LEVELS.get(level);
		if (state != null && entity instanceof AbstractMinecart cart) {
			SavedTrain saved = state.suspendedCarts.get(cart.getUUID());
			if (saved != null) {
				cart.setDeltaMovement(Vec3.ZERO);
				state.resumeCandidates.add(saved);
			}
		}
	}

	public static void entityUnloaded(ServerLevel level, Entity entity) {
		Trains state = LEVELS.get(level);
		if (state != null && entity instanceof AbstractMinecart cart) {
			state.depart(level, cart);
		}
	}

	public static void interact(ServerLevel level, Player player, InteractionHand hand, AbstractMinecart cart) {
		if (AbstractMinecart.useExperimentalMovement(level)) {
			tell(player, "Minecart Improvements must be disabled to couple minecarts.");
			return;
		}
		Trains state = LEVELS.computeIfAbsent(level, Trains::new);
		if (state.suspendedCarts.containsKey(cart.getUUID())) {
			tell(player, "This train is waiting for its other carts to load.");
			return;
		}
		if (player.getItemInHand(hand).is(Items.SHEARS)) {
			state.cut(level, player, cart);
		} else {
			state.select(level, player, hand, cart);
		}
		state.persist();
	}

	private void select(ServerLevel level, Player player, InteractionHand hand, AbstractMinecart cart) {
		AbstractMinecart first = selections.remove(player);
		if (first == cart) {
			tell(player, "Minecart selection cancelled.");
			return;
		}
		if (first == null || !first.isAlive()) {
			selections.put(player, cart);
			tell(player, "First minecart selected.");
			return;
		}
		if (suspendedCarts.containsKey(first.getUUID()) || busy(first) || busy(cart)) {
			tell(player, "These minecarts are already aligning.");
			return;
		}
		Train left = membership.get(first);
		Train right = membership.get(cart);
		Train a = towardJoint(level, left, first, true);
		Train b = towardJoint(level, right, cart, false);
		if ((left != null && left == right) || a == null || b == null || !stopped(a) || !stopped(b)) {
			tell(player, "Both train ends must be stationary and face each other.");
			return;
		}
		double gap = distanceBetween(level, a, b);
		if (Double.isNaN(gap) && left == null) {
			a = a.reversed();
			gap = distanceBetween(level, a, b);
		}
		if (!(gap > 0) || gap > MAX_LINK_DISTANCE) {
			tell(player, "Choose two different train ends within two blocks along the same track.");
			return;
		}
		Cursor joint = RailPath.advance(level, a.positions.getLast(), gap);
		if (joint == null) {
			tell(player, "The track is blocked.");
			return;
		}
		if (joint.tangent().dot(b.positions.getFirst().tangent()) < 0) {
			if (right != null) {
				tell(player, "The train ends must face each other.");
				return;
			}
			b = b.reversed();
		}
		double remaining = GAP - gap;
		if (planShift(level, b, remaining) == null) {
			tell(player, "The track is blocked.");
			return;
		}
		if (left != null) {
			remove(left);
		}
		if (right != null) {
			remove(right);
		}
		add(a);
		add(b);
		alignments.add(new Alignment(player, hand, a, b, remaining));
	}

	private static double distanceBetween(ServerLevel level, Train first, Train second) {
		return RailPath.distanceForward(level, first.positions.getLast(), second.positions.getFirst(), MAX_LINK_DISTANCE);
	}

	private static Train towardJoint(ServerLevel level, Train train, AbstractMinecart cart, boolean last) {
		if (train == null) {
			Cursor cursor = RailPath.project(level, cart);
			return cursor == null ? null : new Train(List.of(cart), List.of(), List.of(cursor));
		}
		if (train.derailment != null) {
			return null;
		}
		if ((last ? train.carts.getFirst() : train.carts.getLast()) == cart) {
			train = train.reversed();
		}
		return (last ? train.carts.getLast() : train.carts.getFirst()) == cart ? train : null;
	}

	private static boolean stopped(Train train) {
		return train.carts.stream().allMatch(cart -> cart.getDeltaMovement().horizontalDistanceSqr() <= STOP_SPEED * STOP_SPEED);
	}

	private boolean busy(AbstractMinecart cart) {
		Train train = membership.get(cart);
		return train != null && alignments.stream().anyMatch(a -> a.first() == train || a.second() == train);
	}

	public static void tick(ServerLevel level) {
		Trains state = LEVELS.get(level);
		if (state != null) {
			state.step(level);
		}
	}

	private void step(ServerLevel level) {
		pushed.clear();
		for (SavedTrain saved : List.copyOf(resumeCandidates)) {
			resume(level, saved);
		}
		resumeCandidates.clear();
		Set<Train> aligning = new HashSet<>();
		for (int index = alignments.size() - 1; index >= 0; index--) {
			Alignment alignment = alignments.get(index);
			aligning.add(alignment.first());
			aligning.add(alignment.second());
			Alignment next = align(level, alignment);
			if (next == null) {
				alignments.remove(index);
			} else {
				alignments.set(index, next);
			}
		}
		Map<Train, Double> speeds = new HashMap<>();
		for (Train train : List.copyOf(trains)) {
			int removed = indexOfRemovedCart(train);
			if (removed >= 0) {
				depart(level, train.carts.get(removed));
			} else if (train.derailment != null) {
				tickDerailment(level, train);
			} else if (!aligning.contains(train)) {
				double speed = train.positions.stream().allMatch(pos -> level.isPositionEntityTicking(pos.block()))
					? TrainMotion.speed(level, train.carts, train.positions) : 0;
				speeds.put(train, speed);
			}
		}
		Set<Train> moved = new HashSet<>();
		var order = Comparator.<Map.Entry<Train, Double>>comparingDouble(e -> -Math.abs(e.getValue()))
			.thenComparingInt(e -> e.getKey().carts.getFirst().getId());
		speeds.entrySet().stream().sorted(order).forEach(entry -> {
			Train train = entry.getKey();
			if (moved.contains(train) || !trains.contains(train)) {
				return;
			}
			double speed = entry.getValue();
			if (speed == 0) {
				setVelocity(train, 0);
			} else {
				TrainContact.move(level, train, speed, membership, moved, pushed, aligning,
					cart -> suspendedCarts.containsKey(cart.getUUID()));
			}
		});
		persist();
	}

	private Alignment align(ServerLevel level, Alignment alignment) {
		Train a = alignment.first();
		Train b = alignment.second();
		Player player = alignment.player();
		ItemStack chain = player.getItemInHand(alignment.hand());
		double step = Mth.clamp(alignment.remaining(), -ALIGNMENT_STEP, ALIGNMENT_STEP);
		List<Cursor> first = planShift(level, a, 0);
		List<Cursor> next = planShift(level, b, step);
		if (!player.isAlive() || player.level() != level || !chain.is(Items.IRON_CHAIN)
				|| Double.isNaN(distanceBetween(level, a, b)) || first == null || next == null) {
			cancel(alignment);
			return null;
		}
		apply(a, first, 0);
		apply(b, next, 0);
		if (step != alignment.remaining()) {
			return new Alignment(player, alignment.hand(), a, b, alignment.remaining() - step);
		}
		boolean paid = !player.getAbilities().instabuild;
		if (paid) {
			chain.shrink(1);
		}
		List<AbstractMinecart> carts = new ArrayList<>(a.carts);
		carts.addAll(b.carts);
		List<Cursor> positions = new ArrayList<>(a.positions);
		positions.addAll(b.positions);
		List<Boolean> links = new ArrayList<>(a.paidLinks);
		links.add(paid);
		links.addAll(b.paidLinks);
		remove(a);
		remove(b);
		add(new Train(List.copyOf(carts), List.copyOf(links), List.copyOf(positions)));
		tell(player, "Minecarts coupled.");
		return null;
	}

	private void cancel(Alignment alignment) {
		releaseSingle(alignment.first());
		releaseSingle(alignment.second());
		tell(alignment.player(), "Coupling cancelled.");
	}

	private void releaseSingle(Train train) {
		if (train.carts.size() == 1) {
			remove(train);
		}
	}

	private static List<Cursor> planShift(ServerLevel level, Train train, double distance) {
		return planShift(level, train, distance, Set.of());
	}

	static List<Cursor> planShift(ServerLevel level, Train train, double distance, Set<AbstractMinecart> ignored) {
		Set<AbstractMinecart> members = new HashSet<>(ignored);
		members.addAll(train.carts);
		int steps = Math.max(1, Mth.ceil(Math.abs(distance) / ALIGNMENT_STEP));
		List<Cursor> result = new ArrayList<>(train.carts.size());
		for (int step = 1; step <= steps; step++) {
			result.clear();
			Cursor cursor = RailPath.advance(level, train.positions.getFirst(), distance * step / steps);
			for (int i = 0; i < train.carts.size(); i++) {
				AbstractMinecart cart = train.carts.get(i);
				if (cursor == null || !level.isPositionEntityTicking(cursor.block())
						|| !cart.isAlive() || !canOccupy(level, cart, cursor, members)) {
					return null;
				}
				result.add(cursor);
				if (i + 1 < train.carts.size()) {
					cursor = RailPath.advance(level, cursor, GAP);
				}
			}
		}
		return result;
	}

	private static boolean canOccupy(ServerLevel level, AbstractMinecart cart, Cursor cursor, Set<AbstractMinecart> members) {
		return canOccupy(level, cart, cursor.position(), cursor, members);
	}

	private static boolean canOccupy(ServerLevel level, AbstractMinecart cart, Vec3 point, Cursor cursor, Set<AbstractMinecart> members) {
		AABB box = cart.getBoundingBox().move(point.subtract(cart.position()));
		if (cursor == null && !Derailment.ticking(level, box)) {
			return false;
		}
		for (var collision : level.getBlockCollisions(cart, box)) {
			if (cursor == null || !RailPath.isSlopeSupport(level, cursor, BlockPos.containing(collision.bounds().getCenter()))) {
				return false;
			}
		}
		return level.noBorderCollision(cart, box)
			&& level.getEntities(cart, box, other -> !members.contains(other) && cart.canCollideWith(other)).isEmpty();
	}

	static void apply(Train train, List<Cursor> next, double speed) {
		for (int i = 0; i < train.carts.size(); i++) {
			AbstractMinecart cart = train.carts.get(i);
			Cursor cursor = next.get(i);
			Vec3 tangent = cursor.tangent();
			TrainMotion.turnFurnace(cart, train.positions.get(i).tangent(), tangent);
			place(cart, cursor.position(), tangent, tangent.scale(speed));
		}
		train.positions = next;
		train.moved = true;
	}

	private static void place(AbstractMinecart cart, Vec3 position, Vec3 tangent, Vec3 velocity) {
		cart.setPos(position);
		if (tangent.horizontalDistanceSqr() > 1.0E-6) {
			float yaw = (float) Math.toDegrees(Math.atan2(tangent.z, tangent.x));
			if (Math.abs(Mth.wrapDegrees(yaw - cart.getYRot())) > 90) {
				yaw += 180;
			}
			cart.setYRot(Mth.wrapDegrees(yaw));
		}
		cart.setDeltaMovement(velocity);
	}

	static boolean tryDerail(ServerLevel level, Train train, double speed, double distance) {
		Derailment start = Derailment.start(level, train, speed, distance);
		if (start == null) {
			return false;
		}
		Derailment next = start.advance(level, train);
		return next.lead > 0 && applyDerailment(level, train, start.lead, next);
	}

	private static void tickDerailment(ServerLevel level, Train train) {
		Derailment current = train.derailment;
		if (current.atRest() && rerail(level, train)) {
			return;
		}
		Derailment next = current.advance(level, train);
		if (next.lead <= current.lead || !applyDerailment(level, train, current.lead, next)) {
			train.derailment = current.stopped();
			setVelocity(train, 0);
		}
	}

	private static boolean applyDerailment(ServerLevel level, Train train, double previousLead, Derailment next) {
		Set<AbstractMinecart> members = Set.copyOf(train.carts);
		List<Derailment.Pose> poses = new ArrayList<>(train.carts.size());
		int steps = Math.max(1, Mth.ceil((next.lead - previousLead) / ALIGNMENT_STEP));
		for (int step = 1; step <= steps; step++) {
			poses.clear();
			double distance = Mth.lerp((double) step / steps, previousLead, next.lead);
			for (int index = 0; index < train.carts.size(); index++) {
				Derailment.Pose pose = next.pose(level, distance, index, train.carts.size());
				if (pose == null || (pose.rail() != null && !level.isPositionEntityTicking(pose.rail().block()))
						|| !canOccupy(level, train.carts.get(index), pose.position(), pose.rail(), members)) {
					return false;
				}
				poses.add(pose);
			}
		}
		List<Cursor> positions = new ArrayList<>(train.positions);
		for (int index = 0; index < poses.size(); index++) {
			Derailment.Pose pose = poses.get(index);
			AbstractMinecart cart = train.carts.get(index);
			if (pose.rail() != null) {
				TrainMotion.turnFurnace(cart, positions.get(index).tangent(), pose.rail().tangent());
				positions.set(index, pose.rail());
			}
			place(cart, pose.position(), pose.tangent(), next.velocity(pose));
		}
		train.positions = positions;
		train.derailment = next;
		train.moved = true;
		return true;
	}

	private static boolean rerail(ServerLevel level, Train train) {
		Cursor first = RailPath.projectForRerail(level, train.carts.getFirst(), RERAIL_TOLERANCE);
		if (first == null) {
			return false;
		}
		List<Cursor> next = rerailAlong(level, train, first);
		if (next == null) {
			next = rerailAlong(level, train, first.reversed());
		}
		if (next == null) {
			return false;
		}
		apply(train, next, 0);
		train.derailment = null;
		return true;
	}

	private static List<Cursor> rerailAlong(ServerLevel level, Train train, Cursor first) {
		Set<AbstractMinecart> members = Set.copyOf(train.carts);
		List<Cursor> positions = new ArrayList<>(train.carts.size());
		Cursor cursor = first;
		for (int index = 0; index < train.carts.size(); index++) {
			AbstractMinecart cart = train.carts.get(index);
			if (cursor == null || !level.isPositionEntityTicking(cursor.block())
					|| cursor.position().distanceToSqr(cart.position()) > RERAIL_TOLERANCE * RERAIL_TOLERANCE
					|| !canOccupy(level, cart, cursor, members)) {
				return null;
			}
			positions.add(cursor);
			if (index + 1 < train.carts.size()) {
				cursor = RailPath.advance(level, cursor, GAP);
			}
		}
		return positions;
	}

	static void setVelocity(Train train, double speed) {
		for (int i = 0; i < train.carts.size(); i++) {
			train.carts.get(i).setDeltaMovement(train.positions.get(i).tangent().scale(speed));
		}
	}

	private void cut(ServerLevel level, Player player, AbstractMinecart cart) {
		cancelAlignment(cart);
		Train train = membership.get(cart);
		if (train != null) {
			split(level, player, train, train.carts.indexOf(cart));
			tell(player, "Minecart uncoupled.");
		}
	}

	private void cancelAlignment(AbstractMinecart cart) {
		if (busy(cart)) {
			for (int index = alignments.size() - 1; index >= 0; index--) {
				Alignment a = alignments.get(index);
				if (a.first().carts.contains(cart) || a.second().carts.contains(cart)) {
					alignments.remove(index);
					cancel(a);
				}
			}
		}
	}

	private void split(ServerLevel level, Player player, Train train, int index) {
		remove(train);
		List<AbstractMinecart> carts = train.carts;
		List<Boolean> links = train.paidLinks;
		if (index > 1) {
			add(fragment(train, 0, index));
		}
		if (carts.size() - index > 2) {
			add(fragment(train, index + 1, carts.size()));
		}
		refund(level, player, carts.get(index).position(), paidLinksAt(links, index));
	}

	private static Train fragment(Train source, int from, int to) {
		Train part = new Train(source.carts.subList(from, to), source.paidLinks.subList(from, to - 1),
			source.positions.subList(from, to));
		if (source.derailment != null) {
			part.derailment = source.derailment.slice(source.carts.size(), from, to);
		}
		return part;
	}

	private static int paidLinksAt(List<Boolean> links, int index) {
		return (index > 0 && links.get(index - 1) ? 1 : 0) + (index < links.size() && links.get(index) ? 1 : 0);
	}

	private static void refund(ServerLevel level, Player player, Vec3 position, int paid) {
		if (paid > 0) {
			ItemStack chains = new ItemStack(Items.IRON_CHAIN, paid);
			if (player != null) {
				player.getInventory().add(chains);
			}
			if (!chains.isEmpty()) {
				Vec3 drop = player == null ? position : player.position();
				level.addFreshEntity(new ItemEntity(level, drop.x, drop.y, drop.z, chains));
			}
		}
	}

	private static int indexOfRemovedCart(Train train) {
		for (int index = 0; index < train.carts.size(); index++) {
			if (!train.carts.get(index).isAlive()) {
				return index;
			}
		}
		return -1;
	}

	private void add(Train train) {
		trains.add(train);
		train.carts.forEach(cart -> membership.put(cart, train));
		changed = true;
	}

	private void remove(Train train) {
		trains.remove(train);
		train.carts.forEach(membership::remove);
		changed = true;
	}

	private void depart(ServerLevel level, AbstractMinecart cart) {
		cancelAlignment(cart);
		Train train = membership.get(cart);
		Entity.RemovalReason reason = cart.getRemovalReason();
		boolean permanent = reason != null && !reason.shouldSave();
		if (train != null) {
			if (permanent) {
				split(level, null, train, train.carts.indexOf(cart));
			} else {
				setVelocity(train, 0);
				remove(train);
				suspend(snapshot(train));
			}
		} else if (permanent) {
			SavedTrain saved = suspendedCarts.get(cart.getUUID());
			if (saved != null) {
				splitSuspended(level, cart, saved);
			}
		}
		persist();
	}

	private void splitSuspended(ServerLevel level, AbstractMinecart cart, SavedTrain saved) {
		int index = 0;
		while (!saved.carts().get(index).id().equals(cart.getUUID())) {
			index++;
		}
		forget(saved);
		List<SavedCart> carts = saved.carts();
		List<Boolean> links = saved.paidLinks();
		if (index > 1) {
			suspend(savedFragment(saved, 0, index));
		}
		if (carts.size() - index > 2) {
			suspend(savedFragment(saved, index + 1, carts.size()));
		}
		refund(level, null, cart.position(), paidLinksAt(links, index));
	}

	private static SavedTrain savedFragment(SavedTrain source, int from, int to) {
		Optional<SavedDerailment> part = source.derailment().flatMap(route -> {
			double lead = route.lead() - GAP * (route.forward() ? source.carts().size() - to : from);
			return lead > 0 ? Optional.of(new SavedDerailment(route.edge(), route.forward(), route.points(), lead))
				: Optional.empty();
		});
		return new SavedTrain(source.carts().subList(from, to), source.paidLinks().subList(from, to - 1), part);
	}

	private void suspend(SavedTrain saved) {
		suspended.add(saved);
		saved.carts().forEach(cart -> suspendedCarts.put(cart.id(), saved));
		resumeCandidates.add(saved);
		changed = true;
	}

	private void forget(SavedTrain saved) {
		suspended.remove(saved);
		saved.carts().forEach(cart -> suspendedCarts.remove(cart.id()));
		resumeCandidates.remove(saved);
		changed = true;
	}

	private void resume(ServerLevel level, SavedTrain saved) {
		List<AbstractMinecart> carts = new ArrayList<>(saved.carts().size());
		List<Cursor> positions = new ArrayList<>(saved.carts().size());
		for (SavedCart entry : saved.carts()) {
			if (!(level.getEntity(entry.id()) instanceof AbstractMinecart cart) || !cart.isAlive()) {
				return;
			}
			carts.add(cart);
			positions.add(RailPath.restore(entry));
		}
		forget(saved);
		Train train = new Train(List.copyOf(carts), saved.paidLinks(), List.copyOf(positions));
		train.derailment = saved.derailment().map(Derailment::restore).orElse(null);
		setVelocity(train, 0);
		add(train);
	}

	private static SavedTrain snapshot(Train train) {
		List<SavedCart> carts = new ArrayList<>(train.carts.size());
		for (int i = 0; i < train.carts.size(); i++) {
			carts.add(RailPath.save(train.carts.get(i), train.positions.get(i)));
		}
		Optional<SavedDerailment> derailment = Optional.ofNullable(train.derailment).map(route -> route.save(train));
		return new SavedTrain(List.copyOf(carts), train.paidLinks, derailment);
	}

	private void persist() {
		if (!changed && trains.stream().noneMatch(train -> train.moved)) {
			return;
		}
		List<SavedTrain> saved = new ArrayList<>(suspended);
		for (Train train : trains) {
			if (train.carts.size() > 1) {
				saved.add(snapshot(train));
			}
			train.moved = false;
		}
		data.replace(List.copyOf(saved));
		changed = false;
	}

	private static void tell(Player player, String message) {
		player.sendSystemMessage(Component.literal(message));
	}
}
