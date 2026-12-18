package com.example.hptotem;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.*;
import java.util.*;

public class QComboClient implements ClientModInitializer {

    // ---- Ayarlar ----
    private static boolean enabled = false;
    private static int keyCode = GLFW.GLFW_KEY_R;
    private static final Set<String> friends = new HashSet<>();
    private static final double HIT_RANGE = 3.0;
    private static final double LOCK_RANGE = 50.0;
    private static final float TURN_SPEED = 70f;
    private static final int FLY_AWAY_TICKS = 10;
    private static final int REBOOST_TICKS = 25;
    private static final int MAX_PHASE_TICKS = 200;

    // ---- Fazlar ----
    private static final int ATTACK = 0, TURN_AWAY = 1, FW_AWAY = 2,
            FLY_AWAY = 3, TURN_BACK = 4, FW_BACK = 5, APPROACH = 6;

    // ---- Durum ----
    private static boolean waitingBind = false;
    private static boolean keyWasDown = false;
    private static boolean running = false;
    private static PlayerEntity target;
    private static int phase = ATTACK;
    private static int phaseTicks = 0;
    private static int originalSlot = 0;

    private static final Item[] SWORDS = {
            Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
            Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD
    };

    private static final File CFG = new File(FabricLoader.getInstance().getConfigDir().toFile(), "modq.properties");

    @Override
    public void onInitializeClient() {
        load();

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(ClientCommandManager.literal("modq")
                    .executes(ctx -> {
                        enabled = !enabled;
                        if (!enabled) running = false;
                        save();
                        ctx.getSource().sendFeedback(Text.literal("modq: " + (enabled ? "ACIK" : "KAPALI")));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("bind").executes(ctx -> {
                        waitingBind = true;
                        ctx.getSource().sendFeedback(Text.literal("modq: Bir tusa bas (ESC iptal)"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("friends")
                            .then(ClientCommandManager.literal("add")
                                    .then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(ctx -> {
                                        String n = StringArgumentType.getString(ctx, "name").toLowerCase();
                                        friends.add(n);
                                        save();
                                        ctx.getSource().sendFeedback(Text.literal("Eklendi: " + n));
                                        return 1;
                                    })))
                            .then(ClientCommandManager.literal("remove")
                                    .then(ClientCommandManager.argument("name", StringArgumentType.word()).executes(ctx -> {
                                        String n = StringArgumentType.getString(ctx, "name").toLowerCase();
                                        friends.remove(n);
                                        save();
                                        ctx.getSource().sendFeedback(Text.literal("Silindi: " + n));
                                        return 1;
                                    })))
                            .then(ClientCommandManager.literal("list").executes(ctx -> {
                                ctx.getSource().sendFeedback(Text.literal("Friends: " + friends));
                                return 1;
                            }))));
        });

        ClientTickEvents.END_CLIENT_TICK.register(QComboClient::tick);
    }

    private static void tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null) return;
        long window = mc.getWindow().getHandle();

        if (waitingBind && mc.currentScreen == null) {
            for (int k = GLFW.GLFW_KEY_SPACE; k <= GLFW.GLFW_KEY_LAST; k++) {
                if (InputUtil.isKeyPressed(window, k)) {
                    waitingBind = false;
                    if (k != GLFW.GLFW_KEY_ESCAPE) {
                        keyCode = k;
                        save();
                        p.sendMessage(Text.literal("modq tusu: " + InputUtil.fromKeyCode(k, 0).getLocalizedText().getString()), false);
                    } else {
                        p.sendMessage(Text.literal("modq: iptal"), false);
                    }
                    keyWasDown = true;
                    return;
                }
            }
            return;
        }

        boolean down = mc.currentScreen == null && InputUtil.isKeyPressed(window, keyCode);
        if (enabled && down && !keyWasDown) {
            if (running) {
                finish(p);
                p.sendMessage(Text.literal("modq: durdu"), true);
            } else {
                start(mc, p);
            }
        }
        keyWasDown = down;

        if (running) runCombo(mc, p);
    }

    private static boolean inWeb(MinecraftClient mc, PlayerEntity t) {
        BlockPos pos = t.getBlockPos();
        return mc.world.getBlockState(pos).isOf(Blocks.COBWEB)
                || mc.world.getBlockState(pos.up()).isOf(Blocks.COBWEB);
    }

    private static void start(MinecraftClient mc, ClientPlayerEntity p) {
        PlayerEntity best = null;
        double bestDist = HIT_RANGE * HIT_RANGE;
        for (PlayerEntity o : mc.world.getPlayers()) {
            if (o == p || !o.isAlive() || o.isSpectator()) continue;
            if (friends.contains(o.getName().getString().toLowerCase())) continue;
            if (inWeb(mc, o)) continue;
            if (!p.canSee(o)) continue;
            double d = p.squaredDistanceTo(o);
            if (d < bestDist) { bestDist = d; best = o; }
        }
        if (best == null) return;
        target = best;
        originalSlot = p.getInventory().selectedSlot;
        setPhase(ATTACK);
        running = true;
    }

    private static void finish(ClientPlayerEntity p) {
        if (p != null) p.getInventory().selectedSlot = originalSlot;
        running = false;
        target = null;
    }

    private static void setPhase(int ph) {
        phase = ph;
        phaseTicks = 0;
    }

    // Fisegi ayni tick'te sec + bas + el salla
    private static boolean useFirework(MinecraftClient mc, ClientPlayerEntity p) {
        int slot = findItem(p, Items.FIREWORK_ROCKET);
        if (slot == -1) return false;
        p.getInventory().selectedSlot = slot;
        mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
        p.swingHand(Hand.MAIN_HAND);
        return true;
    }

    // Kilici sec, secildiyse true
    private static boolean equipSword(ClientPlayerEntity p) {
        int slot = findSword(p);
        if (slot == -1) return false;
        p.getInventory().selectedSlot = slot;
        return true;
    }

    private static void runCombo(MinecraftClient mc, ClientPlayerEntity p) {
        if (target == null || !target.isAlive() || p.squaredDistanceTo(target) > LOCK_RANGE * LOCK_RANGE) {
            finish(p);
            return;
        }
        if (++phaseTicks > MAX_PHASE_TICKS) { finish(p); return; }

        float[] ang = anglesTo(p, target);

        switch (phase) {
            case ATTACK: {
                turnTo(p, ang[0], ang[1]);
                if (inWeb(mc, target)) { finish(p); return; }
                if (!equipSword(p)) { finish(p); return; }
                double d2 = p.squaredDistanceTo(target);
                if (d2 > (HIT_RANGE + 1.0) * (HIT_RANGE + 1.0)) {
                    setPhase(APPROACH);   // uzaklasti, tekrar yaklas
                    return;
                }
                boolean ok = d2
