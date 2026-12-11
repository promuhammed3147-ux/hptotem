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
import org.lwjgl.glfw.GLFW;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Can belirlenen degerin altina dusunce totemi offhand'e alir.
 *  - Totem hotbar'daysa (ilk 9 slot): envanter acmadan direkt degistirir.
 *  - Totem envanterdeyse: envanteri acar, imleci totemin slotuna getirir, alir, kapatir.
 */
public class HpTotemClient implements ClientModInitializer {
    private float hearts = 9.0f;     // bu kalp sayisina veya altina dusunce calisir
    private int delay = 0;           // tick (20 tick = 1 sn), 0 = aninda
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
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem: " + (enabled ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("mouse").executes(ctx -> {
                    moveMouse = !moveMouse;
                    save();
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem mouse hareketi: " + (moveMouse ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("delay")
                    .executes(ctx -> {
                        ctx.getSource().sendFeedback(Text.literal(
                            "HP Totem gecikme: " + delay + " tick (" + (delay / 20.0) + " sn)"));
                        return 1;
                    })
                    .then(ClientCommandManager.argument("ticks", IntegerArgumentType.integer(0, 100))
                        .executes(ctx -> {
                            delay = IntegerArgumentType.getInteger(ctx, "ticks");
                            waited = 0;
                            save();
                            ctx.getSource().sendFeedback(Text.literal(
                                "HP Totem gecikme: " + delay + " tick (" + (delay / 20.0) + " sn)"));
                            return 1;
                        })))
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
        // Sandik, firin gibi baska bir kutu aciksa dokunma
        if (s instanceof HandledScreen && !(s instanceof InventoryScreen)) {
            return;
        }

        PlayerScreenHandler handler = p.playerScreenHandler;
        boolean low = p.getHealth() <= hearts * 2.0f;
        boolean offTotem = p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING);

        // Can yeterli ya da offhand'de zaten totem var: bir sey yapma
        if (!low || offTotem) {
            waited = 0;
            mouseSlot = -1;
            if (openedByUs && s != null) {
                s.close();
                openedByUs = false;
            }
            return;
        }

        // 1) Hotbar'da totem var mi? (slotlar 36-44 = hotbar 1-9)
        int hotbarSlot = findTotem(handler, 36, 44);
        // 2) Yoksa envanterde (slotlar 9-35)
        int invSlot = hotbarSlot == -1 ? findTotem(handler, 9, 35) : -1;

        if (hotbarSlot == -1 && invSlot == -1) {
            waited = 0;
            return;
        }

        // Gecikme
        if (waited < delay) {
            waited++;
            return;
        }

        if (hotbarSlot != -1) {
            // Envanter acmadan direkt offhand ile degistir
            swapWithOffhand(client, p, handler, hotbarSlot);
            cooldown = 2;
            waited = 0;
            return;
        }

        // Totem envanterde: once envanteri ac
        if (s == null) {
            client.setScreen(new InventoryScreen(p));
            openedByUs = true;
            return;
        }

        if (s instanceof InventoryScreen) {
            // Imleci totemin slotuna getir, tiklama sonraki tick'te
            if (moveMouse && mouseSlot != invSlot) {
                moveCursorToSlot(client, s, handler, invSlot);
                mouseSlot = invSlot;
                return;
            }

            swapWithOffhand(client, p, handler, invSlot);
            cooldown = 2;
            waited = 0;
            mouseSlot = -1;

            if (openedByUs) {
                s.close();
                openedByUs = false;
            }
        }
    }

    private void moveCursorToSlot(MinecraftClient client, Screen screen, PlayerScreenHandler handler, int slotIndex) {
        try {
            Slot slot = handler.getSlot(slotIndex);
            int originX = (screen.width - 176) / 2;
            int originY = (screen.height - 166) / 2;
            double scale = client.getWindow().getScaleFactor();
            double px = (originX + slot.x + 8) * scale;
            double py = (originY + slot.y + 8) * scale;
            GLFW.glfwSetCursorPos(client.getWindow().getHandle(), px, py);
        } catch (Throwable ignored) {
            // Imlec hareketi basarisiz olsa bile totem yine de alinir
        }
    }

    private void swapWithOffhand(MinecraftClient client, ClientPlayerEntity p, PlayerScreenHandler handler, int slot) {
        client.interactionManager.clickSlot(handler.syncId, slot, 40, SlotActionType.SWAP, p);
    }

    private int findTotem(PlayerScreenHandler handler, int from, int to) {
        for (int i = from; i <= to; i++) {
            if (handler.getSlot(i).getStack().isOf(Items.TOTEM_OF_UNDYING)) {
                return i;
            }
        }
        return -1;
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
