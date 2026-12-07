package com.minecartsrenewed.mixin;

import com.minecartsrenewed.Trains;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Player.class)
abstract class PlayerMixin {
	@Inject(method = "interactOn", at = @At("HEAD"), cancellable = true)
	private void useCouplingTool(Entity target, InteractionHand hand, Vec3 hit, CallbackInfoReturnable<InteractionResult> callback) {
		Player player = (Player) (Object) this;
		ItemStack item = player.getItemInHand(hand);
		if (player.isSpectator() || !(target instanceof AbstractMinecart cart)
				|| (!item.is(Items.IRON_CHAIN) && !item.is(Items.SHEARS))) {
			return;
		}
		if (player.level() instanceof ServerLevel level) {
			Trains.interact(level, player, hand, cart);
			callback.setReturnValue(InteractionResult.SUCCESS_SERVER);
		} else {
			callback.setReturnValue(InteractionResult.CONSUME);
		}
	}
}
