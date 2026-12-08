package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.mob.Monster;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;

import java.util.Comparator;

public class AttackAuraClient implements ClientModInitializer {
    private boolean enabled = false;
    private int bindKey = -1; // -1 means no key bound
    private boolean keyWasPressed = false;

    @Override
    public void onInitializeClient() {
        // /irit komutu ve /irit bind <tus>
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
                            ctx.getSource().sendFeedback(Text.literal("Gecersiz tus! Ornek: /irit bind r"));
                        }
                        return 1;
                    }))
                )
            ));

        // Her tick calisir
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private int getKeyCode(String key) {
        switch (key) {
            case "r": return 82; // GLFW_KEY_R
            case "f": return 70; // GLFW_KEY_F
            case "v": return 86; // GLFW_KEY_V
            case "g": return 71; // GLFW_KEY_G
            case "x": return 88; // GLFW_KEY_X
            case "c": return 67; // GLFW_KEY_C
            default: return -1;
        }
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null || client.world == null || client.currentScreen != null) return;

        // Arka plan tus dinleyicisi (Ayarlarda gozukmez)
        if (bindKey != -1) {
            boolean isPressed = org.lwjgl.glfw.GLFW.glfwGetKey(client.getWindow().getHandle(), bindKey) == org.lwjgl.glfw.GLFW.GLFW_PRESS;
            if (isPressed && !keyWasPressed) {
                enabled = !enabled;
                p.sendMessage(Text.literal("AttackAura: " + (enabled ? "ACIK" : "KAPALI")), true);
            }
            keyWasPressed = isPressed;
        }

        if (!enabled) return;

        // Etraftaki en yakin hedefi bul (Oyuncular ve Canavarlar)
        LivingEntity target = client.world.getEntitiesByClass(LivingEntity.class, p.getBoundingBox().expand(4.5), entity -> 
            entity != p && entity.isAlive() && !(entity instanceof ArmorStandEntity) && (entity instanceof PlayerEntity || entity instanceof Monster)
        ).stream().min(Comparator.comparingDouble(p::squaredDistanceTo)).orElse(null);

        if (target != null) {
            // Hedefe bak
            double dx = target.getX() - p.getX();
            double dy = target.getY() + target.getEyeHeight(target.getPose()) - (p.getY() + p.getEyeHeight(p.getPose()));
            double dz = target.getZ() - p.getZ();
            double dist = Math.sqrt(dx * dx + dz * dz);
            
            float yaw = (float) (Math.toRadians(Math.atan2(dz, dx)) - Math.PI / 2);
            float pitch = (float) -Math.toRadians(Math.atan2(dy, dist));
            p.setYaw(yaw);
            p.setPitch(pitch);

            // Hedefe vur (Saldiri paketi gonder)
            if (p.getAttackCooldownProgress(0.5f) >= 1.0f) {
                client.interactionManager.attackEntity(p, target);
                p.swingHand(Hand.MAIN_HAND);
            }
        }
    }
                      }
