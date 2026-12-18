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
    private static final double HIT_RANGE = 3.0;      // vurus mesafesi
    private static final double LOCK_RANGE = 50.0;    // hedefi birakma mesafesi
    private static final float TURN_SPEED = 35f;
    private static final int FLY_AWAY_TICKS = 12;     // uzaklasma suresi
    private static final int MAX_PHASE_TICKS = 200;   // takilirsa durdur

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
    private static int wait = 0;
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

        // Tus atama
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

        // Tus: basinca baslat, calisirken basinca durdur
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
            if (inWeb(mc, o)) continue;       // aga takilanlara vurma
            if (!p.canSee(o)) continue;       // duvar arkasina vurma
            double d = p.squaredDistanceTo(o);
            if (d < bestDist) { bestDist = d; best = o; }
        }
        if (best == null) return;
        target = best;
        originalSlot = p.getInventory().selectedSlot;
        phase = ATTACK;
        phaseTicks = 0;
        wait = 0;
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
                if (wait > 0) { wait--; return; }
                if (inWeb(mc, target)) { finish(p); return; }
                int slot = findSword(p);
                if (slot == -1) { finish(p); return; }
                if (p.getInventory().selectedSlot != slot) {
                    p.getInventory().selectedSlot = slot;
                    wait = 1;
                    return;
                }
                boolean ok = p.squaredDistanceTo(target) <= HIT_RANGE * HIT_RANGE
                        && p.canSee(target)
                        && isAligned(p, ang[0], ang[1])
                        && p.getAttackCooldownProgress(0.5f) >= 0.95f;
                if (ok) {
                    mc.interactionManager.attackEntity(p, target);
                    p.swingHand(Hand.MAIN_HAND);
                    setPhase(TURN_AWAY);
                }
                break;
            }
            case TURN_AWAY: {
                float yaw = ang[0] + 180f;
                turnTo(p, yaw, -10f);
                if (isAligned(p, yaw, -10f)) setPhase(FW_AWAY);
                break;
            }
            case FW_AWAY: {
                turnTo(p, ang[0] + 180f, -10f);
                if (wait > 0) { wait--; return; }
                int slot = findItem(p, Items.FIREWORK_ROCKET);
                if (slot == -1) { finish(p); return; }
                if (p.getInventory().selectedSlot != slot) {
                    p.getInventory().selectedSlot = slot;
                    wait = 1;
                    return;
                }
                mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
                setPhase(FLY_AWAY);
                break;
            }
            case FLY_AWAY: {
                turnTo(p, ang[0] + 180f, -10f);
                if (phaseTicks >= FLY_AWAY_TICKS) setPhase(TURN_BACK);
                break;
            }
            case TURN_BACK: {
                turnTo(p, ang[0], ang[1]);
                if (isAligned(p, ang[0], ang[1])) setPhase(FW_BACK);
                break;
            }
            case FW_BACK: {
                turnTo(p, ang[0], ang[1]);
                if (wait > 0) { wait--; return; }
                int slot = findItem(p, Items.FIREWORK_ROCKET);
                if (slot == -1) { finish(p); return; }
                if (p.getInventory().selectedSlot != slot) {
                    p.getInventory().selectedSlot = slot;
                    wait = 1;
                    return;
                }
                mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
                setPhase(APPROACH);
                break;
            }
            case APPROACH: {
                turnTo(p, ang[0], ang[1]);
                if (p.squaredDistanceTo(target) <= HIT_RANGE * HIT_RANGE && p.canSee(target)) {
                    setPhase(ATTACK);
                }
                break;
            }
        }
    }

    // [yaw, pitch] hedefe
    private static float[] anglesTo(ClientPlayerEntity p, PlayerEntity t) {
        Vec3d eye = p.getEyePos();
        Vec3d to = t.getBoundingBox().getCenter();
        double dx = to.x - eye.x, dy = to.y - eye.y, dz = to.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        return new float[]{yaw, pitch};
    }

    private static void turnTo(ClientPlayerEntity p, float wantYaw, float wantPitch) {
        float dYaw = MathHelper.wrapDegrees(wantYaw - p.getYaw());
        float dPitch = wantPitch - p.getPitch();
        p.setYaw(p.getYaw() + MathHelper.clamp(dYaw, -TURN_SPEED, TURN_SPEED));
        p.setPitch(MathHelper.clamp(p.getPitch() + MathHelper.clamp(dPitch, -TURN_SPEED, TURN_SPEED), -90f, 90f));
    }

    private static boolean isAligned(ClientPlayerEntity p, float wantYaw, float wantPitch) {
        return Math.abs(MathHelper.wrapDegrees(wantYaw - p.getYaw())) < 6f
                && Math.abs(wantPitch - p.getPitch()) < 6f;
    }

    private static int findSword(ClientPlayerEntity p) {
        for (Item sword : SWORDS) {
            for (int i = 0; i < 9; i++) {
                ItemStack s = p.getInventory().getStack(i);
                if (s.isOf(sword) && (!s.isDamageable() || s.getMaxDamage() - s.getDamage() > 2)) return i;
            }
        }
        return -1;
    }

    private static int findItem(ClientPlayerEntity p, Item item) {
        for (int i = 0; i < 9; i++) if (p.getInventory().getStack(i).isOf(item)) return i;
        return -1;
    }

    // ---- Config ----
    private static void save() {
        try (FileWriter w = new FileWriter(CFG)) {
            Properties pr = new Properties();
            pr.setProperty("enabled", String.valueOf(enabled));
            pr.setProperty("key", String.valueOf(keyCode));
            pr.setProperty("friends", String.join(",", friends));
            pr.store(w, "modq");
        } catch (IOException ignored) {}
    }

    private static void load() {
        if (!CFG.exists()) return;
        try (FileReader r = new FileReader(CFG)) {
            Properties pr = new Properties();
            pr.load(r);
            enabled = Boolean.parseBoolean(pr.getProperty("enabled", "false"));
            keyCode = Integer.parseInt(pr.getProperty("key", String.valueOf(GLFW.GLFW_KEY_R)));
            String f = pr.getProperty("friends", "");
            if (!f.isEmpty()) friends.addAll(Arrays.asList(f.split(",")));
        } catch (Exception ignored) {}
    }
    }
