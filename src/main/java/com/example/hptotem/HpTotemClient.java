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
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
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
import java.util.Random;

public class HpTotemClient implements ClientModInitializer {
    private float hearts = 9.0f;
    private boolean useGui = true;
    private boolean enabled = true;
    private boolean moveMouse = true;
    private boolean human = true;   // insan gibi davran
    private int delay = 10;         // tick cinsinden (20 tick = 1 saniye)
    private int jitter = 6;         // delay'e eklenen rastgele 0..jitter tick
    private Path configPath;

    private final Random rnd = new Random();

    private boolean hasSaved = false;
    private Item savedItem = null;
    private int savedSlot = -1;
    private boolean openedByUs = false;
    private int cooldown = 0;
    private int waited = 0;
    private int waitTarget = -1;
    private int openWait = 0;
    private int closeWait = -1;
    private int holdTicks = 0;

    // mouse hareketi
    private int mouseSlot = -1;
    private boolean moving = false;
    private int moveTarget = -1;
    private int moveTick = 0;
    private int moveTotal = 1;
    private double startX, startY, endX, endY, wobble;

    @Override
    public void onInitializeClient() {
        configPath = FabricLoader.getInstance().getConfigDir().resolve("hptotem.properties");
        load();

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("hptotem")
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem [" + (enabled ? "ACIK" : "KAPALI") + "] | esik: " + hearts
                            + " kalp | gecikme: " + delay + " tick (+0-" + jitter + " rastgele)"
                            + " | envanter acma: " + (useGui ? "acik" : "kapali")
                            + " | mouse: " + (moveMouse ? "acik" : "kapali")
                            + " | insan modu: " + (human ? "acik" : "kapali")));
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
                .then(ClientCommandManager.literal("gui").executes(ctx -> {
                    useGui = !useGui;
                    save();
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem envanter acma: " + (useGui ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("mouse").executes(ctx -> {
                    moveMouse = !moveMouse;
                    save();
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem mouse hareketi: " + (moveMouse ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("human").executes(ctx -> {
                    human = !human;
                    save();
                    resetState();
                    ctx.getSource().sendFeedback(Text.literal(
                        "HP Totem insan modu: " + (human ? "acik" : "kapali")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("jitter")
                    .executes(ctx -> {
                        ctx.getSource().sendFeedback(Text.literal(
                            "HP Totem rastgelelik: 0-" + jitter + " tick"));
                        return 1;
                    })
                    .then(ClientCommandManager.argument("ticks", IntegerArgumentType.integer(0, 40))
                        .executes(ctx -> {
                            jitter = IntegerArgumentType.getInteger(ctx, "ticks");
                            save();
                            ctx.getSource().sendFeedback(Text.literal(
                                "HP Totem rastgelelik: 0-" + jitter + " tick"));
                            return 1;
                        })))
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
                            waitTarget = -1;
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

        // Islem bittikten sonra envanteri biraz bekleyip kapat
        if (closeWait >= 0) {
            if (closeWait > 0) {
                closeWait--;
                return;
            }
            closeWait = -1;
            if (openedByUs && s instanceof InventoryScreen) {
                s.close();
                openedByUs = false;
            }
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
            waited = 0;
            waitTarget = -1;
            mouseSlot = -1;
            moving = false;
            holdTicks = 0;
            if (openedByUs && s != null) {
                s.close();
                openedByUs = false;
            }
            return;
        }

        // Tepki suresi: sabit gecikme + (insan modunda) rastgele ek sure
        if (waitTarget < 0) {
            waitTarget = delay + ((human && jitter > 0) ? rnd.nextInt(jitter + 1) : 0);
        }
        if (waited < waitTarget) {
            waited++;
            return;
        }

        if (useGui && s == null) {
            client.setScreen(new InventoryScreen(p));
            openedByUs = true;
            openWait = human ? 1 + rnd.nextInt(3) : 0;
            return;
        }

        // Envanter acildiktan sonra kisa bir bakinma payi
        if (openWait > 0) {
            openWait--;
            return;
        }

        // Mouse'u hedef slota getir, tiklama sonraki tick'te yapilir
        if (moveMouse && s instanceof InventoryScreen) {
            int target = doEquip ? totemSlot : findRestoreSlot(handler, p);
            if (target != -1) {
                if (mouseSlot != target) {
                    if (!moving || moveTarget != target) {
                        startMove(client, s, handler, target);
                    }
                    if (stepMove(client)) {
                        mouseSlot = target;
                        holdTicks = human ? 1 + rnd.nextInt(3) : 0;
                    }
                    return;
                }
                if (holdTicks > 0) {
                    holdTicks--;
                    return;
                }
            }
        }

        if (doEquip) {
            equip(client, p, handler, totemSlot);
        } else {
            restore(client, p, handler);
        }
        cooldown = human ? 2 + rnd.nextInt(3) : 2;
        waited = 0;
        waitTarget = -1;
        mouseSlot = -1;
        moving = false;
        holdTicks = 0;

        if (openedByUs && s instanceof InventoryScreen) {
            if (human) {
                closeWait = 1 + rnd.nextInt(3);
            } else {
                s.close();
                openedByUs = false;
            }
        }
    }

    private void startMove(MinecraftClient client, Screen screen, PlayerScreenHandler handler, int slotIndex) {
        Slot slot = handler.getSlot(slotIndex);
        // Envanter ekraninin sol ust kosesi (176x166 arka plan)
        int originX = (screen.width - 176) / 2;
        int originY = (screen.height - 166) / 2;
        double scale = client.getWindow().getScaleFactor();

        // Insan modunda slotun tam ortasina degil, biraz sapmayla git
        double jx = human ? (rnd.nextDouble() * 8.0 - 4.0) : 0.0;
        double jy = human ? (rnd.nextDouble() * 8.0 - 4.0) : 0.0;
        endX = (originX + slot.x + 8 + jx) * scale;
        endY = (originY + slot.y + 8 + jy) * scale;

        long handle = client.getWindow().getHandle();
        double[] cx = new double[1];
        double[] cy = new double[1];
        GLFW.glfwGetCursorPos(handle, cx, cy);
        startX = cx[0];
        startY = cy[0];

        moveTotal = human ? 3 + rnd.nextInt(4) : 1;
        moveTick = 0;
        wobble = human ? (rnd.nextDouble() * 2.0 - 1.0) * 6.0 * scale : 0.0;
        moveTarget = slotIndex;
        moving = true;
    }

    // true donerse hareket bitti
    private boolean stepMove(MinecraftClient client) {
        moveTick++;
        double t = Math.min(1.0, (double) moveTick / moveTotal);
        double e = t * t * (3.0 - 2.0 * t); // yavas basla, yavas bitir
        double x = startX + (endX - startX) * e;
        double y = startY + (endY - startY) * e + Math.sin(t * Math.PI) * wobble;
        GLFW.glfwSetCursorPos(client.getWindow().getHandle(), x, y);
        if (moveTick >= moveTotal) {
            moving = false;
            return true;
        }
        return false;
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

    private int findRestoreSlot(PlayerScreenHandler handler, ClientPlayerEntity p) {
        ItemStack off = p.getOffHandStack();
        if (off.isEmpty() || off.isOf(Items.TOTEM_OF_UNDYING)) {
            if (savedItem != null) {
                return findItem(handler, savedItem);
            } else if (off.isOf(Items.TOTEM_OF_UNDYING)) {
                return findEmpty(handler);
            }
        }
        return -1;
    }

    private void restore(MinecraftClient client, ClientPlayerEntity p, PlayerScreenHandler handler) {
        int slot = findRestoreSlot(handler, p);
        if (slot != -1) {
            swapWithOffhand(client, p, handler, slot);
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
        waited = 0;
        waitTarget = -1;
        openWait = 0;
        closeWait = -1;
        holdTicks = 0;
        mouseSlot = -1;
        moving = false;
        moveTarget = -1;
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
                enabled = Boolean.parseBoolean(pr.getProperty("enabled", "true"));
                moveMouse = Boolean.parseBoolean(pr.getProperty("mouse", "true"));
                human = Boolean.parseBoolean(pr.getProperty("human", "true"));
                delay = Integer.parseInt(pr.getProperty("delay", "10"));
                jitter = Integer.parseInt(pr.getProperty("jitter", "6"));
            }
        } catch (Exception ignored) {
        }
    }

    private void save() {
        try {
            Properties pr = new Properties();
            pr.setProperty("hearts", String.valueOf(hearts));
            pr.setProperty("gui", String.valueOf(useGui));
            pr.setProperty("enabled", String.valueOf(enabled));
            pr.setProperty("mouse", String.valueOf(moveMouse));
            pr.setProperty("human", String.valueOf(human));
            pr.setProperty("delay", String.valueOf(delay));
            pr.setProperty("jitter", String.valueOf(jitter));
            try (OutputStream out = Files.newOutputStream(configPath)) {
                pr.store(out, "HP Totem");
            }
        } catch (Exception ignored) {
        }
    }
}
