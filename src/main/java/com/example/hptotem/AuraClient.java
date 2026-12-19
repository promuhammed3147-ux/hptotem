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
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * Aura: sadece nişan alır, vurmaz (vurmayı TriggerBot yapar). Fabric 1.21, Yarn mappings.
 * Yardımcılar AuraUtil.java içinde.
 *
 * /au                -> aç / kapat
 * /au bind <tus>     -> aç/kapat tuşu (r, g, f4, right_shift, mouse4). "none" = sil. Tuşla açınca sohbete yazmaz.
 * /au fov <1-360>    -> hedef alma görüş açısı
 * /au shield         -> shield breaker (hedef blok yapınca baltaya geç)
 * /au mob            -> oyuncuların yanında moblara da nişan al
 * /au status         -> ayarlar
 *
 * Nişan alınan hedef: 3 blok hitbox mesafesinde, duvar arkasında olmayan, ağın TAM içinde olmayan.
 * Envanter / ESC / sohbet açıkken çalışmaz.
 */
public class AuraClient implements ClientModInitializer {

    private static MinecraftClient mc;

    // ===================== AYARLAR =====================
    private static final double REACH = 3.0;
    private static final double SCAN_RANGE_SQ = 36.0;

    private static boolean enabled = false;
    private static boolean shieldBreaker = false;
    private static boolean targetMobs = false;
    private static int fov = 360;
    private static String bindName = null;

    // ===================== DURUM =====================
    private static boolean bindWasDown = false;
    private static int prevSlot = -1;
    private static InputUtil.Key bindKey = null;

    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("hptotem-aura.properties");

    @Override
    public void onInitializeClient() {
        mc = MinecraftClient.getInstance();
        loadConfig();

        ClientTickEvents.END_CLIENT_TICK.register(client -> onTick());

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
                                    msg("§eMoblara nişan: " + onOff(targetMobs));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("status")
                                .executes(ctx -> {
                                    msg("§e--- Aura ---");
                                    msg("§7Durum: " + onOff(enabled));
                                    msg("§7Bind: §f" + (bindName == null ? "yok" : bindName));
                                    msg("§7FOV: §f" + fov);
                                    msg("§7Shield breaker: " + onOff(shieldBreaker));
                                    msg("§7Moblara nişan: " + onOff(targetMobs));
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
        if (!enabled) restoreSlot();
        if (announce) msg(enabled ? "§aAura açıldı" : "§cAura kapandı");
    }

    private static void msg(String s) {
        if (mc != null && mc.player != null) mc.player.sendMessage(Text.literal(s), false);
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
            shieldBreaker = Boolean.parseBoolean(p.getProperty("shield", "false"));
            targetMobs = Boolean.parseBoolean(p.getProperty("mob", "false"));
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
            p.setProperty("shield", String.valueOf(shieldBreaker));
            p.setProperty("mob", String.valueOf(targetMobs));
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

    // ===================== ANA DÖNGÜ =====================
    private static void onTick() {
        if (mc.player == null || mc.world == null) return;
        pollBind();

        if (!enabled) {
            restoreSlot();
            return;
        }
        if (!canAct()) return;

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
}
