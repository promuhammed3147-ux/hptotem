package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;

import java.util.Comparator;

public class AttackAuraClient implements ClientModInitializer {
    private boolean enabled = false;
    private int bindKey = -1; // Atanmis tus kodu
    private boolean keyWasPressed = false;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("irit")
                .executes(ctx -> {
                    enabled = !enabled;
                    ctx.getSource().sendFeedback(Text.literal("AttackAura: " + (enabled ? "ACIK" : "KAPALI")));
                    return 1;
                })
                .then(ClientCommandManager.literal("bind")
                    .then(ClientCommandManager.argument("key", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(ctx -> {
                        String keyName = com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "key").toLowerCase();
                        bindKey = getKeyCode(keyName);
                        if (bindKey != -1) {
                            ctx.getSource().sendFeedback(Text.literal("AttackAura tusu '" + keyName.toUpperCase() + "' olarak ayarlandi (Ayarlarda gozukmez)."));
                        } else {
                            ctx.getSource().sendFeedback(Text.literal("Gecersiz tus! Gecerli tuslar: r, f, v, g, x, c, z, q, e"));
                        }
                        return 1;
                    }))
                )
            ));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private int getKeyCode(String key) {
        switch (key) {
            case "r": return 82;
            case "f": return 70;
            case "v": return 86;
            case "g": return 71;
            case "x": return 88;
            case "c": return 67;
            case "z": return 90;
            case "q": return 81;
            case "e": return 69;
            default: return -1;
        }
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null || client.world == null || client.currentScreen != null) return;

        // Arka plan tus dinleyicisi (Ayarlarda gozukmez, dogrudan donanim dinler)
        if (bindKey != -1) {
            boolean isPressed = org.lwjgl.glfw.GLFW.glfwGetKey(client.getWindow().getHandle(), bindKey) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
            if (isPressed && !keyWasPressed) {
                enabled = !enabled;
                p.sendMessage(Text.literal("AttackAura: " + (enabled ? "ACIK" : "KAPALI")), true);
            }
            keyWasPressed = isPressed;
        }

        if (!enabled) return;

        // Sadece 3.0 blok menzildeki oyunculari bul
        Entity target = client.world.getEntitiesByClass(PlayerEntity.class, p.getBoundingBox().expand(3.0), entity -> 
            entity != p && entity.isAlive() && !(entity instanceof ArmorStandEntity) && !((PlayerEntity) entity).isSpectator() && !((PlayerEntity) entity).isCreative()
        ).stream().min(Comparator.comparingDouble(p::squaredDistanceTo)).orElse(null);

        if (target != null) {
            // Hedefe bak
            double dx = target.getX() - p.getX();
            double dy = (target.getY() + target.getStandingEyeHeight()) - (p.getY() + p.getStandingEyeHeight());
            double dz = target.getZ() - p.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            
            float yaw = (float) (Math.toRadians(Math.atan2(dz, dx)) - Math.PI / 2);
            float pitch = (float) -Math.toRadians(Math.atan2(dy, dist));
            p.setYaw(yaw);
            p.setPitch(pitch);

            // Duvar arkasindan vurmayi engelle (Raycast)
            Vec3d eyePos = p.getEyePos();
            Vec3d targetPos = target.getEyePos();
            HitResult hitResult = client.world.raycast(new RaycastContext(eyePos, targetPos, RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, p));
            
            // Eger raycast hedefe ulastiysa (duvar yoksa) vur
            if (hitResult.getType() == HitResult.Type.MISS || hitResult.getPos().distanceTo(targetPos) < 0.5) {
                // Vurus hizi (cooldown) hazirsa vur
                if (p.getAttackCooldownProgress(0.5f) >= 0.95f) {
                    client.interactionManager.attackEntity(p, target);
                    p.swingHand(Hand.MAIN_HAND);
                }
            }
        }
    }
}
