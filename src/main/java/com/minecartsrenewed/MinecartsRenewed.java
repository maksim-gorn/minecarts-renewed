package com.minecartsrenewed;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLevelEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;

import net.minecraft.resources.Identifier;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

public class MinecartsRenewed implements ModInitializer {
	public static final String MOD_ID = "minecarts-renewed";

	// This logger is used to write text to the console and the log file.
	// It is considered best practice to use your mod id as the logger's name.
	// That way, it's clear which mod wrote info, warnings, and errors.
	public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

	@Override
	public void onInitialize() {
		ServerTickEvents.START_LEVEL_TICK.register(Trains::tick);
		ServerLevelEvents.LOAD.register((server, level) -> Trains.load(level));
		ServerLevelEvents.UNLOAD.register((server, level) -> Trains.unload(level));
		ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> Trains.entityLoaded(level, entity));
		ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> Trains.entityUnloaded(level, entity));
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(MOD_ID, path);
	}
}
