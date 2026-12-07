package com.minecartsrenewed.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.minecartsrenewed.Trains;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.entity.vehicle.minecart.MinecartBehavior;
import net.minecraft.world.entity.vehicle.minecart.OldMinecartBehavior;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(OldMinecartBehavior.class)
abstract class OldMinecartBehaviorMixin extends MinecartBehavior {
	protected OldMinecartBehaviorMixin(AbstractMinecart minecart) {
		super(minecart);
	}

	@WrapWithCondition(method = "tick", at = @At(value = "INVOKE",
		target = "Lnet/minecraft/world/entity/vehicle/minecart/AbstractMinecart;applyGravity()V"))
	private boolean applyIndependentGravity(AbstractMinecart cart) {
		return !(cart.level() instanceof ServerLevel level) || !Trains.manages(level, cart);
	}

	@Inject(method = "moveAlongTrack", at = @At("HEAD"), cancellable = true)
	private void skipMovementDuringTrainTick(ServerLevel level, CallbackInfo callback) {
		if (Trains.manages(level, minecart)) {
			callback.cancel();
		}
	}
}
