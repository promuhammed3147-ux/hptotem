package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

public class NoSavClient implements ClientModInitializer {
    private boolean enabled = false;
    private KeyBinding nosavKey;

    @Override
    public void onInitializeClient() {
        // Varsayilan tus: R (istedigin zaman komutla degistirebilirsin)
        nosavKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
            "key.hptotem.nosav",
            InputUtil.Type.KEYSYM,
            GLFW.GLFW_KEY_R,
            "category.hptotem"
        ));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("solal")
                .then(ClientCommandManager.literal("nosav").executes(ctx -> {
                    enabled = !enabled;
                    ctx.getSource().sendFeedback(Text.literal("NoSav Modu: " + (enabled ? "ACIK" : "KAPALI")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("bind")
                    .then(ClientCommandManager.argument("key", com.mojang.brigadier.arguments.StringArgumentType.word()).executes(ctx -> {
                        String keyName = com.mojang.brigadier.arguments.StringArgumentType.getString(ctx, "key").toUpperCase();
                        try {
                            InputUtil.Key key = InputUtil.fromTranslationKey("key.keyboard." + keyName.toLowerCase());
                            nosavKey.setBoundKey(key);
                            MinecraftClient.getInstance().options.write();
                            ctx.getSource().sendFeedback(Text.literal("NoSav tusu '" + keyName + "' olarak ayarlandi."));
                        } catch (Exception e) {
                            ctx.getSource().sendFeedback(Text.literal("Gecersiz tus! Ornek: /solal bind r"));
                        }
                        return 1;
                    }))
                )
            ));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null) return;

        // Tus kontrolu
        if (nosavKey.wasPressed()) {
            enabled = !enabled;
            p.sendMessage(Text.literal("NoSav Modu: " + (enabled ? "ACIK" : "KAPALI")), true);
        }

        if (enabled) {
            // Savrulmayi engelle (Hizi aninda sifirla)
            if (p.hurtTime > 0) {
                Vec3d vel = p.getVelocity();
                p.setVelocity(0, vel.y, 0); // Sadece dusme hizini (Y) koru, yatay savrulmayi sifirla
            }

            // Her vuruldugunda (canı azaldiginda/hasar aldiginda) yukari zipla
            if (p.hurtTime == 9) { // Hasar alindigi ilk an
                if (p.isOnGround()) {
                    p.jump();
                }
            }
        }
    }
}
