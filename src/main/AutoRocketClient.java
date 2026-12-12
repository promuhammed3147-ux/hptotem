package com.example.autorocket;

import com.mojang.brigadier.arguments.BoolArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.UpdateSelectedSlotC2SPacket;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;

public class AutoRocketClient implements ClientModInitializer {

	private static boolean enabled = true;
	private static int thresholdHearts = 8; // 1 heart = 2 health points
	private static boolean armed = true;

	@Override
	public void onInitializeClient() {
		ClientTickEvents.END_CLIENT_TICK.register(AutoRocketClient::onEndTick);

		ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
			dispatcher.register(ClientCommandManager.literal("logi")
				.executes(context -> {
					enabled = !enabled;
					feedback("Rocket escape " + (enabled ? "enabled" : "disabled"));
					return 1;
				})
				.then(ClientCommandManager.argument("enabled", BoolArgumentType.bool())
					.executes(context -> {
						enabled = BoolArgumentType.getBool(context, "enabled");
						feedback("Rocket es
