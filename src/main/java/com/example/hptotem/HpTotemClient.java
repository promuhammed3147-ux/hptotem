package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;

public class HpTotemClient implements ClientModInitializer {
    private int tickCounter = 0;
    private int originalOffhandSlot = -1; 
    private boolean isTotemEquippedByMod = false;

    @Override
    public void onInitializeClient() {
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null || client.interactionManager == null) return;

        // 1. Envanter Açıkken Çalışma Mantığı
        if (client.currentScreen instanceof InventoryScreen invScreen) {
            // Eğer envanterde totem varsa ve fareyle üzerine gelip tıklarsan zaten çalışır.
            // Ancak senin istediğin "fare üzerine gelince otomatik tak" işlemi için
            // envanterdeki totemleri tarayıp hızlıca off-hand'e atıyoruz.
            if (p.getHealth() < 20.0f && !p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
                for (int i = 0; i < 36; i++) {
                    if (p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                        // Totemi off-hand slotuna (slot 40) taşı
                        if (i < 9) {
                            client.interactionManager.clickSlot(p.playerScreenHandler.syncId, i + 36, 40, SlotActionType.SWAP, p);
                        } else {
                            client.interactionManager.clickSlot(p.playerScreenHandler.syncId, i, 40, SlotActionType.SWAP, p);
                        }
                        break;
                    }
                }
            }
            return;
        }

        // 2. Oyun İçi Çalışma Mantığı (Hız Sınırlandırıldı)
        // Her tick çalışmasını engellemek için sayaç (Anti-Ban)
        tickCounter++;
        if (tickCounter < 4) return; 
        tickCounter = 0;

        // Can azaldığında totem takma
        if (p.getHealth() <= 10.0f && !p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            // Eski off-hand eşyasını hatırla
            if (!isTotemEquippedByMod) {
                originalOffhandSlot = findTotemSlot(p);
            }

            for (int i = 0; i < 36; i++) {
                if (p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                    if (i < 9) {
                        client.interactionManager.clickSlot(p.playerScreenHandler.syncId, i + 36, 40, SlotActionType.SWAP, p);
                    } else {
                        client.interactionManager.clickSlot(p.playerScreenHandler.syncId, i, 40, SlotActionType.SWAP, p);
                    }
                    isTotemEquippedByMod = true;
                    break;
                }
            }
        } 
        // Can toplandığında eski eşyayı geri koyma
        else if (p.getHealth() > 15.0f && isTotemEquippedByMod && p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            if (originalOffhandSlot != -1) {
                client.interactionManager.clickSlot(p.playerScreenHandler.syncId, originalOffhandSlot, 40, SlotActionType.SWAP, p);
                isTotemEquippedByMod = false;
                originalOffhandSlot = -1;
            }
        }
    }

    private int findTotemSlot(ClientPlayerEntity p) {
        for (int i = 0; i < 36; i++) {
            if (p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                return i;
            }
        }
        return -1;
    }
}
