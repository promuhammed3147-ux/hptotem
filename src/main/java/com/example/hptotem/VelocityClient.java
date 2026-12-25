package com.example.hptotem;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.network.packet.Packet;
import net.minecraft.network.packet.c2s.play.PlayerActionC2SPacket;
import net.minecraft.network.packet.c2s.play.PlayerMoveC2SPacket;
import net.minecraft.network.packet.s2c.common.CommonPingS2CPacket;
import net.minecraft.network.packet.s2c.play.EntityVelocityUpdateS2CPacket;
import net.minecraft.network.packet.s2c.play.ExplosionS2CPacket;
import net.minecraft.network.packet.s2c.play.PlayerPositionLookS2CPacket;
import net.minecraft.text.Text;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public class VelocityClient implements ClientModInitializer {
    public enum Mode { Matrix, Cancel, Sunrise, Custom, Redirect, OldGrim, Jump, GrimNew }
    public enum JumpMode { Motion, Jump, Both }

    // config
    private static final int kDefaultKey = GLFW.GLFW_KEY_V;
    private static Mode mode = Mode.Matrix;
    private static JumpMode jumpMode = JumpMode.Jump;
    private static boolean onlyAura = false;
    private static boolean pauseInWater = false;
    private static boolean explosions = true;
    private static boolean pauseOnFlag = false;
    private static boolean fire = false;
    private static float vertical = 0.0f;
    private static float horizontal = 0.0f;
    private static float motion = 0.42f;
    private static boolean fail = true;
    private static float failRate = 0.3f;
    private static float jumpRate = 0.25f;

    private static final MinecraftClient mc = MinecraftClient.getInstance();
    private static boolean enabled, keyWasDown;
    private static boolean doJump, failJump, skip, flag;
    private static int grimTicks, ccCooldown;

    private static final Path BIND_FILE = FabricLoader.getInstance().getConfigDir().resolve("hptotem_velocity.txt");
    private static int toggleKey = kDefaultKey;
    private static boolean binding, bindArmed;
    private static int bindTicks;

    @Override
    public void onInitializeClient() {
        loadBind();

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommandManager.literal("want")
                        // /want toggle -> tus olmadan ac/kapat
                        .then(ClientCommandManager.literal("toggle").executes(ctx -> {
                            toggle();
                            return 1;
                        }))
                        // /want bind  -> tusa basarak ata (klavye ile)
                        // /want bind r -> yazarak ata
                        // /want bind none -> bind sil
                        .then(ClientCommandManager.literal("bind")
                                .executes(ctx -> {
                                    binding = true;
                                    bindArmed = false;
                                    bindTicks = 0;
                                    ctx.getSource().sendFeedback(Text.literal(
                                            "Velocity: tusa bas (10 sn, ESC = bind sil). Telefonda: /want bind <tus>"));
                                    return 1;
                                })
                                .then(ClientCommandManager.argument("tus", StringArgumentType.word())
                                        .executes(ctx -> {
                                            String name = StringArgumentType.getString(ctx, "tus");
                                            binding = false;
                                            if (name.equalsIgnoreCase("none")) {
                                                toggleKey = GLFW.GLFW_KEY_UNKNOWN;
                                                saveBind();
                                                ctx.getSource().sendFeedback(Text.literal("Velocity: bind silindi"));
                                                return 1;
                                            }
                                            try {
                                                InputUtil.Key key = InputUtil.fromTranslationKey(
                                                        "key.keyboard." + name.toLowerCase());
                                                toggleKey = key.getCode();
                                                saveBind();
                                                ctx.getSource().sendFeedback(Text.literal(
                                                        "Velocity bind: " + key.getLocalizedText().getString()));
                                            } catch (IllegalArgumentException e) {
                                                ctx.getSource().sendFeedback(Text.literal(
                                                        "Velocity: gecersiz tus. Ornek: r, v, g, f6, space, left.shift"));
                                            }
                                            return 1;
                                        }))))));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            long window = client.getWindow().getHandle();
            if (binding) {
                captureBind(window);
                return;
            }
            boolean down = client.currentScreen == null && toggleKey != GLFW.GLFW_KEY_UNKNOWN
                    && InputUtil.isKeyPressed(window, toggleKey);
            if (down && !keyWasDown) toggle();
            keyWasDown = down;

            onUpdate();
        });
    }

    private static void toggle() {
        enabled = !enabled;
        if (enabled) grimTicks = 0;
        notifyPlayer("Velocity " + (enabled ? "ON" : "OFF"));
    }

    private static void captureBind(long window) {
        // 10 saniye icinde tus gelmezse iptal
        if (++bindTicks > 200) {
            binding = false;
            notifyPlayer("Velocity: bind iptal (sure doldu)");
            return;
        }
        int pressed = GLFW.GLFW_KEY_UNKNOWN;
        for (int key = GLFW.GLFW_KEY_SPACE; key <= GLFW.GLFW_KEY_LAST; key++) {
            if (InputUtil.isKeyPressed(window, key)) {
                pressed = key;
                break;
            }
        }
        // komuttaki Enter birakilana kadar bekle
        if (!bindArmed) {
            bindArmed = pressed == GLFW.GLFW_KEY_UNKNOWN && mc.currentScreen == null;
            return;
        }
        if (pressed == GLFW.GLFW_KEY_UNKNOWN) return;

        toggleKey = pressed == GLFW.GLFW_KEY_ESCAPE ? GLFW.GLFW_KEY_UNKNOWN : pressed;
        binding = false;
        keyWasDown = true;
        saveBind();
        notifyPlayer(toggleKey == GLFW.GLFW_KEY_UNKNOWN ? "Velocity: bind silindi"
                : "Velocity bind: " + InputUtil.fromKeyCode(toggleKey, 0).getLocalizedText().getString());
    }

    private static void loadBind() {
        try {
            if (Files.exists(BIND_FILE)) toggleKey = Integer.parseInt(Files.readString(BIND_FILE).trim());
        } catch (IOException | NumberFormatException e) {
            toggleKey = kDefaultKey;
        }
    }

    private static void saveBind() {
        try {
            Files.writeString(BIND_FILE, Integer.toString(toggleKey));
        } catch (IOException e) {
            notifyPlayer("Velocity: bind kaydedilemedi");
        }
    }

    private static void notifyPlayer(String msg) {
        if (mc.player != null) mc.player.sendMessage(Text.literal(msg), true);
    }

    private static boolean nullCheck() {
        return mc.player == null || mc.world == null;
    }

    private static boolean auraEnabled() {
        return false; // FILL: aura/triggerbot acik mi, onlyAura icin
    }

    private static void send(Packet<?> packet) {
        if (mc.getNetworkHandler() != null) mc.getNetworkHandler().sendPacket(packet);
    }

    private static void apply(double x, double y, double z) {
        mc.execute(() -> {
            if (mc.player != null) mc.player.setVelocity(x, y, z);
        });
    }

    /** @return true if the packet must be dropped */
    public static boolean onPacketReceive(Packet<?> p) {
        if (!enabled || nullCheck()) return false;
        ClientPlayerEntity player = mc.player;

        if ((player.isTouchingWater() || player.isSubmergedInWater() || player.isInLava()) && pauseInWater) return false;
        if (player.isOnFire() && fire && player.hurtTime > 0) return false;
        if (ccCooldown > 0) {
            ccCooldown--;
            return false;
        }

        boolean cancel = false;

        if (p instanceof EntityVelocityUpdateS2CPacket pac
                && pac.getEntityId() == player.getId() && (!onlyAura || auraEnabled())) {
            double vx = pac.getVelocityX();
            double vy = pac.getVelocityY();
            double vz = pac.getVelocityZ();
            switch (mode) {
                case Matrix -> {
                    cancel = true;
                    if (!flag) {
                        flag = true;
                    } else {
                        flag = false;
                        apply(vx * -0.1, vy, vz * -0.1);
                    }
                }
                case Cancel -> cancel = true;
                case Sunrise -> {
                    cancel = true;
                    send(new PlayerMoveC2SPacket.PositionAndOnGround(player.getX(), -999.0d, player.getZ(), true));
                }
                case Custom -> {
                    cancel = true;
                    apply(vx * horizontal / 100.0, vy * vertical / 100.0, vz * horizontal / 100.0);
                }
                case Redirect -> {
                    cancel = true;
                    double[] dir = forward(Math.abs(vx) + Math.abs(vz));
                    apply(dir[0], 0, dir[1]);
                }
                case OldGrim -> {
                    cancel = true;
                    grimTicks = 6;
                }
                case Jump -> {
                    cancel = true;
                    apply(vx * horizontal / 100.0, vy, vz * horizontal / 100.0);
                }
                case GrimNew -> {
                    cancel = true;
                    flag = true;
                }
            }
        }

        if (p instanceof ExplosionS2CPacket && explosions) {
            if (mode == Mode.Cancel || mode == Mode.GrimNew) {
                cancel = true;
                if (mode == Mode.GrimNew) flag = true;
            }
        }

        if (mode == Mode.OldGrim && p instanceof CommonPingS2CPacket && grimTicks > 0) {
            cancel = true;
            grimTicks--;
        }

        if (p instanceof PlayerPositionLookS2CPacket && (pauseOnFlag || mode == Mode.GrimNew)) {
            ccCooldown = 5;
        }

        return cancel;
    }

    public static void onUpdate() {
        if (!enabled || nullCheck()) return;
        ClientPlayerEntity player = mc.player;
        if ((player.isTouchingWater() || player.isSubmergedInWater()) && pauseInWater) return;

        switch (mode) {
            case Matrix -> {
                if (player.hurtTime > 0 && !player.isOnGround()) {
                    double yaw = player.getYaw() * 0.017453292f;
                    Vec3d v = player.getVelocity();
                    double speed = Math.sqrt(v.x * v.x + v.z * v.z);
                    player.setVelocity(-Math.sin(yaw) * speed, v.y, Math.cos(yaw) * speed);
                    player.setSprinting(player.age % 2 != 0);
                }
            }
            case Jump -> {
                if ((failJump || player.hurtTime > 6) && player.isOnGround()) {
                    if (failJump) failJump = false;
                    if (!doJump) skip = true;
                    if (Math.random() > failRate || !fail) {
                        doJump = true;
                        failJump = false;
                    } else if (Math.random() <= jumpRate) {
                        doJump = true;
                        failJump = true;
                    } else {
                        doJump = false;
                        failJump = false;
                    }
                    if (skip) {
                        skip = false;
                        return;
                    }
                    switch (jumpMode) {
                        case Motion -> player.setVelocity(player.getVelocity().getX(), motion, player.getVelocity().getZ());
                        case Jump -> player.jump();
                        case Both -> {
                            player.jump();
                            player.setVelocity(player.getVelocity().getX(), motion, player.getVelocity().getZ());
                        }
                    }
                }
            }
            case GrimNew -> {
                if (flag) {
                    if (ccCooldown <= 0) {
                        send(new PlayerMoveC2SPacket.Full(player.getX(), player.getY(), player.getZ(),
                                player.getYaw(), player.getPitch(), player.isOnGround()));
                        send(new PlayerActionC2SPacket(PlayerActionC2SPacket.Action.STOP_DESTROY_BLOCK,
                                BlockPos.ofFloored(player.getPos()), Direction.DOWN));
                    }
                    flag = false;
                }
            }
            default -> { }
        }

        if (grimTicks > 0) grimTicks--;
    }

    private static double[] forward(double d) {
        float f = mc.player.input.movementForward;
        float f2 = mc.player.input.movementSideways;
        float f3 = mc.player.getYaw();
        if (f != 0.0F) {
            if (f2 > 0.0F) {
                f3 += f > 0.0F ? -45 : 45;
            } else if (f2 < 0.0F) {
                f3 += f > 0.0F ? 45 : -45;
            }
            f2 = 0.0F;
            f = f > 0.0F ? 1.0F : -1.0F;
        }
        double d2 = Math.sin(Math.toRadians(f3 + 90.0F));
        double d3 = Math.cos(Math.toRadians(f3 + 90.0F));
        return new double[]{f * d * d3 + f2 * d * d2, f * d * d2 - f2 * d * d3};
    }
}
