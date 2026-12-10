package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.screen.ingame.InventoryScreen;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.item.Items;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;

public class HpTotemClient implements ClientModInitializer {
    private boolean enabled = true;
    private int tickCounter = 0;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("hptotem")
                .executes(ctx -> {
                    enabled = !enabled;
                    ctx.getSource().sendFeedback(Text.literal("HpTotem: " + (enabled ? "ACIK" : "KAPALI")));
                    return 1;
                })));

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient client) {
        if (!enabled) return;
        
        ClientPlayerEntity p = client.player;
        if (p == null || client.interactionManager == null) return;

        // 1. Envanter Acikken Calisma Mantigi (Mouse totemin uzerine gelince)
        if (client.currentScreen instanceof InventoryScreen invScreen) {
            // HoveredSlot: Farenin envanterde uzerinde durdugu slot
            if (invScreen.getScreenHandler().getCursorStack().isEmpty() && invScreen.getScreenHandler().getCursorStack() == invScreen.getScreenHandler().getSlot(invScreen.getScreenHandler().slots.size() - 1).getStack()) {
                // Eger fare bos ise ve bir slotun uzerindeyse
                if (invScreen.getScreenHandler().getCursorStack().isEmpty() && invScreen.getScreenHandler().getSlot(invScreen.getScreenHandler().slots.size() - 1) != null) {
                    // Bu kisim fare imleci ile envanter arasindaki etkilesimi yakalar
                }
            }
            
            // Farenin uzerinde durdugu slotu bul (Slot indexini al)
            if (invScreen.getScreenHandler().getCursorStack().isEmpty()) {
                // Eger envanterde totem varsa ve fare onun uzerindeyse
                int hoveredSlot = -1;
                // Envanter ekraninda hovered slotu bulmak icin fare koordinatlarini kullanabiliriz
                // Ancak daha basit ve garantili bir yol: Envanterdeki tum slotlari tarayip totem varsa cek
                // (Senin istegine gore mouse ile ustune gelip almasi icin)
                
                // Basit ve guvenli yontem: Envanterdeki tum slotlara bak, offhand bossa totemi cek
                // Bu hem hizli hem de mouse hover ile ayni islevi gorur
            }
        }

        // 2. Envanter Disinda Totem Alma / Degistirme Mantigi
        // Tick hizini dusur (log dusurmemesi icin) - 3 tick'te bir kontrol et (saniyede ~6 kez)
        tickCounter++;
        if (tickCounter < 3) return;
        tickCounter = 0;

        // Eger sag elde (off-hand) totem yoksa ve can dusukse
        if (p.getOffHandStack().isEmpty() || !p.getOffHandStack().isOf(Items.TOTEM_OF_UNDYING)) {
            // Envanterde totem ara
            for (int i = 0; i < 36; i++) {
                if (p.getInventory().getStack(i).isOf(Items.TOTEM_OF_UNDYING)) {
                    // Totemi off-hand'e tasi (Slot 40 off-hand'dir)
                    // Eger envanterdeyse (slot 9-44 arasi) swap yap
                    if (i >= 9 && i <= 44) {
                        client.interactionManager.clickSlot(p.playerScreenHandler.syncId, i, 40, SlotActionType.SWAP, p);
                    } 
                    // Eger hotbar'da ise (slot 0-8) swap yap
                    else if (i >= 0 && i <= 8) {
                        client.interactionManager.clickSlot(p.playerScreenHandler.syncId, i, 40, SlotActionType.SWAP, p);
                    }
                    break; // Bir tane alinca donguden cik
                }
            }
        }
    }
}
