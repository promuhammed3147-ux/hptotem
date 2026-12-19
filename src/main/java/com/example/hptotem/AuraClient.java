package com.example.hptotem;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.text.Text;
import net.minecraft.util.UseAction;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Random;

/**
 * Aura (Fabric 1.21 / 1.21.1, Yarn mappings). Yardımcılar AuraUtil.java içinde.
 *
 * /au                -> aç / kapat
 * /au bind <tus>     -> aç/kapat tuşu (r, g, f4, right_shift, mouse4). "none" = sil. Tuşla açınca sohbete yazmaz.
 * /au fov <1-360>    -> hedef alma görüş açısı
 * /au crit           -> sadece tam critical vur
 * /au shield         -> shield breaker
 * /au mob            -> oyuncuların yanında moblara da vur (test için)
 * /au cps <0-20>     -> saniyedeki tık sayısı (0 = cooldown dolunca vur, 1.9+ gibi)
 * /au sim            -> tık simülasyonu aç/kapat (açıkken CPS'te görünür, kapalıyken direkt vurur)
 * /au debug          -> neden vurmadığını sohbete yazar
 * /au status         -> ayarlar
 */
public class AuraClient implements ClientModInitializer {

    private static MinecraftClient mc;

    // ===================== AYARLAR =====================
    private static final double REACH = 3.0;
    private static final double SCAN_RANGE_SQ = 36.0;

    private static boolean enabled = false;
    private static boolean fullCrit = false;
    private static boolean shieldBreaker = false;
    private static boolean targetMobs = false;
    private static boolean simClick = true;   // true: gerçek tık simülasyonu (CPS'te görünür)
    private static int cps = 0;               // 0: cooldown'a göre vur, 1-20: saniyedeki tık sayısı
    private static int fov = 360;
    private static String bindName = null;

    // ===================== DURUM =====================
    private static LivingEntity target = null;
    private static final Random RNG = new Random();
    private static float clickBudget = 0f;
    private static boolean bindWasDown = false;
    private static boolean debug = false;
    private static int dbgTimer = 0;
    private static int prevSlot = -1;
    private static InputUtil.Key bindKey = null;

    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("hptotem-aura.properties");

    @Override
    public void onInitializeClient() {
        mc = MinecraftClient.getInstance();
        loadConfig();

        ClientTickEvents.START_CLIENT_TICK.register(client -> onStartTick());
        ClientTickEvents.END_CLIENT_TICK.register(client -> onEndTick());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("au")
                        .executes(ctx -> {
                            toggle(true);
                            return 1;
                        })
                        .then(ClientCommandManager.literal("bind")
                                .then(ClientCommandManager.argument("tus", StringArgumentType.word())
                                        .executes(ctx -> {
                                            setBind(StringArgumentType.getString(ctx, "tus"));
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("fov")
                                .then(ClientCommandManager.argument("derece", IntegerArgumentType.integer(1, 360))
                                        .executes(ctx -> {
                                            fov = IntegerArgumentType.getInteger(ctx, "derece");
                                            saveConfig();
                                            msg("§eFOV: §f" + fov);
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("crit")
                                .executes(ctx -> {
                                    fullCrit = !fullCrit;
                                    saveConfig();
                                    msg("§eFull crit: " + onOff(fullCrit));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("shield")
                                .executes(ctx -> {
                                    shieldBreaker = !shieldBreaker;
                                    if (!shieldBreaker) restoreSlot();
                                    saveConfig();
                                    msg("§eShield breaker: " + onOff(shieldBreaker));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("mob")
                                .executes(ctx -> {
                                    targetMobs = !targetMobs;
                                    saveConfig();
                                    msg("§eMoblara vur: " + onOff(targetMobs));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("cps")
                                .then(ClientCommandManager.argument("sayi", IntegerArgumentType.integer(0, 20))
                                        .executes(ctx -> {
                                            cps = IntegerArgumentType.getInteger(ctx, "sayi");
                                            clickBudget = 0f;
                                            saveConfig();
                                            msg(cps == 0 ? "§eCPS: §fcooldown'a göre" : "§eCPS: §f" + cps);
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("sim")
                                .executes(ctx -> {
                                    simClick = !simClick;
                                    saveConfig();
                                    msg("§eSim click (CPS'te görünür): " + onOff(simClick));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("debug")
                                .executes(ctx -> {
                                    debug = !debug;
                                    msg("§eDebug: " + onOff(debug));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("status")
                                .executes(ctx -> {
                                    msg("§e--- Aura ---");
                                    msg("§7Durum: " + onOff(enabled));
                                    msg("§7Bind: §f" + (bindName == null ? "yok" : bindName));
                                    msg("§7FOV: §f" + fov);
                                    msg("§7Full crit: " + onOff(fullCrit));
                                    msg("§7Shield breaker: " + onOff(shieldBreaker));
                                    msg("§7Moblara vur: " + onOff(targetMobs));
                                    msg("§7Sim click: " + onOff(simClick));
                                    msg("§7CPS: §f" + (cps == 0 ? "cooldown'a göre" : String.valueOf(cps)));
                                    return 1;
                                }))));
    }

    // ===================== KOMUT / AYAR =====================
    private static String onOff(boolean b) {
        return b ? "§aAçık" : "§cKapalı";
    }

    /** announce=false -> tuşla açılıp kapanınca sohbete yazmaz. */
    private static void toggle(boolean announce) {
        enabled = !enabled;
        target = null;
        clickBudget = 0f;
        if (!enabled) restoreSlot();
        if (announce) msg(enabled ? "§aAura açıldı" : "§cAura kapandı");
    }

    private static void msg(String s) {
        if (mc != null && mc.player != null) mc.player.sendMessage(Text.literal(s), false);
    }

    private static void dbg(String s) {
        if (!debug) return;
        if (++dbgTimer % 20 == 0) msg("§8[au] §7" + s);
    }

    private static InputUtil.Key resolveKey(String name) {
        String n = name.toLowerCase().replace('_', '.');
        String translation = n.startsWith("mouse") ? "key.mouse." + n.substring(5) : "key.keyboard." + n;
        return InputUtil.fromTranslationKey(translation);
    }

    private static void setBind(String name) {
        if (name.equalsIgnoreCase("none")) {
            bindName = null;
            bindKey = null;
            saveConfig();
            msg("§eBind silindi");
            return;
        }
        try {
            bindKey = resolveKey(name);
            bindName = name.toLowerCase();
            bindWasDown = true;
            saveConfig();
            msg("§eBind: §f" + bindName);
        } catch (IllegalArgumentException e) {
            msg("§cGeçersiz tuş: " + name + " §7(örnek: r, g, f4, right_shift, mouse4)");
        }
    }

    private static void loadConfig() {
        if (!Files.exists(CONFIG)) return;
        try (Reader r = Files.newBufferedReader(CONFIG)) {
            Properties p = new Properties();
            p.load(r);
            fov = Integer.parseInt(p.getProperty("fov", "360"));
            fullCrit = Boolean.parseBoolean(p.getProperty("crit", "false"));
            shieldBreaker = Boolean.parseBoolean(p.getProperty("shield", "false"));
            targetMobs = Boolean.parseBoolean(p.getProperty("mob", "false"));
            simClick = Boolean.parseBoolean(p.getProperty("sim", "true"));
            cps = Math.max(0, Math.min(20, Integer.parseInt(p.getProperty("cps", "0"))));
            String b = p.getProperty("bind", "");
            if (!b.isEmpty()) {
                bindKey = resolveKey(b);
                bindName = b;
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
    }

    private static void saveConfig() {
        try (Writer w = Files.newBufferedWriter(CONFIG)) {
            Properties p = new Properties();
            p.setProperty("fov", String.valueOf(fov));
            p.setProperty("crit", String.valueOf(fullCrit));
            p.setProperty("shield", String.valueOf(shieldBreaker));
            p.setProperty("mob", String.valueOf(targetMobs));
            p.setProperty("sim", String.valueOf(simClick));
            p.setProperty("cps", String.valueOf(cps));
            p.setProperty("bind", bindName == null ? "" : bindName);
            p.store(w, "aura");
        } catch (IOException e) {
            e.printStackTrace();
        }
    }

    // ===================== OYUN DURUMU =====================
    /** Envanter / ESC / sohbet / herhangi bir ekran açıkken veya pencere odakta değilken false. */
    private static boolean canAct() {
        return mc.player != null
                && mc.world != null
                && mc.interactionManager != null
                && mc.currentScreen == null
                && !mc.isPaused()
                && mc.isWindowFocused()
                && mc.mouse.isCursorLocked();
    }

    // ===================== TUŞ OKUMA (kontrol menüsünde görünmez) =====================
    private static boolean isDown(InputUtil.Key key) {
        long h = mc.getWindow().getHandle();
        if (key.getCategory() == InputUtil.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(h, key.getCode()) == GLFW.GLFW_PRESS;
        }
        return InputUtil.isKeyPressed(h, key.getCode());
    }

    private static void pollBind() {
        if (bindKey == null || !canAct()) {
            bindWasDown = bindKey != null && isDown(bindKey);
            return;
        }
        boolean down = isDown(bindKey);
        if (down && !bindWasDown) toggle(false); // sessiz
        bindWasDown = down;
    }

    // ===================== TICK: BAŞLANGIÇ (tıklama) =====================
    /** Bu noktada crosshair güncel: gerçekten bakılan yere vuruyoruz. */
    private static void onStartTick() {
        if (mc.player == null || mc.world == null) return;
        pollBind();

        if (!enabled) return;
        if (!canAct()) return;
        LivingEntity t = target;
        if (t == null || !t.isAlive()) { dbg("hedef yok"); return; }

        if (mc.player.isUsingItem()) {
            // Kılıç/kalkanla blok yapıyorsa (sağ tık basılı) bırak ve vur. Yemek, ok çekme vb. bozulmasın.
            if (mc.player.getActiveItem().getUseAction() == UseAction.BLOCK) {
                mc.interactionManager.stopUsingItem(mc.player);
            } else {
                dbg("item kullanılıyor: " + mc.player.getActiveItem().getUseAction());
                return;
            }
        }

        if (!(mc.crosshairTarget instanceof EntityHitResult ehr) || ehr.getEntity() != t) {
            dbg("crosshair hedefte değil");
            return;
        }

        Vec3d eye = mc.player.getEyePos();
        Vec3d hitPos = ehr.getPos();
        if (eye.distanceTo(hitPos) > REACH) { dbg("mesafe fazla"); return; }
        if (AuraUtil.isWebAt(hitPos)) { dbg("vuruş noktası ağda"); return; }
        if (AuraUtil.isBlockedByWall(eye, hitPos)) { dbg("duvar arkası"); return; }

        if (shieldBreaker && t.isBlocking() && findAxeSlot() != -1
                && !(mc.player.getMainHandStack().getItem() instanceof AxeItem)) {
            dbg("baltaya geçiş bekleniyor");
            return;
        }

        if (fullCrit && !canCrit()) { dbg("crit şartı yok (düşerken vurur, sprint kapalı olmalı)"); return; }

        if (cps > 0) {
            // CPS modu: cooldown'a bakmadan, saniyede ortalama cps kadar (hafif rastgele) tıkla
            clickBudget = Math.min(clickBudget + cps / 20f * (0.85f + RNG.nextFloat() * 0.30f), 1.5f);
            if (clickBudget < 1f) return;
            clickBudget -= 1f;
        } else {
            float need = fullCrit ? 0.95f : 0.92f;
            if (mc.player.getAttackCooldownProgress(0.5f) < need) { dbg("cooldown"); return; }
        }

        AuraUtil.attack(t, simClick);
        if (debug) msg("§8[au] §aVURULDU §7(" + (simClick ? "sim click" : "direkt") + ")");
    }

    // ===================== TICK: SON (hedef + rotasyon) =====================
    private static void onEndTick() {
        if (mc.player == null || mc.world == null) return;

        AuraUtil.releaseIfClicking();
        if (AuraUtil.verifyAttack() && debug) msg("§8[au] §eSim tık işlenmedi, direkt vuruldu");

        if (!enabled) {
            target = null;
            restoreSlot();
            return;
        }
        if (!canAct()) {
            target = null;
            return;
        }

        LivingEntity best = null;
        Vec3d bestPoint = null;
        double bestDist = Double.MAX_VALUE;

        for (Entity e : mc.world.getEntities()) {
            if (!(e instanceof LivingEntity le) || e == mc.player || e instanceof ArmorStandEntity) continue;
            if (!targetMobs && !(e instanceof PlayerEntity)) continue;
            if (!le.isAlive() || le.isSpectator()) continue;
            if (mc.player.squaredDistanceTo(le) > SCAN_RANGE_SQ) continue;
            if (AuraUtil.isFullyInsideWeb(le.getBoundingBox())) continue; // ağın TAM içinde

            Vec3d point = AuraUtil.findAimPoint(le, REACH);
            if (point == null) continue;                          // duvar / menzil / ağ
            if (AuraUtil.angleTo(point) > fov / 2.0) continue;    // FOV dışı

            double d = mc.player.getEyePos().distanceTo(point);
            if (d < bestDist) {
                bestDist = d;
                best = le;
                bestPoint = point;
            }
        }

        target = best;
        if (best == null) {
            restoreSlot();
            return;
        }

        handleShield(best);
        AuraUtil.rotateTowards(bestPoint);
    }

    // ===================== SHIELD BREAKER =====================
    private static void handleShield(LivingEntity t) {
        if (!shieldBreaker) {
            restoreSlot();
            return;
        }
        if (t.isBlocking()) {
            int axe = findAxeSlot();
            int cur = mc.player.getInventory().selectedSlot;
            if (axe != -1 && cur != axe) {
                if (prevSlot == -1) prevSlot = cur;
                mc.player.getInventory().selectedSlot = axe;
            }
        } else {
            restoreSlot();
        }
    }

    private static void restoreSlot() {
        if (prevSlot != -1 && mc != null && mc.player != null) {
            mc.player.getInventory().selectedSlot = prevSlot;
        }
        prevSlot = -1;
    }

    private static int findAxeSlot() {
        for (int i = 0; i < 9; i++) {
            if (mc.player.getInventory().getStack(i).getItem() instanceof AxeItem) return i;
        }
        return -1;
    }

    // ===================== CRIT =====================
    private static boolean canCrit() {
        PlayerEntity p = mc.player;
        return p.fallDistance > 0
                && !p.isOnGround()
                && !p.isClimbing()
                && !p.isTouchingWater()
                && !p.hasStatusEffect(StatusEffects.BLINDNESS)
                && !p.hasVehicle()
                && !p.isSprinting();
    }
}
