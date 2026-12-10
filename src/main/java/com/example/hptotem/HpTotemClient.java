package com.example.hptotem;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.ingame.HandledScreen;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public class HpTotemClient implements ClientModInitializer {
    private float hearts = 9.0f;
    private boolean useGui = true;
    private Path configPath;

    private boolean hasSaved = false;
    private Item savedItem = null;
    private int savedSlot = -1;
    private boolean openedByUs = false;
    private int cooldown = 0;

    @Override
    public void onInitializeClient() {
        configPath = FabricLoader.getInstance().getConfigDir().resolve("hptotem.properties");
        load();

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("hptotem")
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem: " + hearts + " kalp, envanter acma: " + (useGui ? "acik" : "kapali")));
                    return 1;
                })
                .then(ClientCommandManager.literal("gui").executes(ctx -> {
                    useGui = !useGui;
                    save();
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem envanter acma: " + (useGui ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.argument("hearts", DoubleArgumentType.doubleArg(0.5, 100.0))
                    .executes(ctx -> {
                        hearts = (float) DoubleArgumentType.getDouble(ctx, "hearts");
                        save();
                        ctx.getSource().sendFeedback(Text.literal(
                            "HP Totem esigi: " + hearts + " kalp (" + (hearts * 2) + " can)"));
                        return 1;
                    }))));
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null || client.interactionManager == null || !p.isAlive() || p.isSpectator()) {
            resetState();
            return;
        }
        if (cooldown > 0) {
            cooldown--;
            return;
        }

        Screen s = client.currentScreen;
        if (openedByUs && !(s instanceof InventoryScreen)) {
            openedByUs = false;
        }
        // Sandik, firin gibi baska bir kutu aciksa dokunma
        if (s instanceof HandledScreen && !(s instanceof InventoryScreen)) {
            return;
        }

        PlayerScreenHandler handler = p.playerScreenHandler;
        boolean low = p.getHealth() < hearts * 2.0f;
        boolean offTotem = p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);

        int totemSlot = -1;
        boolean doEquip = false;
        boolean doRestore = false;
        if (low) {
            if (!offTotem) {
                totemSlot = findTotem(handler);
                if (totemSlot != -1) {
                    doEquip = true;
                } else if (hasSaved) {
                    doRestore = true;
                }
            }
        } else if (hasSaved) {
            doRestore = true;
        }

        if (!doEquip && !doRestore) {
            if (openedByUs && s != null) {
                s.close();
                openedByUs = false;
            }
            return;
        }

        if (useGui && s == null) {
            client.setScreen(new InventoryScreen(p));
            openedByUs = true;
            return;
        }

        if (doEquip) {
            equip(client, p, handler, totemSlot);
        } else {
            restore(client, p, handler);
        }
        cooldown = 2;

        if (openedByUs && s instanceof InventoryScreen) {
            s.close();
            openedByUs = false;
        }
    }

    private void equip(MinecraftClient client, ClientPlayerEntity p, PlayerScreenHandler handler, int slot) {
        if (!hasSaved) {
            hasSaved = true;
            ItemStack off = p.getOffHandStack();
            savedItem = off.isEmpty() ? null : off.getItem();
            savedSlot = slot;
        }
        swapWithOffhand(client, p, handler, slot);
    }

    private void restore(MinecraftClient client, ClientPlayerEntity p, PlayerScreenHandler handler) {
        ItemStack off = p.getOffHandStack();
        if (off.isEmpty() || off.isOf(Items.TOTEM_OF_UNDYING)) {
            int slot = -1;
            if (savedItem != null) {
                slot = findItem(handler, savedItem);
            } else if (off.isOf(Items.TOTEM_OF_UNDYING)) {
                slot = findEmpty(handler);
            }
            if (slot != -1) {
                swapWithOffhand(client, p, handler, slot);
            }
        }
        hasSaved = false;
        savedItem = null;
        savedSlot = -1;
    }

    private void swapWithOffhand(MinecraftClient client, ClientPlayerEntity p, PlayerScreenHandler handler, int slot) {
        client.interactionManager.clickSlot(handler.syncId, slot, 40, SlotActionType.SWAP, p);
    }

    private int findTotem(PlayerScreenHandler handler) {
        for (int i = 9; i <= 44; i++) {
            if (handler.getSlot(i).getStack().isOf(Items.TOTEM_OF_UNDYING)) {
                return i;
            }
        }
        return -1;
    }

    private int findItem(PlayerScreenHandler handler, Item item) {
        if (savedSlot >= 9 && savedSlot <= 44 && handler.getSlot(savedSlot).getStack().isOf(item)) {
            return savedSlot;
        }
        for (int i = 9; i <= 44; i++) {
            if (handler.getSlot(i).getStack().isOf(item)) {
                return i;
            }
        }
        return -1;
    }

    private int findEmpty(PlayerScreenHandler handler) {
        if (savedSlot >= 9 && savedSlot <= 44 && handler.getSlot(savedSlot).getStack().isEmpty()) {
            return savedSlot;
        }
        for (int i = 9; i <= 44; i++) {
            if (handler.getSlot(i).getStack().isEmpty()) {
                return i;
            }
        }
        return -1;
    }

    private void resetState() {
        hasSaved = false;
        savedItem = null;
        savedSlot = -1;
        openedByUs = false;
        cooldown = 0;
    }

    private void load() {
        try {
            if (Files.exists(configPath)) {
                Properties pr = new Properties();
                try (InputStream in = Files.newInputStream(configPath)) {
                    pr.load(in);
                }
                hearts = Float.parseFloat(pr.getProperty("hearts", "9.0"));
                useGui = Boolean.parseBoolean(pr.getProperty("gui", "true"));
            }
        } catch (Exception ignored) {
        }
    }

    private void save() {
        try {
            Properties pr = new Properties();
            pr.setProperty("hearts", String.valueOf(hearts));
            pr.setProperty("gui", String.valueOf(useGui));
            try (OutputStream out = Files.newOutputStream(configPath)) {
                pr.store(out, "HP Totem");
            }
        } catch (Exception ignored) {
        }
    }
}
