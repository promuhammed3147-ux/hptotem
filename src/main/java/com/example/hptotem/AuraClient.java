package com.example.hptotem;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.Optional;
import java.util.Random;

/**
 * Aura (Fabric 1.21, Yarn mappings).
 *
 * /au            -> aç / kapat
 * /au reach <x>  -> vurma mesafesini değiştir (varsayılan 3.0)
 */
public class AuraClient implements ClientModInitializer {

    private static final MinecraftClient mc = MinecraftClient.getInstance();
    private static final Random RNG = new Random();

    private static boolean enabled = false;
    private static double reach = 3.0;

    private static final double SCAN_RANGE_SQ = 36.0;   // 6 blok içindeki oyuncular taranır
    private static final float MIN_COOLDOWN = 0.92f;    // vuruş cooldown eşiği

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> onTick());

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal("au")
                        .executes(ctx -> {
                            toggle();
                            return 1;
                        })
                        .then(ClientCommandManager.literal("reach")
                                .then(ClientCommandManager.argument("deger", DoubleArgumentType.doubleArg(1.0, 6.0))
                                        .executes(ctx -> {
                                            reach = DoubleArgumentType.getDouble(ctx, "deger");
                                            msg("§eMesafe: §f" + reach);
                                            return 1;
                                        })))));
    }

    private static void toggle() {
        enabled = !enabled;
        msg(enabled ? "§aAura açıldı" : "§cAura kapandı");
    }

    private static void msg(String s) {
        if (mc.player != null) mc.player.sendMessage(Text.literal(s), false);
    }

    // ===================== ANA DÖNGÜ =====================
    private static void onTick() {
        if (!enabled || mc.player == null || mc.world == null || mc.interactionManager == null) return;
        if (mc.currentScreen != null) return;

        PlayerEntity best = null;
        Vec3d bestPoint = null;
        double bestDist = Double.MAX_VALUE;

        for (PlayerEntity p : mc.world.getPlayers()) {
            if (p == mc.player || !p.isAlive() || p.isSpectator()) continue;
            if (mc.player.squaredDistanceTo(p) > SCAN_RANGE_SQ) continue;

            // Ağın içinde TAM içerideyse hedef alma
            if (isFullyInsideWeb(p.getBoundingBox())) continue;

            // Menzilde + duvarsız + ağın dışında bir nokta var mı?
            Vec3d point = findAimPoint(p);
            if (point == null) continue;

            double d = mc.player.getEyePos().distanceTo(point);
            if (d < bestDist) {
                bestDist = d;
                best = p;
                bestPoint = point;
            }
        }

        if (best == null) return;

        rotateTowards(bestPoint);

        if (mc.player.getAttackCooldownProgress(0.5f) < MIN_COOLDOWN) return;

        // Dönüşten sonra bakış çizgisi gerçekten hitbox'a çarpıyor mu? (vurulan yere vur)
        Vec3d eye = mc.player.getEyePos();
        Vec3d end = eye.add(mc.player.getRotationVec(1.0f).multiply(reach));
        Optional<Vec3d> hit = best.getBoundingBox().raycast(eye, end);
        if (hit.isEmpty()) return;

        Vec3d hitPos = hit.get();
        if (eye.distanceTo(hitPos) > reach) return;
        if (isWebAt(hitPos)) return;                 // vurulan nokta ağın içindeyse vurma
        if (isBlockedByWall(eye, hitPos)) return;    // duvar arkası

        mc.interactionManager.attackEntity(mc.player, best);
        mc.player.swingHand(Hand.MAIN_HAND);
    }

    // ===================== HEDEF NOKTASI =====================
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

    // ===================== DUVAR / AĞ =====================
    /** COLLIDER şekli: ağın çarpışması yok, o yüzden ağ duvar sayılmaz; katı bloklar sayılır. */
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

        // Yumuşak ve hafif rastgele hız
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
