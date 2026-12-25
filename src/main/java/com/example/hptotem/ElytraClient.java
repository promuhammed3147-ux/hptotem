package com.example.hptotem;

import com.mojang.brigadier.CommandDispatcher;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.EquipmentSlot;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.item.ArmorItem;
import net.minecraft.item.ElytraItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.network.packet.c2s.play.ClientCommandC2SPacket;
import net.minecraft.screen.slot.SlotActionType;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;

public class ElytraClient implements ClientModInitializer {
    // ayarlar (komutlarla degisir)
    private static boolean enabled = false;     // /wanq
    private static boolean onGroundOpen = true; // /wanq yer   -> yerdeyken basinca ziplayip acar
    private static boolean autoEquip = false;   // /wanq equip -> envanterden elitra takar
    private static boolean boost = false;       // /wanq boost -> acinca havai fisek atar

    private static final int OPEN_DELAY_GROUND = 2; // yerden ziplayinca kac tick sonra acilsin
    private static final int PENDING_TIMEOUT = 15;  // bu kadar tick icinde acilamazsa vazgec

    private static boolean jumpWasDown;
    private static boolean pending;
    private static int pendingDelay, pendingAge;
    private static int swappedSlot = -1; // otomatik takilan elitranin eski slotu
    private static int landTicks;

    @Override
    public void onInitializeClient() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> registerCommands(dispatcher));
        ClientTickEvents.END_CLIENT_TICK.register(ElytraClient::tick);
    }

    private static void registerCommands(CommandDispatcher<FabricClientCommandSource> dispatcher) {
        var equipCmd = ClientCommandManager.literal("equip").executes(ctx -> {
            autoEquip = !autoEquip;
            ctx.getSource().sendFeedback(Text.literal("Elytra otomatik tak: " + onOff(autoEquip)));
            return 1;
        });
        var boostCmd = ClientCommandManager.literal("boost").executes(ctx -> {
            boost = !boost;
            ctx.getSource().sendFeedback(Text.literal("Elytra havai fisek: " + onOff(boost)));
            return 1;
        });
        var groundCmd = ClientCommandManager.literal("yer").executes(ctx -> {
            onGroundOpen = !onGroundOpen;
            ctx.getSource().sendFeedback(Text.literal("Elytra yerden acma: " + onOff(onGroundOpen)));
            return 1;
        });
        var statusCmd = ClientCommandManager.literal("durum").executes(ctx -> {
            ctx.getSource().sendFeedback(Text.literal("Elytra mod: " + onOff(enabled)
                    + " | yer: " + onOff(onGroundOpen)
                    + " | equip: " + onOff(autoEquip)
                    + " | boost: " + onOff(boost)));
            return 1;
        });

        dispatcher.register(ClientCommandManager.literal("wanq")
                .executes(ctx -> {
                    enabled = !enabled;
                    resetState();
                    ctx.getSource().sendFeedback(Text.literal("Elytra mod: " + onOff(enabled)));
                    return 1;
                })
                .then(equipCmd)
                .then(boostCmd)
                .then(groundCmd)
                .then(statusCmd));
    }

    private static String onOff(boolean b) {
        return b ? "ACIK" : "KAPALI";
    }

    private static void resetState() {
        pending = false;
        pendingDelay = 0;
        pendingAge = 0;
        landTicks = 0;
    }

    private static void tick(MinecraftClient mc) {
        ClientPlayerEntity p = mc.player;
        if (p == null || mc.world == null || mc.interactionManager == null) {
            resetState();
            swappedSlot = -1;
            jumpWasDown = false;
            return;
        }

        boolean jump = mc.currentScreen == null && mc.options.jumpKey.isPressed();
        boolean pressed = jump && !jumpWasDown;
        jumpWasDown = jump;

        if (!enabled) return;

        // yere inince eski zirhi geri tak
        handleLanding(mc, p);

        // sure azaldi uyarisi
        if (p.isFallFlying() && p.age % 40 == 0) {
            ItemStack chest = p.getEquippedStack(EquipmentSlot.CHEST);
            if (chest.isOf(Items.ELYTRA)) {
                int left = chest.getMaxDamage() - chest.getDamage();
                if (left <= 30) p.sendMessage(Text.literal("Elytra az kaldi: " + left), true);
            }
        }

        // space'e basildi -> bekleyen istek olustur
        if (pressed && !p.isFallFlying()) {
            boolean ground = p.isOnGround();
            if (!ground || onGroundOpen) {
                pending = true;
                pendingAge = 0;
                pendingDelay = ground ? OPEN_DELAY_GROUND : 0;
            }
        }

        if (!pending) return;

        // oyun kendisi actiysa (havadayken normal basis) bitir
        if (p.isFallFlying()) {
            pending = false;
            return;
        }
        if (++pendingAge > PENDING_TIMEOUT) {
            pending = false;
            return;
        }
        if (pendingDelay > 0) {
            pendingDelay--;
            return;
        }
        if (tryOpen(mc, p)) pending = false;
    }

    private static boolean tryOpen(MinecraftClient mc, ClientPlayerEntity p) {
        if (p.isOnGround() || p.isTouchingWater() || p.getAbilities().flying
                || p.hasStatusEffect(StatusEffects.LEVITATION)) return false;

        ItemStack chest = p.getEquippedStack(EquipmentSlot.CHEST);
        if (!chest.isOf(Items.ELYTRA) || !ElytraItem.isUsable(chest)) {
            if (autoEquip) equipElytra(mc, p); // takilirsa sonraki tick'te tekrar denenir
            return false;
        }

        if (p.checkFallFlying()) {
            p.networkHandler.sendPacket(new ClientCommandC2SPacket(p, ClientCommandC2SPacket.Mode.START_FALL_FLYING));
            if (boost) useFirework(mc, p);
            return true;
        }
        return false;
    }

    // ---- otomatik elitra takma / geri koyma ----

    private static void equipElytra(MinecraftClient mc, ClientPlayerEntity p) {
        if (swappedSlot != -1) return;
        if (!p.currentScreenHandler.getCursorStack().isEmpty()) return;
        for (int slot = 9; slot <= 44; slot++) { // ana envanter + hotbar
            ItemStack s = p.playerScreenHandler.getSlot(slot).getStack();
            if (s.isOf(Items.ELYTRA) && ElytraItem.isUsable(s)) {
                swapWithChestSlot(mc, p, slot);
                swappedSlot = slot;
                return;
            }
        }
    }

    private static void handleLanding(MinecraftClient mc, ClientPlayerEntity p) {
        if (swappedSlot == -1) return;
        if (p.isOnGround() && !p.isFallFlying()) {
            landTicks++;
            if (landTicks >= 5 && mc.currentScreen == null
                    && p.currentScreenHandler.getCursorStack().isEmpty()) {
                swapWithChestSlot(mc, p, swappedSlot);
                swappedSlot = -1;
                landTicks = 0;
            }
        } else {
            landTicks = 0;
        }
    }

    // zirh slotu (6) ile verilen slotu 3 tiklamayla degistirir
    private static void swapWithChestSlot(MinecraftClient mc, ClientPlayerEntity p, int slot) {
        int id = p.playerScreenHandler.syncId;
        mc.interactionManager.clickSlot(id, slot, 0, SlotActionType.PICKUP, p);
        mc.interactionManager.clickSlot(id, 6, 0, SlotActionType.PICKUP, p);
        mc.interactionManager.clickSlot(id, slot, 0, SlotActionType.PICKUP, p);
    }

    // ---- havai fisek ----

    private static void useFirework(MinecraftClient mc, ClientPlayerEntity p) {
        int slot = -1;
        for (int i = 0; i < 9; i++) {
            if (p.getInventory().getStack(i).isOf(Items.FIREWORK_ROCKET)) {
                slot = i;
                break;
            }
        }
        if (slot == -1) return;
        int prev = p.getInventory().selectedSlot;
        p.getInventory().selectedSlot = slot;
        mc.interactionManager.interactItem(p, Hand.MAIN_HAND);
        p.getInventory().selectedSlot = prev;
    }
}
