package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.Vec3d;

public class NoSavClient implements ClientModInitializer {
    private boolean enabled = false;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("solal")
                .then(ClientCommandManager.literal("nosav").executes(ctx -> {
                    enabled = !enabled;
                    ctx.getSource().sendFeedback(Text.literal("NoSav Modu: " + (enabled ? "ACIK" : "KAPALI")));
                    return 1;
                }))
            ));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null) return;

        if (enabled) {
            // Hasar aldigimiz sure boyunca (hurtTime > 0) yatay savrulmayi surekli sifirla
            if (p.hurtTime > 0) {
                Vec3d vel = p.getVelocity();
                // X ve Z (yatay) hizini sifirla, Y (dusme) hizini koru
                p.setVelocity(0, vel.y, 0);
            }

            // Hasar aldigimiz ILK an (hurtTime 9 oldugunda) zipla
            if (p.hurtTime == 9) {
                if (p.isOnGround()) {
                    p.jump();
                }
            }
        }
    }
}
