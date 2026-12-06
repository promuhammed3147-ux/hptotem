package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;

public class HpTotemClient implements ClientModInitializer {
    static final float THRESHOLD = 18.0f;

    private int savedSlot = -1;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            ClientPlayerEntity p = client.player;
            if (p == null || client.interactionManager == null) {
                savedSlot = -1;
                return;
            }
            PlayerScreenHandler handler = p.playerScreenHandler;
            float hp = p.getHealth();

            if (hp < THRESHOLD) {
                if (!p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
                    int found = -1;
                    for (int i = 9; i <= 44; i++) {
                        if (handler.getSlot(i).getStack().isOf(Items.TOTEM_OF_UNDYING)) {
                            found = i;
                            break;
                        }
                    }
                    if (found != -1) {
                        client.interactionManager.clickSlot(
                                handler.syncId, found, 40, SlotActionType.SWAP, p);
                        if (savedSlot == -1) {
                            savedSlot = found;
                        }
                    } else if (savedSlot != -1) {
                        // Totem kalmadi: eski esyayi geri al
                        client.interactionManager.clickSlot(
                                handler.syncId, savedSlot, 40, SlotActionType.SWAP, p);
                        savedSlot = -1;
                    }
                }
            } else if (savedSlot != -1) {
                client.interactionManager.clickSlot(
                        handler.syncId, savedSlot, 40, SlotActionType.SWAP, p);
                savedSlot = -1;
            }
        });
    }
}
