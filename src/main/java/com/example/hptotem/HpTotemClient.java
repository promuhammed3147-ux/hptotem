package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.screen.PlayerScreenHandler;
import net.minecraft.screen.slot.SlotActionType;

public class HpTotemClient implements ClientModInitializer {
    static final float THRESHOLD = 8.0f;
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

            if (hp <= THRESHOLD && savedSlot == -1
                    && !p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
                for (int i = 9; i <= 44; i++) {
                    if (handler.getSlot(i).getStack().isOf(Items.TOTEM_OF_UNDYING)) {
                        client.interactionManager.clickSlot(
                                handler.syncId, i, 40, SlotActionType.SWAP, p);
                        savedSlot = i;
                        break;
                    }
                }
            } else if (hp > THRESHOLD && savedSlot != -1) {
                client.interactionManager.clickSlot(
                        handler.syncId, savedSlot, 40, SlotActionType.SWAP, p);
                savedSlot = -1;
            }
        });
    }
}
