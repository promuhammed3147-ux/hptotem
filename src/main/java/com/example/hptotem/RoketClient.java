package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;

public class RocketClient implements ClientModInitializer {
    private boolean enabled = false;

    @Override
    public void onInitializeClient() {
        // /solal komutu ile acilip kapanir
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("solal")
                .executes(ctx -> {
                    enabled = !enabled;
                    ctx.getSource().sendFeedback(Text.literal("Fisek Modu: " + (enabled ? "ACIK" : "KAPALI")));
                    return 1;
                })));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        if (!enabled) return;

        ClientPlayerEntity p = client.player;
        if (p == null || client.interactionManager == null || client.currentScreen != null) {
            return;
        }

        // Elinde fisek var mi kontrol et
        if (!p.getMainHandStack().isOf(Items.FIREWORK_ROCKET) && !p.getOffHandStack().isOf(Items.FIREWORK_ROCKET)) {
            return;
        }

        // Sadece oyuncu sag tiki basili tutuyorsa fisek at (spam olmasin diye tick kontrolu)
        if (!client.options.useKey.isPressed()) return;
        if (p.age % 2 != 0) return; // Her 2 tick'te bir fisek atar (saniyede 10 fisek)

        // O anki bakis acisini kaydet
        float oldPitch = p.getPitch();

        // Bakisi anlik olarak yukari (havaya) cevir
        p.setPitch(-90.0f);

        // Fisegi kullan (hangi elde varsa)
        Hand hand = p.getMainHandStack().isOf(Items.FIREWORK_ROCKET) ? Hand.MAIN_HAND : Hand.OFF_HAND;
        client.interactionManager.interactItem(p, hand);

        // Bakisi eski haline getir
        p.setPitch(oldPitch);
        
        // El sallama animasyonunu tetikle
        p.swingHand(hand);
    }
}
