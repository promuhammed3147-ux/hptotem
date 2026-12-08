package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.hit.EntityHitResult;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public class AutoSwordClient implements ClientModInitializer {
    private static final Item[] SWORDS = {
        Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
        Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD
    };
    private static final int HOLD_TICKS = 6;

    private boolean enabled = true;
    private Path configPath;

    private int restoreSlot = -1;
    private int swordSlot = -1;
    private int holdTimer = 0;

    @Override
    public void onInitializeClient() {
        configPath = FabricLoader.getInstance().getConfigDir().resolve("autosword.properties");
        load();

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("autosword")
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(Text.literal("AutoSword: " + (enabled ? "acik" : "kapali")));
                    return 1;
                })
                .then(ClientCommandManager.literal("toggle").executes(ctx -> {
                    enabled = !enabled;
                    save();
                    ctx.getSource().sendFeedback(Text.literal("AutoSword: " + (enabled ? "acik" : "kapali")));
                    return 1;
                }))));
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null || client.interactionManager == null) {
            reset();
            return;
        }
        PlayerInventory inv = p.getInventory();

        // Oyuncu elle baska slota gectiyse geri donmeye zorlama
        if (restoreSlot != -1 && inv.selectedSlot != swordSlot) {
            reset();
        }

        boolean hovering = enabled
                && client.currentScreen == null
                && client.crosshairTarget instanceof EntityHitResult hit
                && hit.getEntity() instanceof LivingEntity;

        if (hovering && !p.isUsingItem()) {
            holdTimer = HOLD_TICKS;
            if (restoreSlot == -1 && !inv.getStack(inv.selectedSlot).isIn(ItemTags.SWORDS)) {
                int slot = findSword(inv);
                if (slot != -1) {
                    restoreSlot = inv.selectedSlot;
                    swordSlot = slot;
                    inv.selectedSlot = slot;
                }
            }
        } else if (restoreSlot != -1) {
            holdTimer--;
            if (holdTimer <= 0) {
                inv.selectedSlot = restoreSlot;
                reset();
            }
        }
    }

    private int findSword(PlayerInventory inv) {
        for (Item sword : SWORDS) {
            for (int i = 0; i < 9; i++) {
                if (inv.getStack(i).isOf(sword)) {
                    return i;
                }
            }
        }
        for (int i = 0; i < 9; i++) {
            if (inv.getStack(i).isIn(ItemTags.SWORDS)) {
                return i;
            }
        }
        return -1;
    }

    private void reset() {
        restoreSlot = -1;
        swordSlot = -1;
        holdTimer = 0;
    }

    private void load() {
        try {
            if (Files.exists(configPath)) {
                Properties pr = new Properties();
                try (InputStream in = Files.newInputStream(configPath)) {
                    pr.load(in);
                }
                enabled = Boolean.parseBoolean(pr.getProperty("enabled", "true"));
            }
        } catch (Exception ignored) {
        }
    }

    private void save() {
        try {
            Properties pr = new Properties();
            pr.setProperty("enabled", String.valueOf(enabled));
            try (OutputStream out = Files.newOutputStream(configPath)) {
                pr.store(out, "AutoSword");
            }
        } catch (Exception ignored) {
        }
    }
}
