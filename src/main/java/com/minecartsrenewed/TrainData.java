package com.minecartsrenewed;

import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import net.minecraft.core.BlockPos;
import net.minecraft.core.UUIDUtil;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.StringRepresentable;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.block.state.properties.RailShape;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

final class TrainData extends SavedData {
	record SavedCart(UUID id, BlockPos block, RailShape shape, boolean reversed, double distance) {
		private static final Codec<RailShape> SHAPE_CODEC = StringRepresentable.fromEnum(RailShape::values);
		private static final Codec<SavedCart> CODEC = RecordCodecBuilder.<SavedCart>create(instance -> instance.group(
			UUIDUtil.CODEC.fieldOf("id").forGetter(SavedCart::id),
			BlockPos.CODEC.fieldOf("block").forGetter(SavedCart::block),
			SHAPE_CODEC.fieldOf("shape").forGetter(SavedCart::shape),
			Codec.BOOL.fieldOf("reversed").forGetter(SavedCart::reversed),
			Codec.DOUBLE.fieldOf("distance").forGetter(SavedCart::distance)
		).apply(instance, SavedCart::new)).validate(cart -> {
			double length = switch (cart.shape()) {
				case EAST_WEST, NORTH_SOUTH -> 1;
				case ASCENDING_EAST, ASCENDING_WEST, ASCENDING_NORTH, ASCENDING_SOUTH -> Math.sqrt(2);
				default -> Math.PI / 4;
			};
			double distance = cart.distance();
			if (!Double.isFinite(distance) || distance < 0 || distance > length + 1.0E-6) {
				return DataResult.error(() -> "Invalid train cart rail distance for " + cart.id() + ": " + distance);
			}
			return DataResult.success(cart);
		});
	}

	record SavedDerailment(SavedCart edge, boolean forward, List<Vec3> points, double lead) {
		private static final Codec<SavedDerailment> CODEC = RecordCodecBuilder.<SavedDerailment>create(instance -> instance.group(
			SavedCart.CODEC.fieldOf("edge").forGetter(SavedDerailment::edge),
			Codec.BOOL.fieldOf("forward").forGetter(SavedDerailment::forward),
			Vec3.CODEC.listOf().fieldOf("points").forGetter(SavedDerailment::points),
			Codec.DOUBLE.fieldOf("lead").forGetter(SavedDerailment::lead)
		).apply(instance, SavedDerailment::new)).validate(route -> {
			double length = 0;
			for (int i = 0; i < route.points().size(); i++) {
				Vec3 point = route.points().get(i);
				if (!Double.isFinite(point.x) || !Double.isFinite(point.y) || !Double.isFinite(point.z)) {
					return DataResult.error(() -> "Invalid off-rail point");
				}
				if (i > 0) {
					double section = point.distanceTo(route.points().get(i - 1));
					if (section <= 0 || section > 1) {
						return DataResult.error(() -> "Invalid off-rail segment length");
					}
					length += section;
				}
			}
			return route.points().size() > 1 && route.lead() > 0 && route.lead() <= length + 1.0E-6
				? DataResult.success(route) : DataResult.error(() -> "Invalid off-rail progress");
		});
	}

	record SavedTrain(List<SavedCart> carts, List<Boolean> paidLinks, Optional<SavedDerailment> derailment) {
		private static final Codec<SavedTrain> CODEC = RecordCodecBuilder.<SavedTrain>create(instance -> instance.group(
			SavedCart.CODEC.listOf().fieldOf("carts").forGetter(SavedTrain::carts),
			Codec.BOOL.listOf().fieldOf("paid_links").forGetter(SavedTrain::paidLinks),
			SavedDerailment.CODEC.optionalFieldOf("derailment").forGetter(SavedTrain::derailment)
		).apply(instance, SavedTrain::new)).validate(train -> {
			if (train.carts().size() < 2 || train.paidLinks().size() != train.carts().size() - 1) {
				return DataResult.error(() -> "Invalid cart and paid link counts in saved train");
			}
			return DataResult.success(train);
		});

		SavedTrain {
			carts = List.copyOf(carts);
			paidLinks = List.copyOf(paidLinks);
		}

		SavedTrain(List<SavedCart> carts, List<Boolean> paidLinks) {
			this(carts, paidLinks, Optional.empty());
		}
	}

	private static final Codec<List<SavedTrain>> TRAINS_CODEC = SavedTrain.CODEC.listOf().validate(trains -> {
		Set<UUID> ids = new HashSet<>();
		for (SavedTrain train : trains) {
			for (SavedCart cart : train.carts()) {
				if (!ids.add(cart.id())) {
					return DataResult.error(() -> "Duplicate cart in saved trains: " + cart.id());
				}
			}
		}
		return DataResult.success(trains);
	});

	private static final Codec<TrainData> CODEC = TRAINS_CODEC.fieldOf("trains").xmap(TrainData::new, TrainData::trains).codec();
	// Command storage fixes leave our separate "trains" key untouched.
	static final SavedDataType<TrainData> TYPE = new SavedDataType<>(MinecartsRenewed.id("trains"),
		() -> new TrainData(List.of()), CODEC, DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

	private List<SavedTrain> trains;

	private TrainData(List<SavedTrain> trains) {
		this.trains = List.copyOf(trains);
	}

	static TrainData get(ServerLevel level) {
		return level.getDataStorage().computeIfAbsent(TYPE);
	}

	List<SavedTrain> trains() {
		return trains;
	}

	void replace(List<SavedTrain> next) {
		if (!trains.equals(next)) {
			trains = List.copyOf(next);
			setDirty();
		}
	}
}
