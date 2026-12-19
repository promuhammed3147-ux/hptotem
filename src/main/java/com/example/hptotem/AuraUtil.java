package com.example.hptotem;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Hand;
import org.lwjgl.glfw.GLFW;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.LivingEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.lang.reflect.Method;
import java.util.Random;

/** Aura yardımcıları: duvar/ağ kontrolü, hedef noktası, rotasyon, tık simülasyonu. */
public class AuraUtil {

    private static final Random RNG = new Random();

    private static MinecraftClient mc() {
        return MinecraftClient.getInstance();
    }

    // ===================== DUVAR / AĞ =====================
    /** COLLIDER şekli: ağın çarpışması yok (duvar sayılmaz), katı bloklar sayılır. */
    public static boolean isBlockedByWall(Vec3d from, Vec3d to) {
        MinecraftClient mc = mc();
        var res = mc.world.raycast(new RaycastContext(from, to,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, mc.player));
        return res.getType() == HitResult.Type.BLOCK;
    }

    public static boolean isWebAt(Vec3d p) {
        return mc().world.getBlockState(BlockPos.ofFloored(p)).isOf(Blocks.COBWEB);
    }

    /** Hitbox'ın kesiştiği TÜM bloklar ağ ise tam içeride sayılır. Bir parça bile dışarıdaysa false. */
    public static boolean isFullyInsideWeb(Box box) {
        MinecraftClient mc = mc();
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

    // ===================== HEDEF NOKTASI =====================
    public static double angleTo(Vec3d point) {
        MinecraftClient mc = mc();
        Vec3d dir = point.subtract(mc.player.getEyePos()).normalize();
        double dot = MathHelper.clamp(mc.player.getRotationVec(1.0f).dotProduct(dir), -1.0, 1.0);
        return Math.toDegrees(Math.acos(dot));
    }

    /** Hitbox üzerinde menzilde, duvarsız, ağ dışında kalan ve bakışa en yakın noktayı seçer. */
    public static Vec3d findAimPoint(LivingEntity t, double reach) {
        MinecraftClient mc = mc();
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
                    if (eye.distanceTo(p) > reach - 0.05) continue;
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

    // ===================== ROTASYON =====================
    public static float[] calcRotation(Vec3d from, Vec3d to) {
        double dx = to.x - from.x, dy = to.y - from.y, dz = to.z - from.z;
        double h = Math.sqrt(dx * dx + dz * dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, h));
        return new float[]{MathHelper.wrapDegrees(yaw), MathHelper.clamp(pitch, -90f, 90f)};
    }

    public static void rotateTowards(Vec3d point) {
        MinecraftClient mc = mc();
        float curYaw = MathHelper.wrapDegrees(mc.player.getYaw());
        float curPitch = mc.player.getPitch();

        float[] rot = calcRotation(mc.player.getEyePos(), point);
        float tDy = MathHelper.wrapDegrees(rot[0] - curYaw);
        float tDp = rot[1] - curPitch;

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

    // ===================== TIK SİMÜLASYONU (CPS'te görünür) =====================


    private static Method mouseButtonMethod = null;
    private static boolean mouseReflectionTried = false;
    private static boolean clicking = false;
    private static LivingEntity pendingTarget = null;
    private static float cdBefore = 0f;

    private static boolean isDown(InputUtil.Key key) {
        long h = mc().getWindow().getHandle();
        if (key.getCategory() == InputUtil.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(h, key.getCode()) == GLFW.GLFW_PRESS;
        }
        return InputUtil.isKeyPressed(h, key.getCode());
    }

    private static InputUtil.Key attackBoundKey() {
        return InputUtil.fromTranslationKey(mc().options.attackKey.getBoundKeyTranslationKey());
    }

    /** Mouse.onMouseButton'u çağırır: gerçek tık gibi işlenir, CPS sayaçları görür. */
    private static boolean fireMouse(int button, int action) {
        if (!mouseReflectionTried) {
            mouseReflectionTried = true;
            try {
                var resolver = FabricLoader.getInstance().getMappingResolver();
                String cls = resolver.mapClassName("intermediary", "net.minecraft.class_312");
                String mth = resolver.mapMethodName("intermediary", "net.minecraft.class_312", "method_1601", "(JIII)V");
                mouseButtonMethod = Class.forName(cls).getDeclaredMethod(mth, long.class, int.class, int.class, int.class);
                mouseButtonMethod.setAccessible(true);
            } catch (Throwable t) {
                mouseButtonMethod = null;
            }
        }
        if (mouseButtonMethod == null) return false;
        try {
            mouseButtonMethod.invoke(mc().mouse, mc().getWindow().getHandle(), button, action, 0);
            return true;
        } catch (Throwable t) {
            mouseButtonMethod = null;
            return false;
        }
    }

    /** sim=true: tık simülasyonu (CPS'te görünür). sim=false: direkt vurur. */
    public static void attack(LivingEntity t, boolean sim) {
        if (sim) {
            pendingTarget = t;
            cdBefore = mc().player.getAttackCooldownProgress(0f);
            pressAttack();
        } else {
            pendingTarget = null;
            mc().interactionManager.attackEntity(mc().player, t);
            mc().player.swingHand(Hand.MAIN_HAND);
        }
    }

    /**
     * Tick sonunda çağrılır. Simüle edilen tık vuruşu gerçekten yaptırdı mı kontrol eder:
     * vuruş olduysa cooldown sıfırlanır. Sıfırlanmadıysa oyun tıkı yutmuştur, direkt vurur.
     * @return true: tık işlemedi, direkt vuruş yapıldı
     */
    public static boolean verifyAttack() {
        LivingEntity t = pendingTarget;
        pendingTarget = null;
        if (t == null || mc().player == null || !t.isAlive()) return false;
        if (cdBefore > 0.5f && mc().player.getAttackCooldownProgress(0f) > 0.5f) {
            mc().interactionManager.attackEntity(mc().player, t);
            mc().player.swingHand(Hand.MAIN_HAND);
            return true;
        }
        return false;
    }

    private static void pressAttack() {
        InputUtil.Key k = attackBoundKey();
        boolean ok = k.getCategory() == InputUtil.Type.MOUSE && fireMouse(k.getCode(), GLFW.GLFW_PRESS);
        if (!ok) {
            KeyBinding.onKeyPressed(k);
            mc().options.attackKey.setPressed(true);
        }
        clicking = true;
    }

    /** Tick sonunda çağrılır: basılı tutulan tıkı bırakır. */
    public static void releaseIfClicking() {
        if (!clicking) return;
        InputUtil.Key k = attackBoundKey();
        boolean physical = isDown(k);
        boolean ok = k.getCategory() == InputUtil.Type.MOUSE && !physical && fireMouse(k.getCode(), GLFW.GLFW_RELEASE);
        if (!ok) mc().options.attackKey.setPressed(physical);
        clicking = false;
    }
}
