package com.minecartsrenewed.mixin;

import com.minecartsrenewed.Trains;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractMinecart.class)
abstract class AbstractMinecartMixin {
	@Inject(method = "push(Lnet/minecraft/world/entity/Entity;)V", at = @At("HEAD"), cancellable = true)
	private void useTrainContacts(Entity other, CallbackInfo callback) {
		AbstractMinecart cart = (AbstractMinecart) (Object) this;
		if (cart.level() instanceof ServerLevel level && other instanceof AbstractMinecart neighbor
				&& (Trains.manages(level, cart) || Trains.manages(level, neighbor))) {
			callback.cancel();
		}
	}

	@Inject(method = "comeOffTrack", at = @At("HEAD"), cancellable = true)
	private void keepTrainTogether(ServerLevel level, CallbackInfo callback) {
		if (Trains.manages(level, (AbstractMinecart) (Object) this)) {
			callback.cancel();
		}
	}
}
