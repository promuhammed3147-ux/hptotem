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
                    ctx.getSource().sendFeedback(Text.literal("Velocity (NoSav): " + (enabled ? "ACIK" : "KAPALI")));
                    return 1;
                }))
            ));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null) return;

        if (enabled) {
            // Hasara maruz kalma suresini beklemeden, surekli olarak yatay hizi sifirla
            // (Bu sayede sunucu ne zaman vurursa vursun, savrulma aninda kesilir)
            Vec3d vel = p.getVelocity();
            
            // Eger yatay bir hareket varsa (X veya Z ekseninde), bunlari sifirla. Y (dusme) hizini koru.
            if (vel.x != 0 || vel.z != 0) {
                p.setVelocity(0, vel.y, 0);
            }

            // Sadece hasar aldigimiz ilk anlarda (hurtTime 9 oldugunda) zipla
            // (Her vuruldugunda havaya ziplamasi icin)
            if (p.hurtTime == 9) {
                if (p.isOnGround()) {
                    p.jump();
                }
            }
        }
    }
}
