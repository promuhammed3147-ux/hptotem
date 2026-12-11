package com.example.hptotem;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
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
import net.minecraft.item.Items;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public class HpTotemClient implements ClientModInitializer {
    private float hearts = 9.0f;
    private int delay = 0;
    private boolean enabled = true;
    private boolean moveMouse = true;
    private Path configPath;

    private boolean openedByUs = false;
    private int cooldown = 0;
    private int waited = 0;
    private int mouseSlot = -1;

    @Override
    public void onInitializeClient() {
        configPath = FabricLoader.getInstance().getConfigDir().resolve("hptotem.properties");
        load();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                tick(client);
            } catch (Throwable t) {
                resetState();
            }
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("hptotem")
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem [" + (enabled ? "ACIK" : "KAPALI") + "] | esik: " + hearts
                            + " kalp | gecikme: " + delay + " tick (" + (delay / 20.0) + " sn)"
                            + " | mouse: " + (moveMouse ? "acik" : "kapali")));
                    return 1;
                })
                .then(ClientCommandManager.literal("toggle").executes(ctx -> {
                    enabled = !enabled;
                    save();
                    resetState();
                    ctx.getSource().sendFeedback(Text.literal("HP Totem: " + (enabled ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("mouse").executes(ctx -> {
                    moveMouse = !moveMouse;
                    save();
                    ctx.getSource().sendFeedback(Text.literal("HP Totem mouse hareketi: " + (moveMouse ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("delay")
                    .executes(ctx -> {
                        ctx.getSource().sendFeedback(Text.literal("HP Totem gecikme: " + delay + " tick (" + (delay / 20.0) + " sn)"));
                        return 1;
                    })
                    .then(ClientCommandManager.argument("ticks", IntegerArgumentType.integer(0, 100))
                        .executes(ctx -> {
                            delay = IntegerArgumentType.getInteger(ctx, "ticks");
                            waited = 0;
                            save();
                            ctx.getSource().sendFeedback(Text.literal("HP Totem gecikme: " + delay + " tick (" + (delay / 20.0) + " sn)"));
                            return 1;
                        })))
                .then(ClientCommandManager.argument("hearts", DoubleArgumentType.doubleArg(0.5, 100.0))
                    .executes(ctx -> {
                        hearts = (float) DoubleArgumentType.getDouble(ctx, "hearts");
                        save();
                        ctx.getSource().sendFeedback(Text.literal("HP Totem esigi: " + hearts + " kalp (" + (hearts * 2) + " can)"));
                        return 1;
                    }))));
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (!enabled || p == null || client.interactionManager == null || !p.isAlive() || p.isSpectator()) {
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
        
        if (s instanceof HandledScreen && !(s instanceof InventoryScreen)) {
            return;
        }

        PlayerScreenHandler handler = p.playerScreenHandler;
        boolean low = p.getHealth() <= hearts * 2.0f;
        boolean offTotem = p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);

        if (!low || offTotem) {
            waited = 0;
            mouseSlot = -1;
            if (openedByUs && s != null) {
                s.close();
                openedByUs = false;
            }
            return;
        }

        // 1) Hotbar'da totem var mi? (Hizli arama)
        int hotbarSlot = findTotemInInventory(p, true);
        // 2) Yoksa envanterde (Yavas arama)
        int invSlot = hotbarSlot == -1 ? findTotemInInventory(p, false) : -1;

        if (hotbarSlot == -1 && invSlot == -1) {
            waited = 0;
            return;
        }

        if (waited < delay) {
            waited++;
            return;
        }

        if (hotbarSlot != -1) {
            // Direkt degistir
            int slotId = hotbarSlot + 36; // Hotbar offset
            client.interactionManager.clickSlot(handler.syncId, slotId, 40, SlotActionType.SWAP, p);
            cooldown = 2;
            waited = 0;
            return;
        }

        // Envanterde ise envanteri ac
        if (s == null) {
            client.setScreen(new InventoryScreen(p));
            openedByUs = true;
            return;
        }

        if (s instanceof InventoryScreen) {
            int slotId = invSlot; // Envanter offset zaten 9-35 arasi
            
            // Android'de mouse hareketi calismayabilir, hata vermemesi icin try-catch ile sardi
            if (moveMouse && mouseSlot != slotId) {
                moveCursorToSlot(client, s, handler, slotId);
                mouseSlot = slotId;
                return;
            }

            client.interactionManager.clickSlot(handler.syncId, slotId, 40, SlotActionType.SWAP, p);
            cooldown = 2;
            waited = 0;
            mouseSlot = -1;

            if (openedByUs) {
                s.close();
                openedByUs = false;
            }
        }
    }

    private int findTotemInInventory(ClientPlayerEntity p, boolean hotbarOnly) {
        // 0-8 arasi hotbar, 9-35 arasi envanter
        int start = hotbarOnly ? 0 : 9;
        int end = hotbarOnly ? 8 : 35;
        for (int i = start; i <= end; i++) {
            if (p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                return i;
            }
        }
        return -1;
    }

    private void moveCursorToSlot(MinecraftClient client, Screen screen, PlayerScreenHandler handler, int slotIndex) {
        try {
            Slot slot = handler.getSlot(slotIndex);
            int originX = (screen.width - 176) / 2;
            int originY = (screen.height - 166) / 2;
            double scale = client.getWindow().getScaleFactor();
            double px = (originX + slot.x + 8) * scale;
            double py = (originY + slot.y + 8) * scale;
            org.lwjgl.glfw.GLFW.glfwSetCursorPos(client.getWindow().getHandle(), px, py);
        } catch (Throwable ignored) {
            // Eger cihaz mouse hareketini desteklemiyorsa hata vermesini engelle
        }
    }

    private void resetState() {
        openedByUs = false;
        cooldown = 0;
        waited = 0;
        mouseSlot = -1;
    }

    private void load() {
        try {
            if (Files.exists(configPath)) {
                Properties pr = new Properties();
                try (InputStream in = Files.newInputStream(configPath)) {
                    pr.load(in);
                }
                hearts = Float.parseFloat(pr.getProperty("hearts", "9.0"));
                enabled = Boolean.parseBoolean(pr.getProperty("enabled", "true"));
                moveMouse = Boolean.parseBoolean(pr.getProperty("mouse", "true"));
                delay = Integer.parseInt(pr.getProperty("delay", "0"));
            }
        } catch (Exception ignored) {
        }
    }

    private void save() {
        try {
            Properties pr = new Properties();
            pr.setProperty("hearts", String.valueOf(hearts));
            pr.setProperty("enabled", String.valueOf(enabled));
            pr.setProperty("mouse", String.valueOf(moveMouse));
            pr.setProperty("delay", String.valueOf(delay));
            try (OutputStream out = Files.newOutputStream(configPath)) {
                pr.store(out, "HP Totem");
            }
        } catch (Exception ignored) {
        }
    }
}
