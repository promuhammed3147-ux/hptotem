package com.example.hptotem;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;

public class AimAssistClient implements ClientModInitializer {

    // ---- Ayarlar ----
    private static boolean enabled = false;
    private static double range = 5.0;
    private static int fov = 90;
    private static int speed = 15;                    // 1-100, düşük = daha yumuşak
    private static boolean onlyWhileClicking = false;

    // ---- Tuş ataması (Kontroller menüsünde görünmez) ----
    private static InputUtil.Key bindKey = null;
    private static boolean bindWasDown = false;

    private static long lastFrameNanos = 0L;

    private static final Path BIND_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("hptotem-aim-bind.txt");

    @Override
    public void onInitializeClient() {
        loadBind();
        registerCommands();
        ClientTickEvents.END_CLIENT_TICK.register(AimAssistClient::handleBind);
        WorldRenderEvents.START.register(context -> onFrame(MinecraftClient.getInstance()));
    }

    // ---- Ana mantık (her kare) ----
    private static void onFrame(MinecraftClient client) {
        long nowN = System.nanoTime();
        double dt = lastFrameNanos == 0L ? 0.016 : (nowN - lastFrameNanos) / 1_000_000_000.0;
        lastFrameNanos = nowN;
        dt = Math.min(dt, 0.1);

        if (!enabled) return;
        ClientPlayerEntity self = client.player;
        if (self == null || client.world == null) return;
        if (client.currentScreen != null) return;
        if (!self.isAlive() || self.isSpectator()) return;
        if (onlyWhileClicking && !client.options.attackKey.isPressed()) return;

        PlayerEntity target = findBestTarget(client, self);
        if (target == null) return;

        Vec3d eye = self.getEyePos();
        Vec3d aim = aimPoint(target);
        double dx = aim.x - eye.x;
        double dy = aim.y - eye.y;
        double dz = aim.z - eye.z;
        double horiz = Math.sqrt(dx * dx + dz * dz);

        float targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float targetPitch = (float) (-Math.toDegrees(Math.atan2(dy, horiz)));

        float dYaw = MathHelper.wrapDegrees(targetYaw - self.getYaw());
        float dPitch = targetPitch - self.getPitch();

        // Çok küçük farkta uğraşma (titremeyi önler)
        if (Math.abs(dYaw) < 0.25f && Math.abs(dPitch) < 0.25f) return;

        // 1) Üstel yumuşatma: hedefe yaklaştıkça yavaşlar
        double base = Math.min(0.5, (speed / 100.0) * 0.5);
        double alpha = 1.0 - Math.pow(1.0 - base, dt / 0.05);

        // 2) Dönüş hızı sınırı (derece/saniye): uzak açıda bile birden dönmez
        double maxStep = (20.0 + speed * 5.0) * dt;

        float stepYaw = MathHelper.clamp((float) (dYaw * alpha), (float) -maxStep, (float) maxStep);
        float stepPitch = MathHelper.clamp((float) (dPitch * alpha * 0.8),
                (float) (-maxStep * 0.8), (float) (maxStep * 0.8));

        self.setYaw(self.getYaw() + stepYaw);
        self.setPitch(MathHelper.clamp(self.getPitch() + stepPitch, -90.0f, 90.0f));
    }

    private static Vec3d aimPoint(PlayerEntity p) {
        return p.getPos().add(0.0, p.getHeight() * 0.75, 0.0);
    }

    // ---- Hedef seçimi ----
    private static PlayerEntity findBestTarget(MinecraftClient client, ClientPlayerEntity self) {
        ClientWorld world = client.world;
        if (world == null) return null;

        PlayerEntity best = null;
        double bestAngle = fov / 2.0;
        Vec3d eye = self.getEyePos();
        Vec3d look = self.getRotationVec(1.0f);

        for (PlayerEntity p : world.getPlayers()) {
            if (p == self || !p.isAlive() || p.isSpectator()) continue;
            if (LoCokClient.isFriend(p.getGameProfile().getName())) continue;
            if (self.distanceTo(p) > range) continue;
            if (!self.canSee(p)) continue;
            if (webBlocked(world, eye, p)) continue;

            Vec3d to = aimPoint(p).subtract(eye).normalize();
            double dot = MathHelper.clamp(look.dotProduct(to), -1.0, 1.0);
            double angle = Math.toDegrees(Math.acos(dot));
            if (angle <= bestAngle) {
                best = p;
                bestAngle = angle;
            }
        }
        return best;
    }

    /** Oyuncu örümcek ağının içindeyse ya da arada ağ varsa true döner. */
    private static boolean webBlocked(ClientWorld world, Vec3d eye, PlayerEntity p) {
        if (world.getBlockState(p.getBlockPos()).isOf(Blocks.COBWEB)) return true;
        Vec3d head = p.getEyePos();
        if (world.getBlockState(BlockPos.ofFloored(head)).isOf(Blocks.COBWEB)) return true;

        Vec3d diff = head.subtract(eye);
        double len = diff.length();
        int steps = (int) Math.ceil(len / 0.25);
        for (int i = 1; i < steps; i++) {
            Vec3d pt = eye.add(diff.multiply(i / (double) steps));
            if (world.getBlockState(BlockPos.ofFloored(pt)).isOf(Blocks.COBWEB)) return true;
        }
        return false;
    }

    // ---- Tuşla aç/kapa (sessiz, ekrana yazı çıkmaz) ----
    private static void handleBind(MinecraftClient client) {
        if (bindKey == null || client.player == null) {
            bindWasDown = false;
            return;
        }
        if (client.currentScreen != null) {
            bindWasDown = false;
            return;
        }
        long window = client.getWindow().getHandle();
        boolean down;
        if (bindKey.getCategory() == InputUtil.Type.MOUSE) {
            down = GLFW.glfwGetMouseButton(window, bindKey.getCode()) == GLFW.GLFW_PRESS;
        } else {
            down = InputUtil.isKeyPressed(window, bindKey.getCode());
        }
        if (down && !bindWasDown) {
            enabled = !enabled;
        }
        bindWasDown = down;
    }

    private static InputUtil.Key parseKey(String raw) {
        String s = raw.toLowerCase(Locale.ROOT).trim();
        try {
            if (s.startsWith("mouse")) {
                int n = Integer.parseInt(s.substring(5));
                if (n < 3) {
                    return null;
                }
                return InputUtil.fromTranslationKey("key.mouse." + n);
            }
            return InputUtil.fromTranslationKey("key.keyboard." + s);
        } catch (Exception e) {
            return null;
        }
    }

    private static void loadBind() {
        try {
            if (Files.exists(BIND_FILE)) {
                String s = Files.readString(BIND_FILE).trim();
                if (!s.isEmpty()) {
                    bindKey = InputUtil.fromTranslationKey(s);
                }
            }
        } catch (Exception e) {
            bindKey = null;
        }
    }

    private static void saveBind() {
        try {
            if (bindKey == null) {
                Files.deleteIfExists(BIND_FILE);
            } else {
                Files.writeString(BIND_FILE, bindKey.getTranslationKey());
            }
        } catch (IOException e) {
            // yoksay
        }
    }

    // ---- Komutlar ----
    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(
                ClientCommandManager.literal("cok")
                    .executes(ctx -> {
                        enabled = !enabled;
                        reply(ctx.getSource(), "AimAssist: " + onOff(enabled));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("range")
                        .then(ClientCommandManager.argument("blok", DoubleArgumentType.doubleArg(1.0, 12.0))
                            .executes(ctx -> {
                                range = DoubleArgumentType.getDouble(ctx, "blok");
                                reply(ctx.getSource(), "Menzil: §e" + range + " §fblok");
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("fov")
                        .then(ClientCommandManager.argument("derece", IntegerArgumentType.integer(10, 360))
                            .executes(ctx -> {
                                fov = IntegerArgumentType.getInteger(ctx, "derece");
                                reply(ctx.getSource(), "FOV: §e" + fov + "°");
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("speed")
                        .then(ClientCommandManager.argument("deger", IntegerArgumentType.integer(1, 100))
                            .executes(ctx -> {
                                speed = IntegerArgumentType.getInteger(ctx, "deger");
                                reply(ctx.getSource(), "Hız: §e" + speed);
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("click")
                        .executes(ctx -> {
                            onlyWhileClicking = !onlyWhileClicking;
                            reply(ctx.getSource(), "Sadece sol tıkta çalış: " + onOff(onlyWhileClicking));
                            return 1;
                        }))
                    .then(ClientCommandManager.literal("bind")
                        .executes(ctx -> {
                            reply(ctx.getSource(), "Atanmış tuş: §e"
                                    + (bindKey == null ? "yok"
                                    : bindKey.getLocalizedText().getString()));
                            return 1;
                        })
                        .then(ClientCommandManager.argument("tus", StringArgumentType.word())
                            .executes(ctx -> {
                                String raw = StringArgumentType.getString(ctx, "tus");
                                if (raw.equalsIgnoreCase("none") || raw.equalsIgnoreCase("yok")
                                        || raw.equalsIgnoreCase("clear")) {
                                    bindKey = null;
                                    bindWasDown = false;
                                    saveBind();
                                    reply(ctx.getSource(), "Tuş ataması §ckaldırıldı§f.");
                                    return 1;
                                }
                                InputUtil.Key key = parseKey(raw);
                                if (key == null) {
                                    reply(ctx.getSource(), "§cGeçersiz tuş: §e" + raw
                                            + " §7(örn: r, g, x, f6, space, left.alt, mouse4)");
                                    return 0;
                                }
                                bindKey = key;
                                bindWasDown = true;
                                saveBind();
                                reply(ctx.getSource(), "Tuş atandı: §e"
                                        + key.getLocalizedText().getString());
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("status")
                        .executes(ctx -> {
                            reply(ctx.getSource(), "AimAssist: " + onOff(enabled)
                                    + " §7| Menzil: §e" + range
                                    + " §7| FOV: §e" + fov
                                    + " §7| Hız: §e" + speed
                                    + " §7| Sol tık: " + onOff(onlyWhileClicking)
                                    + " §7| Tuş: §e" + (bindKey == null ? "yok"
                                    : bindKey.getLocalizedText().getString())
                                    + " §7| Arkadaş: §e" + LoCokClient.count());
                            return 1;
                        }))
            );
        });
    }

    private static String onOff(boolean v) {
        return v ? "§aAÇIK" : "§cKAPALI";
    }

    private static void reply(FabricClientCommandSource src, String msg) {
        src.sendFeedback(Text.literal("§8[§bÇok§8] §f" + msg));
    }
          }
