package com.example.hptotem;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.*;
import java.util.*;

public class QComboClient implements ClientModInitializer {

    // ---- Ayarlar ----
    // Mod her zaman acik, ac/kapa yok. Combo'yu bind tusu baslatir/durdurur.
    private static int keyCode = GLFW.GLFW_KEY_R;
    private static int fireworkDelay = 1;           // iki fisek arasi min tick (hizli)
    private static final Set<String> friends = new HashSet<>();
    private static final double HIT_RANGE = 3.0;
    private static final double ATTACK_RANGE = 3.0; // sadece 3 blok icindeki oyuncuya vurur
    private static final double LOCK_RANGE = 50.0;
    private static final float TURN_SPEED = 90f;    // tick basina max derece
    private static final float TURN_EASE = 0.7f;    // yaklastikca yavaslama orani
    private static final float TURN_MIN = 4f;       // minimum donus adimi
    private static final float JITTER = 1.0f;       // insan titremesi (derece)
    private static final float ATTACK_ALIGN = 20f;  // vurus icin max sapma (derece)
    private static final int FLY_AWAY_TICKS = 6;
    private static final int REBOOST_TICKS = 15;
    private static final int MAX_PHASE_TICKS = 200;

    // ---- Fazlar ----
    private static final int ATTACK = 0, TURN_AWAY = 1, FW_AWAY = 2,
            FLY_AWAY = 3, TURN_BACK = 4, FW_BACK = 5, APPROACH = 6, SWAP_BACK = 7;

    // ---- Durum ----
    private static boolean waitingBind = false;
    private static boolean keyWasDown = false;
    private static boolean running = false;
    private static PlayerEntity target;
    private static int phase = ATTACK;
    private static int phaseTicks = 0;
    private static int fwCooldown = 0;
    private static int originalSlot = 0;
    private static float jYaw = 0, jPitch = 0;
    private static int jTick = 0;
    private static final Random RNG = new Random();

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
                        ctx.getSource().sendFeedback(Text.literal("modq: her zaman ACIK | fireworkdelay: " + fireworkDelay + " tick"));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("bind").executes(ctx -> {
                        waitingBind = true;
                        ctx.getSource().sendFeedback(Text.literal("modq: Bir tusa bas (ESC iptal)"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("fireworkdelay")
                            .executes(ctx -> {
                                ctx.getSource().sendFeedback(Text.literal("fireworkdelay: " + fireworkDelay + " tick"));
                                return 1;
                            })
                            .then(ClientCommandManager.argument("ticks", IntegerArgumentType.integer(0, 40)).executes(ctx -> {
                                fireworkDelay = IntegerArgumentType.getInteger(ctx, "ticks");
                                save();
                                ctx.getSource().sendFeedback(Text.literal("fireworkdelay: " + fireworkDelay + " tick"));
                                return 1;
                            })))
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
        if (down && !keyWasDown) {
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
        fwCooldown = 0;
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

    // 0 = basildi, 1 = bekliyor, -1 = fisek yok
    private static int useFirework(MinecraftClient mc, ClientPlayerEntity p) {
        if (fwCooldown > 0) return 1;
        int slot = findItem(p, Items.FIREWORK_ROCKET);
        if (slot == -1) return -1;
        p.getInventory().selectedSlot = slot;
        mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
        p.swingHand(Hand.MAIN_HAND);
        fwCooldown = fireworkDelay;
        return 0;
    }

    private static boolean equipSword(ClientPlayerEntity p) {
        int slot = findSword(p);
        if (slot == -1) return false;
        p.getInventory().selectedSlot = slot;
        return true;
    }

    private static boolean equipFirework(ClientPlayerEntity p) {
        int slot = findItem(p, Items.FIREWORK_ROCKET);
        if (slot == -1) return false;
        p.getInventory().selectedSlot = slot;
        return true;
    }

    // Sol tik simulasyonu: crosshair hedefin ustundeyse gercek tik gibi
    // saldiri tusunu tetikler (bir sonraki tick'te vanilla doAttack calisir).
    // Degilse dogrudan saldiri paketi + kol sallama gonderir.
    private static void clickAttack(MinecraftClient mc, ClientPlayerEntity p) {
        HitResult hr = mc.crosshairTarget;
        if (hr instanceof EntityHitResult && ((EntityHitResult) hr).getEntity() == target) {
            KeyBinding.onKeyPressed(InputUtil.fromTranslationKey(mc.options.attackKey.getBoundKeyTranslationKey()));
        } else {
            mc.interactionManager.attackEntity(p, target);
            p.swingHand(Hand.MAIN_HAND);
        }
    }

    private static void runCombo(MinecraftClient mc, ClientPlayerEntity p) {
        if (target == null || !target.isAlive() || p.squaredDistanceTo(target) > LOCK_RANGE * LOCK_RANGE) {
            finish(p);
            return;
        }
        if (++phaseTicks > MAX_PHASE_TICKS) { finish(p); return; }
        if (fwCooldown > 0) fwCooldown--;

        // insan titremesi: birkac tickte bir kucuk rastgele sapma
        if (++jTick >= 3) {
            jTick = 0;
            jYaw = (RNG.nextFloat() - 0.5f) * 2f * JITTER;
            jPitch = (RNG.nextFloat() - 0.5f) * 2f * JITTER;
        }

        float[] ang = anglesTo(p, target);

        switch (phase) {
            case ATTACK: {
                turnTo(p, ang[0], ang[1]);
                if (inWeb(mc, target)) { finish(p); return; }
                double d2 = p.squaredDistanceTo(target);
                if (d2 > (HIT_RANGE + 1.5) * (HIT_RANGE + 1.5)) {
                    equipFirework(p);
                    setPhase(APPROACH);
                    return;
                }
                boolean canHit = d2 <= ATTACK_RANGE * ATTACK_RANGE
                        && p.canSee(target)
                        && isAligned(p, ang[0], ang[1], ATTACK_ALIGN);
                if (!canHit) {
                    equipFirework(p);   // vurus anina kadar elde fisek
                    break;
                }
                // vurus ani: kilica gec ve ayni tick'te tikla (cooldown beklemez)
                if (!equipSword(p)) { finish(p); return; }
                clickAttack(mc, p);
                setPhase(SWAP_BACK);
                break;
            }
            case SWAP_BACK: {
                // tik bir sonraki tick basinda islenir; ondan sonra fisege don
                if (phaseTicks >= 1) {
                    equipFirework(p);
                    snapTo(p, ang[0] + 180f, -10f);
                    setPhase(FW_AWAY);
                }
                break;
            }
            case TURN_AWAY: {
                snapTo(p, ang[0] + 180f, -10f);
                setPhase(FW_AWAY);
                break;
            }
            case FW_AWAY: {
                turnTo(p, ang[0] + 180f, -10f);
                int r = useFirework(mc, p);
                if (r == -1) { finish(p); return; }
                if (r == 0) setPhase(FLY_AWAY);
                break;
            }
            case FLY_AWAY: {
                turnTo(p, ang[0] + 180f, -10f);
                equipFirework(p);
                if (phaseTicks >= FLY_AWAY_TICKS) setPhase(TURN_BACK);
                break;
            }
            case TURN_BACK: {
                snapTo(p, ang[0], ang[1]);
                equipFirework(p);
                setPhase(FW_BACK);
                break;
            }
            case FW_BACK: {
                turnTo(p, ang[0], ang[1]);
                int r = useFirework(mc, p);
                if (r == -1) { finish(p); return; }
                if (r == 0) setPhase(APPROACH);
                break;
            }
            case APPROACH: {
                turnTo(p, ang[0], ang[1]);
                equipFirework(p);
                double d2 = p.squaredDistanceTo(target);
                if (d2 <= ATTACK_RANGE * ATTACK_RANGE && p.canSee(target)) {
                    setPhase(ATTACK);
                    return;
                }
                if (phaseTicks % REBOOST_TICKS == 0 && d2 > 6 * 6) {
                    useFirework(mc, p);
                }
                break;
            }
        }
    }

    private static float[] anglesTo(ClientPlayerEntity p, PlayerEntity t) {
        Vec3d eye = p.getEyePos();
        Vec3d to = t.getBoundingBox().getCenter();
        double dx = to.x - eye.x, dy = to.y - eye.y, dz = to.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        return new float[]{yaw, pitch};
    }

    // Hizli ama insan gibi: ease-out + kucuk titreme
    private static void turnTo(ClientPlayerEntity p, float wantYaw, float wantPitch) {
        float dYaw = MathHelper.wrapDegrees(wantYaw + jYaw - p.getYaw());
        float dPitch = wantPitch + jPitch - p.getPitch();
        float sYaw = MathHelper.clamp(Math.abs(dYaw) * TURN_EASE, TURN_MIN, TURN_SPEED);
        float sPitch = MathHelper.clamp(Math.abs(dPitch) * TURN_EASE, TURN_MIN * 0.6f, TURN_SPEED);
        p.setYaw(p.getYaw() + MathHelper.clamp(dYaw, -sYaw, sYaw));
        p.setPitch(MathHelper.clamp(p.getPitch() + MathHelper.clamp(dPitch, -sPitch, sPitch), -90f, 90f));
    }

    // Aninda donus (kacis / geri donus icin, bekleme yok)
    private static void snapTo(ClientPlayerEntity p, float yaw, float pitch) {
        p.setYaw(yaw);
        p.setPitch(MathHelper.clamp(pitch, -90f, 90f));
    }

    private static boolean isAligned(ClientPlayerEntity p, float wantYaw, float wantPitch, float tol) {
        return Math.abs(MathHelper.wrapDegrees(wantYaw - p.getYaw())) < tol
                && Math.abs(wantPitch - p.getPitch()) < tol;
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
            pr.setProperty("key", String.valueOf(keyCode));
            pr.setProperty("fireworkdelay", String.valueOf(fireworkDelay));
            pr.setProperty("friends", String.join(",", friends));
            pr.store(w, "modq");
        } catch (IOException ignored) {}
    }

    private static void load() {
        if (!CFG.exists()) return;
        try (FileReader r = new FileReader(CFG)) {
            Properties pr = new Properties();
            pr.load(r);
            keyCode = Integer.parseInt(pr.getProperty("key", String.valueOf(GLFW.GLFW_KEY_R)));
            fireworkDelay = Integer.parseInt(pr.getProperty("fireworkdelay", "1"));
            String f = pr.getProperty("friends", "");
            if (!f.isEmpty()) friends.addAll(Arrays.asList(f.split(",")));
        } catch (Exception ignored) {}
    }
}
