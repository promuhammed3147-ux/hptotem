package com.example.hptotem;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.decoration.ArmorStandEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.ItemTags;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.world.World;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

public class AutoSwordClient implements ClientModInitializer {
    private static final Item[] SWORDS = {
        Items.NETHERITE_SWORD, Items.DIAMOND_SWORD, Items.IRON_SWORD,
        Items.STONE_SWORD, Items.GOLDEN_SWORD, Items.WOODEN_SWORD
    };
    private static final Item[] AXES = {
        Items.NETHERITE_AXE, Items.DIAMOND_AXE, Items.IRON_AXE,
        Items.STONE_AXE, Items.GOLDEN_AXE, Items.WOODEN_AXE
    };
    private static final int HOLD_TICKS = 4; // Vurustan sonra eski esyaya donmesi icin gereken tick

    private boolean enabled = true;
    private boolean shield = true;
    private Path configPath;

    private int restoreSlot = -1;
    private int currentSlot = -1;
    private int holdTimer = 0;

    @Override
    public void onInitializeClient() {
        configPath = FabricLoader.getInstance().getConfigDir().resolve("autosword.properties");
        load();

        // Triggerbot veya normal sol tik farketmeksizin "VURUS" anini yakalayan event
        AttackEntityCallback.EVENT.register((player, world, hand, entity, hitResult) -> {
            if (world.isClient() && enabled && entity instanceof LivingEntity living && !(entity instanceof ArmorStandEntity)) {
                ClientPlayerEntity p = (ClientPlayerEntity) player;
                PlayerInventory inv = p.getInventory();

                if (!p.isUsingItem()) {
                    holdTimer = HOLD_TICKS;
                    boolean wantAxe = shield && living.isBlocking();
                    ItemStack held = inv.getStack(inv.selectedSlot);
                    boolean ok = wantAxe ? held.isIn(ItemTags.AXES) : held.isIn(ItemTags.SWORDS);

                    if (!ok) {
                        int slot = wantAxe ? findAxe(inv) : findSword(inv);
                        if (slot != -1 && slot != inv.selectedSlot) {
                            if (restoreSlot == -1) {
                                restoreSlot = inv.selectedSlot;
                            }
                            currentSlot = slot;
                            inv.selectedSlot = slot;
                        }
                    }
                }
            }
            return ActionResult.PASS;
        });

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("autosword")
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(Text.literal(
                        "AutoSword: " + onoff(enabled) + " | Kalkan->Balta: " + onoff(shield)));
                    return 1;
                })
                .then(ClientCommandManager.literal("toggle").executes(ctx -> {
                    enabled = !enabled;
                    save();
                    ctx.getSource().sendFeedback(Text.literal("AutoSword: " + onoff(enabled)));
                    return 1;
                }))
                .then(ClientCommandManager.literal("shield").executes(ctx -> {
                    shield = !shield;
                    save();
                    ctx.getSource().sendFeedback(Text.literal("Kalkan->Balta: " + onoff(shield)));
                    return 1;
                }))));
    }

    private String onoff(boolean b) {
        return b ? "acik" : "kapali";
    }

    private void tick(MinecraftClient client) {
        ClientPlayerEntity p = client.player;
        if (p == null || client.interactionManager == null) {
            reset();
            return;
        }
        PlayerInventory inv = p.getInventory();

        // Oyuncu elle baska slota gectiyse zorla geri dondurmeyi birak
        if (restoreSlot != -1 && inv.selectedSlot != currentSlot) {
            reset();
            return;
        }

        // Vurus yapildiysa sayaci dusur, bitince eski esyaya don
        if (restoreSlot != -1 && holdTimer > 0) {
            holdTimer--;
            if (holdTimer <= 0) {
                inv.selectedSlot = restoreSlot;
                reset();
            }
        }
    }

    private int findSword(PlayerInventory inv) {
        for (Item sword : SWORDS) {
            for (int i = 0; i < 9; i++) {
                if (inv.getStack(i).isOf(sword)) {
                    return i;
                }
            }
        }
        for (int i = 0; i < 9; i++) {
            if (inv.getStack(i).isIn(ItemTags.SWORDS)) {
                return i;
            }
        }
        return -1;
    }

    private int findAxe(PlayerInventory inv) {
        for (Item axe : AXES) {
            for (int i = 0; i < 9; i++) {
                if (inv.getStack(i).isOf(axe)) {
                    return i;
                }
            }
        }
        for (int i = 0; i < 9; i++) {
            if (inv.getStack(i).isIn(ItemTags.AXES)) {
                return i;
            }
        }
        return -1;
    }

    private void reset() {
        restoreSlot = -1;
        currentSlot = -1;
        holdTimer = 0;
    }

    private void load() {
        try {
            if (Files.exists(configPath)) {
                Properties pr = new Properties();
                try (InputStream in = Files.newInputStream(configPath)) {
                    pr.load(in);
                }
                enabled = Boolean.parseBoolean(pr.getProperty("enabled", "true"));
                shield = Boolean.parseBoolean(pr.getProperty("shield", "true"));
            }
        } catch (Exception ignored) {
        }
    }

    private void save() {
        try {
            Properties pr = new Properties();
            pr.setProperty("enabled", String.valueOf(enabled));
            pr.setProperty("shield", String.valueOf(shield));
            try (OutputStream out = Files.newOutputStream(configPath)) {
                pr.store(out, "AutoSword");
            }
        } catch (Exception ignored) {
        }
    }
}
