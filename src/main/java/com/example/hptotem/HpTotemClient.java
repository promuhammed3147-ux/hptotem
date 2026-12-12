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
import net.minecraft.client.util.Window;
import net.minecraft.item.Item;
import net.minecraft.item.Items;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.Slot;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWCursorPosCallback;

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

    // Cift totem modu: -1 = kapali, 0-8 = hotbar slotu (komutta 1-9)
    private int doubleSlot = -1;

    private boolean openedByUs = false;
    private int cooldown = 0;
    private int waited = 0;
    private int mouseSlot = -1;

    // Hotbar seçimini geri yükleme
    private int prevSelected = -1;
    private int pendingSelect = -1;

    // Totemden önce offhand'de olan item
    private Item savedItem = null;
    private int savedSlot = -1;

    // Cift totem durumu
    private boolean pairActive = false;   // slota totem koyduk, ikisi bitmedi
    private boolean offPopped = false;    // offhand'deki totem patladi
    private boolean lastOffTotem = false;
    private boolean ourSwap = false;      // offhand degisimini biz yaptik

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
                            + " | mouse: " + (moveMouse ? "acik" : "kapali")
                            + " | cift totem: " + (doubleSlot < 0 ? "kapali" : "slot " + (doubleSlot + 1))));
                    return 1;
                })
                .then(ClientCommandManager.literal("toggle").executes(ctx -> {
                    enabled = !enabled;
                    save();
                    resetState();
                    resetDouble();
                    ctx.getSource().sendFeedback(Text.literal("HP Totem: " + (enabled ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("mouse").executes(ctx -> {
                    moveMouse = !moveMouse;
                    save();
                    ctx.getSource().sendFeedback(Text.literal("HP Totem mouse hareketi: " + (moveMouse ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("double")
                    .executes(ctx -> {
                        ctx.getSource().sendFeedback(Text.literal("HP Totem cift totem: "
                            + (doubleSlot < 0 ? "kapali" : "slot " + (doubleSlot + 1))));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("off").executes(ctx -> {
                        doubleSlot = -1;
                        resetDouble();
                        save();
                        ctx.getSource().sendFeedback(Text.literal("HP Totem cift totem: kapali"));
                        return 1;
                    }))
                    .then(ClientCommandManager.argument("slot", IntegerArgumentType.integer(1, 9))
                        .executes(ctx -> {
                            doubleSlot = IntegerArgumentType.getInteger(ctx, "slot") - 1;
                            resetDouble();
                            save();
                            ctx.getSource().sendFeedback(Text.literal("HP Totem cift totem slotu: " + (doubleSlot + 1)));
                            return 1;
                        })))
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
        if (p == null || !p.isAlive()) {
            resetDouble();
        }
        if (!enabled || p == null || client.interactionManager == null || !p.isAlive() || p.isSpectator()) {
            resetState();
            return;
        }

        PlayerScreenHandler handler = p.playerScreenHandler;
        Item offItem = p.getOffHandStack().getItem();
        boolean offTotem = offItem == Items.TOTEM_OF_UNDYING;
        boolean offEmpty = p.getOffHandStack().isEmpty();
        boolean low = p.getHealth() <= hearts * 2.0f;
        boolean dbl = doubleSlot >= 0;
        boolean slotHas = dbl && p.getInventory().getStack(doubleSlot).isOf(Items.TOTEM_OF_UNDYING);

        // Offhand'deki totem patladi mi? (biz degistirmediysek ve totem yok olduysa)
        if (lastOffTotem && !offTotem && !ourSwap) {
            offPopped = true;
            if (slotHas) {
                p.getInventory().selectedSlot = doubleSlot; // slottaki totemi ele al
            }
        }
        ourSwap = false;
        lastOffTotem = offTotem;

        // Cift totem: ikisi de bittiyse yeni tura izin ver
        if (!dbl) {
            pairActive = false;
            offPopped = false;
        } else if (pairActive && offPopped && !slotHas && !offTotem) {
            pairActive = false;
            offPopped = false;
        }

        if (cooldown > 0) {
            cooldown--;
            return;
        }

        // Swap sonrasi eski hotbar slotuna don
        if (pendingSelect != -1) {
            p.getInventory().selectedSlot = pendingSelect;
            pendingSelect = -1;
        }

        Screen s = client.currentScreen;
        if (openedByUs && !(s instanceof InventoryScreen)) {
            openedByUs = false;
        }

        if (s instanceof HandledScreen && !(s instanceof InventoryScreen)) {
            return;
        }

        // Offhand icin totem ara (cift modda rezerve slotu atla)
        int totemIdx = findTotem(p, dbl ? doubleSlot : -1);
        if (totemIdx == -1 && dbl && !pairActive) {
            totemIdx = findTotem(p, -1);
        }
        // Offhand totemi patladiysa, slottaki totem de bitmeden yenisini alma
        boolean blocked = dbl && pairActive && offPopped;
        boolean canEquip = totemIdx != -1 && !blocked;

        int target = -1;
        boolean isEquip = false;
        boolean isFill = false;

        if (low && !offTotem && canEquip) {
            // Totem tak
            target = totemIdx;
            isEquip = true;
        } else if (savedItem != null) {
            if (!offTotem && !offEmpty) {
                // Offhand'e baska bir sey konmus, geri alma iptal
                savedItem = null;
            } else {
                boolean wantRestore = offTotem ? !low : (!low || !canEquip);
                if (wantRestore) {
                    int idx = findSaved(p);
                    if (idx == -1) {
                        savedItem = null;
                    } else {
                        target = idx;
                    }
                }
            }
        }

        // Cift totem: offhand'de totem varsa, belirlenen slota da totem koy
        if (target == -1 && dbl && low && offTotem && !slotHas && !pairActive) {
            int fillIdx = findTotem(p, doubleSlot);
            if (fillIdx != -1) {
                target = fillIdx;
                isFill = true;
            }
        }

        if (target == -1) {
            // Can dusukken slottaki totem elde kalsin (ana el totemi once patlar)
            if (dbl && low && slotHas && p.getInventory().selectedSlot != doubleSlot) {
                p.getInventory().selectedSlot = doubleSlot;
            }
            waited = 0;
            mouseSlot = -1;
            if (openedByUs && s != null) {
                s.close();
                openedByUs = false;
            }
            return;
        }

        if ((isEquip || isFill) && waited < delay) {
            waited++;
            return;
        }

        Item before = offEmpty ? null : offItem;

        int button = isFill ? doubleSlot : 40;
        if (swapSlots(client, p, s, handler, target, button)) {
            if (isFill) {
                pairActive = true;
                offPopped = false;
                p.getInventory().selectedSlot = doubleSlot; // totemi ele al
            } else {
                ourSwap = true;
                if (isEquip) {
                    if (before != null) {
                        savedItem = before;
                        savedSlot = target;
                    }
                } else {
                    savedItem = null;
                    savedSlot = -1;
                }
            }
            waited = 0;
        }
    }

    // idx: 0-35 envanter indeksi. button: 40 = offhand, 0-8 = hotbar slotu. Tamamlandiginda true doner.
    private boolean swapSlots(MinecraftClient client, ClientPlayerEntity p, Screen s,
                              PlayerScreenHandler handler, int idx, int button) {
        if (idx < 9) {
            if (button == 40 && p.getInventory().selectedSlot != idx) {
                if (prevSelected == -1) {
                    prevSelected = p.getInventory().selectedSlot;
                }
                p.getInventory().selectedSlot = idx;
                return false; // bir sonraki tickte swap
            }

            client.interactionManager.clickSlot(handler.syncId, idx + 36, button, SlotActionType.SWAP, p);
            cooldown = 2;
            if (prevSelected != -1) {
                pendingSelect = prevSelected;
                prevSelected = -1;
            }
            return true;
        }

        // Ana envanter (9-35)
        if (s == null) {
            client.setScreen(new InventoryScreen(p));
            openedByUs = true;
            return false;
        }

        if (s instanceof InventoryScreen) {
            if (moveMouse && mouseSlot != idx) {
                moveCursorToSlot(client, s, handler, idx);
                mouseSlot = idx;
                return false;
            }

            client.interactionManager.clickSlot(handler.syncId, idx, button, SlotActionType.SWAP, p);
            cooldown = 2;
            mouseSlot = -1;

            if (openedByUs) {
                s.close();
                openedByUs = false;
            }
            return true;
        }
        return false;
    }

    // Once envanter (9-35), bitince hotbar (0-8). exclude: atlanacak indeks (-1 = yok)
    private int findTotem(ClientPlayerEntity p, int exclude) {
        for (int i = 9; i <= 35; i++) {
            if (i != exclude && p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                return i;
            }
        }
        for (int i = 0; i <= 8; i++) {
            if (i != exclude && p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                return i;
            }
        }
        return -1;
    }

    private int findSaved(ClientPlayerEntity p) {
        if (savedItem == null) return -1;
        if (savedSlot >= 0 && savedSlot <= 35 && p.getInventory().getStack(savedSlot).isOf(savedItem)) {
            return savedSlot;
        }
        for (int i = 0; i <= 35; i++) {
            if (p.getInventory().getStack(i).isOf(savedItem)) {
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

            Window window = client.getWindow();
            double scaleX = (double) window.getWidth() / (double) window.getScaledWidth();
            double scaleY = (double) window.getHeight() / (double) window.getScaledHeight();
            double px = (originX + slot.x + 8) * scaleX;
            double py = (originY + slot.y + 8) * scaleY;

            long handle = window.getHandle();

            GLFW.glfwSetCursorPos(handle, px, py);

            GLFWCursorPosCallback cb = GLFW.glfwSetCursorPosCallback(handle, null);
            GLFW.glfwSetCursorPosCallback(handle, cb);
            if (cb != null) {
                cb.invoke(handle, px, py);
            }
        } catch (Throwable ignored) {
        }
    }

    private void resetState() {
        openedByUs = false;
        cooldown = 0;
        waited = 0;
        mouseSlot = -1;
        prevSelected = -1;
        pendingSelect = -1;
    }

    private void resetDouble() {
        pairActive = false;
        offPopped = false;
        lastOffTotem = false;
        ourSwap = false;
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
                doubleSlot = Integer.parseInt(pr.getProperty("double", "-1"));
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
            pr.setProperty("double", String.valueOf(doubleSlot));
            try (OutputStream out = Files.newOutputStream(configPath)) {
                pr.store(out, "HP Totem");
            }
        } catch (Exception ignored) {
        }
    }
}
