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
						feedback("Rocket escape " + (enabled ? "enabled" : "disabled"));
						return 1;
					})
				)
				.then(ClientCommandManager.literal("threshold")
					.then(ClientCommandManager.argument("hearts", IntegerArgumentType.integer(1, 10))
						.executes(context -> {
							thresholdHearts = IntegerArgumentType.getInteger(context, "hearts");
							armed = true;
							feedback("Rocket escape threshold set to " + thresholdHearts + " hearts");
							return 1;
						})
					)
				)
			)
		);
	}

	private static void feedback(String message) {
		MinecraftClient client = MinecraftClient.getInstance();
		if (client.player != null) {
			client.player.sendMessage(Text.literal(message), true);
		}
	}

	private static void onEndTick(MinecraftClient client) {
		if (!enabled) return;

		ClientPlayerEntity player = client.player;
		if (player == null || client.world == null) return;

		float thresholdHealth = thresholdHearts * 2.0f;
		float currentHealth = player.getHealth();

		if (currentHealth > thresholdHealth) {
			armed = true;
			return;
		}

		if (!armed) return;
		if (client.currentScreen != null) return;

		if (fireRocket(client, player)) {
			armed = false;
		}
	}

	private static boolean fireRocket(MinecraftClient client, ClientPlayerEntity player) {
		PlayerInventory inventory = player.getInventory();

		int fireworkHotbarSlot = findFireworkInHotbar(inventory);
		if (fireworkHotbarSlot == -1) return false;

		if (inventory.selectedSlot != fireworkHotbarSlot) {
			inventory.selectedSlot = fireworkHotbarSlot;
			player.networkHandler.sendPacket(new UpdateSelectedSlotC2SPacket(fireworkHotbarSlot));
		}

		player.setPitch(-90.0f);
		client.interactionManager.interactItem(player, Hand.MAIN_HAND);
		return true;
	}

	private static int findFireworkInHotbar(PlayerInventory inventory) {
		for (int i = 0; i < 9; i++) {
			ItemStack stack = inventory.main.get(i);
			if (stack.isOf(Items.FIREWORK_ROCKET)) {
				return i;
			}
		}
		return -1;
	}
}
