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
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.AxeItem;
import net.minecraft.text.Text;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.Random;

/**
 * Aura (Fabric 1.21 / 1.21.1, Yarn mappings).
 *
 * /au                -> aç / kapat
 * /au bind <tus>     -> aç/kapat tuşu ata (ör: r, g, right_shift, mouse4). "none" = sil
 * /au fov <1-360>    -> hedef alma görüş açısı
 * /au crit           -> sadece tam critical vur (aç/kapat)
 * /au shield         -> shield breaker (aç/kapat)
 * /au status         -> ayarları göster
 */
public class AuraClient implements ClientModInitializer {

    private static MinecraftClient mc;
    private static final Random RNG = new Random();

    // ===================== AYARLAR =====================
    private static final double REACH = 3.0;
    private static final double SCAN_RANGE_SQ = 36.0;

    private static boolean enabled = false;
    private static boolean fullCrit = false;
    private static boolean shieldBreaker = false;
    private static int fov = 360;
    private static String bindName = null; // "r", "mouse4" ...

    // ===================== DURUM =====================
    private static PlayerEntity target = null;
    private static boolean clicking = false;
    private static boolean bindWasDown = false;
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
                            toggle();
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
                                    msg("§eFull crit: " + (fullCrit ? "§aAçık" : "§cKapalı"));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("shield")
                                .executes(ctx -> {
                                    shieldBreaker = !shieldBreaker;
                                    if (!shieldBreaker) restoreSlot();
                                    saveConfig();
                                    msg("§eShield breaker: " + (shieldBreaker ? "§aAçık" : "§cKapalı"));
                                    return 1;
                                }))
                        .then(ClientCommandManager.literal("status")
                                .executes(ctx -> {
                                    msg("§e--- Aura ---");
                                    msg("§7Durum: " + (enabled ? "§aAçık" : "§cKapalı"));
                                    msg("§7Bind: §f" + (bindName == null ? "yok" : bindName));
                                    msg("§7FOV: §f" + fov);
                                    msg("§7Full crit: " + (fullCrit ? "§aAçık" : "§cKapalı"));
                                    msg("§7Shield breaker: " + (shieldBreaker ? "§aAçık" : "§cKapalı"));
                                    return 1;
                                }))));
    }

    // ===================== KOMUT / AYAR =====================
    private static void toggle() {
        enabled = !enabled;
        target = null;
        if (!enabled) restoreSlot();
        msg(enabled ? "§aAura açıldı" : "§cAura kapandı");
    }

    private static void msg(String s) {
        if (mc != null && mc.player != null) mc.player.sendMessage(Text.literal(s), false);
    }

    private static InputUtil.Key resolveKey(String name) {
        String n = name.toLowerCase().replace('_', '.');
        String translation = n.startsWith("mouse") ? "key.mouse." + n.substring(5) : "key.keyboard." + n;
        return InputUtil.fromTranslationKey(translation); // bilinmeyen tuşta IllegalArgumentException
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
            bindWasDown = true; // atama anında tetiklenmesin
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
            p.setProperty("bind", bindName == null ? "" : bindName);
            p.store(w, "aura");
        } catch (IOException e) {
            e.printStackTrace();
        }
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
        if (bindKey == null || mc.currentScreen != null) {
            bindWasDown = false;
            return;
        }
        boolean down = isDown(bindKey);
        if (down && !bindWasDown) toggle();
        bindWasDown = down;
    }

    // ===================== TICK: BAŞLANGIÇ (tıklama) =====================
    /** Crosshair bu noktada güncel: gerçekten bakılan yere vuruyoruz. */
    private static void onStartTick() {
        if (mc.player == null || mc.world == null) return;
        pollBind();

        if (!enabled || mc.interactionManager == null || mc.currentScreen != null) return;
        if (mc.player.isUsingItem()) return;

        PlayerEntity t = target;
        if (t == null || !t.isAlive()) return;

        // Sadece tam olarak crosshair'in üstündeki hedefe vur
        if (!(mc.crosshairTarget instanceof EntityHitResult ehr) || ehr.getEntity() != t) return;

        Vec3d eye = mc.player.getEyePos();
        Vec3d hitPos = ehr.getPos();
        if (eye.distanceTo(hitPos) > REACH) return;
        if (isWebAt(hitPos)) return;               // vurulan nokta ağın içindeyse vurma
        if (isBlockedByWall(eye, hitPos)) return;  // duvar arkası

        // Shield breaker: hedef blokluyorsa baltaya geçmeyi bekle
        if (shieldBreaker && t.isBlocking() && findAxeSlot() != -1
                && !(mc.player.getMainHandStack().getItem() instanceof AxeItem)) {
            return;
        }

        float need = fullCrit ? 0.95f : 0.92f;
        if (mc.player.getAttackCooldownProgress(0.5f) < need) return;
        if (fullCrit && !canCrit()) return;

        // Gerçek sol tık gibi simüle et (CPS sayaçlarında görünür)
        InputUtil.Key attackKey = attackBoundKey();
        KeyBinding.onKeyPressed(attackKey);
        mc.options.attackKey.setPressed(true);
        clicking = true;
    }

    // ===================== TICK: SON (hedef + rotasyon) =====================
    private static void onEndTick() {
        if (mc.player == null || mc.world == null) return;

        if (clicking) {
            mc.options.attackKey.setPressed(isDown(attackBoundKey()));
            clicking = false;
        }

        if (!enabled || mc.currentScreen != null) {
            target = null;
            if (!enabled) restoreSlot();
            return;
        }

        PlayerEntity best = null;
        Vec3d bestPoint = null;
        double bestDist = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player || !p.isAlive() || p.isSpectator()) continue;
            if (mc.player.squaredDistanceTo(p) > SCAN_RANGE_SQ) continue;
            if (isFullyInsideWeb(p.getBoundingBox())) continue; // ağın TAM içinde

            Vec3d point = findAimPoint(p);
            if (point == null) continue;                        // duvar / menzil / ağ
            if (angleTo(point) > fov / 2.0) continue;           // FOV dışı

            double d = mc.player.getEyePos().distanceTo(point);
            if (d < bestDist) {
                bestDist = d;
                best = p;
                bestPoint = point;
            }
        }

        target = best;
        if (best == null) {
            restoreSlot();
            return;
        }

        handleShield(best);
        rotateTowards(bestPoint);
    }

    // ===================== SHIELD BREAKER =====================
    private static void handleShield(PlayerEntity t) {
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
            restoreSlot(); // kalkan düştü, eski silaha dön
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

    private static InputUtil.Key attackBoundKey() {
        return InputUtil.fromTranslationKey(mc.options.attackKey.getBoundKeyTranslationKey());
    }

    // ===================== HEDEF NOKTASI =====================
    private static double angleTo(Vec3d point) {
        Vec3d dir = point.subtract(mc.player.getEyePos()).normalize();
        double dot = MathHelper.clamp(mc.player.getRotationVec(1.0f).dotProduct(dir), -1.0, 1.0);
        return Math.toDegrees(Math.acos(dot));
    }

    /** Hitbox üzerinde menzilde, duvarsız, ağ dışında kalan ve bakışa en yakın noktayı seçer. */
    private static Vec3d findAimPoint(PlayerEntity t) {
        Box b = t.getBoundingBox().contract(0.05);
        Vec3d eye = mc.player.getEyePos();
        float curYaw = MathHelper.wrapDegrees(mc.player.getYaw());
        float curPitch = mc.player.getPitch();

        double[] xs = {b.minX, (b.minX + b.maxX) / 2, b.maxX};
        double[] zs = {b.minZ, (b.minZ + b.maxZ) / 2, b.maxZ};

        Vec3d best = null;
        double bestScore = Double.MAX_VALUE;

        for (int yi = 0; yi <= 4; yi++) {
            double y = b.minY + (b.maxY - b.minY) * (yi / 4.0);
            for (double x : xs) {
                for (double z : zs) {
                    Vec3d p = new Vec3d(x, y, z);
                    if (eye.distanceTo(p) > REACH - 0.05) continue;
                    if (isWebAt(p)) continue;
                    if (isBlockedByWall(eye, p)) continue;

                    float[] rot = calcRotation(eye, p);
                    float dy = MathHelper.wrapDegrees(rot[0] - curYaw);
                    float dp = rot[1] - curPitch;
                    double score = dy * dy + dp * dp;
                    if (score < bestScore) {
                        bestScore = score;
                        best = p;
                    }
                }
            }
        }
        return best;
    }

    // ===================== DUVAR / AĞ =====================
    /** COLLIDER şekli: ağın çarpışması yok (duvar sayılmaz), katı bloklar sayılır. */
    private static boolean isBlockedByWall(Vec3d from, Vec3d to) {
        var res = mc.world.raycast(new RaycastContext(from, to,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return res.getType() == HitResult.Type.BLOCK;
    }

    private static boolean isWebAt(Vec3d p) {
        return mc.world.getBlockState(BlockPos.ofFloored(p)).isOf(Blocks.COBWEB);
    }

    /** Hitbox'ın kesiştiği TÜM bloklar ağ ise tam içeride sayılır. Bir parça bile dışarıdaysa false. */
    private static boolean isFullyInsideWeb(Box box) {
        double e = 1.0E-4;
        int x0 = MathHelper.floor(box.minX + e), x1 = MathHelper.floor(box.maxX - e);
        int y0 = MathHelper.floor(box.minY + e), y1 = MathHelper.floor(box.maxY - e);
        int z0 = MathHelper.floor(box.minZ + e), z1 = MathHelper.floor(box.maxZ - e);

        boolean anyWeb = false;
        for (int x = x0; x <= x1; x++) {
            for (int y = y0; y <= y1; y++) {
                for (int z = z0; z <= z1; z++) {
                    if (mc.world.getBlockState(new BlockPos(x, y, z)).isOf(Blocks.COBWEB)) {
                        anyWeb = true;
                    } else {
                        return false;
                    }
                }
            }
        }
        return anyWeb;
    }

    // ===================== ROTASYON =====================
    private static float[] calcRotation(Vec3d from, Vec3d to) {
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
        return new float[]{MathHelper.wrapDegrees(yaw), MathHelper.clamp(pitch, -90f, 90f)};
    }

    private static void rotateTowards(Vec3d point) {
        float curYaw = MathHelper.wrapDegrees(mc.player.getYaw());
        float curPitch = mc.player.getPitch();

        float[] target = calcRotation(mc.player.getEyePos(), point);
        float tDy = MathHelper.wrapDegrees(target[0] - curYaw);
        float tDp = target[1] - curPitch;

        float speed = 0.30f + RNG.nextFloat() * 0.20f;
        float dy = MathHelper.clamp(tDy * speed, -45f, 45f);
        float dp = MathHelper.clamp(tDp * speed, -30f, 30f);

        // Mouse hassasiyeti adımına (GCD) yuvarla
        double sens = mc.options.getMouseSensitivity().getValue() * 0.6 + 0.2;
        float gcd = (float) (sens * sens * sens * 8.0 * 0.15);
        if (gcd > 0) {
            dy = Math.round(dy / gcd) * gcd;
            dp = Math.round(dp / gcd) * gcd;
        }

        mc.player.setYaw(mc.player.getYaw() + dy);
        mc.player.setPitch(MathHelper.clamp(curPitch + dp, -90f, 90f));
    }
}
