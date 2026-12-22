package com.example.hptotem;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.player.PlayerInventory;
import net.minecraft.item.ItemStack;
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

/**
 * Hit Optimizer: bir varliga tiklayinca kilica gecer, bekleme bari dolunca
 * sol tik simule edip vurur, sonra istersen eski slota doner.
 *
 * /kit2                 -> ac/kapat
 * /kit2 sword           -> sadece kilic (acik) / balta da olur (kapali)
 * /kit2 back            -> vurduktan sonra eski slota don (ac/kapat)
 * /kit2 delay <tick>    -> geri donmeden once bekleme (20 tick = 1 sn)
 */
public class HitOptimizerClient implements ClientModInitializer {
    private boolean enabled = false;
    private boolean requireSword = true;
    private boolean switchBack = true;
    private int switchDelay = 3;
    private Path configPath;

    private boolean pendingBack = false;
    private int originalSlot = -1;
    private int backTimer = 0;

    private boolean waiting = false;
    private int waited = 0;
    private Entity target;

    @Override
    public void onInitializeClient() {
        configPath = FabricLoader.getInstance().getConfigDir().resolve("kit2.properties");
        load();

        AttackEntityCallback.EVENT.register(this::onAttack);

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                tick(client);
            } catch (Throwable t) {
                reset();
            }
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("kit2")
                .executes(ctx -> {
                    enabled = !enabled;
                    reset();
                    save();
                    ctx.getSource().sendFeedback(Text.literal(
                        "Hit Optimizer: " + (enabled ? "ACIK" : "KAPALI")
                            + " | sadece kilic: " + (requireSword ? "evet" : "hayir")
                            + " | geri don: " + (switchBack ? "evet" : "hayir")
                            + " | gecikme: " + switchDelay + " tick"));
                    return 1;
                })
                .then(ClientCommandManager.literal("sword").executes(ctx -> {
                    requireSword = !requireSword;
                    save();
                    ctx.getSource().sendFeedback(Text.literal(
                        "Hit Optimizer sadece kilic: " + (requireSword ? "evet" : "hayir (balta da olur)")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("back").executes(ctx -> {
                    switchBack = !switchBack;
                    reset();
                    save();
                    ctx.getSource().sendFeedback(Text.literal(
                        "Hit Optimizer geri don: " + (switchBack ? "evet" : "hayir")));
                    return 1;
                }))
                .then(ClientCommandManager.literal("delay")
                    .executes(ctx -> {
                        ctx.getSource().sendFeedback(Text.literal(
                            "Hit Optimizer gecikme: " + switchDelay + " tick"));
                        return 1;
                    })
                    .then(ClientCommandManager.argument("ticks", IntegerArgumentType.integer(0, 40))
                        .executes(ctx -> {
                            switchDelay = IntegerArgumentType.getInteger(ctx, "ticks");
                            save();
                            ctx.getSource().sendFeedback(Text.literal(
                                "Hit Optimizer gecikme: " + switchDelay + " tick"));
                            return 1;
                        })))));
    }

    private ActionResult onAttack(PlayerEntity player, World world, Hand hand, Entity entity, EntityHitResult hit) {
        if (!enabled || !world.isClient() || hand != Hand.MAIN_HAND) {
            return ActionResult.PASS;
        }
        if (!(entity instanceof LivingEntity) || player.isUsingItem()) {
            return ActionResult.PASS;
        }
        if (waiting) {
            return ActionResult.FAIL; // kilic sarj olurken tiklamalari yut
        }
        if (isWeapon(player.getMainHandStack())) {
            return ActionResult.PASS;
        }

        PlayerInventory inv = player.getInventory();
        int best = findWeaponSlot(inv);
        if (best == -1) {
            return ActionResult.PASS;
        }

        if (!pendingBack) {
            originalSlot = inv.selectedSlot;
        }
        inv.selectedSlot = best;
        target = entity;
        waiting = true;
        waited = 0;
        pendingBack = true;
        return ActionResult.FAIL; // eski esyayla vurmayi iptal et
    }

    private void tick(MinecraftClient client) {
        if (client.player == null || !pendingBack) {
            reset();
            return;
        }

        if (waiting) {
            waited++;
            boolean onTarget = client.currentScreen == null
                && client.crosshairTarget instanceof EntityHitResult h
                && h.getEntity() == target;

            if (!onTarget || waited > 30) { // hedef kacti, vazgec
                waiting = false;
                backTimer = 0;
            } else if (waited >= 2 && client.player.getAttackCooldownProgress(0.5f) >= 0.9f) {
                waiting = false;
                backTimer = Math.max(1, switchDelay);
                // sol tik simulasyonu
                KeyBinding.onKeyPressed(InputUtil.fromTranslationKey(
                    client.options.attackKey.getBoundKeyTranslationKey()));
            }
            return;
        }

        if (backTimer > 0) {
            backTimer--;
            return;
        }
        if (switchBack && originalSlot >= 0 && originalSlot <= 8) {
            client.player.getInventory().selectedSlot = originalSlot;
        }
        reset();
    }

    private void reset() {
        pendingBack = false;
        waiting = false;
        originalSlot = -1;
        target = null;
    }

    private boolean isWeapon(ItemStack stack) {
        if (stack.isEmpty()) {
            return false;
        }
        if (stack.isIn(ItemTags.SWORDS)) {
            return true;
        }
        return !requireSword && stack.isIn(ItemTags.AXES);
    }

    // Hotbar'daki en dayanikli kilici bul, yoksa ve izin varsa baltayi
    private int findWeaponSlot(PlayerInventory inv) {
        int best = -1;
        int bestDurability = -1;
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getStack(i);
            if (!st.isEmpty() && st.isIn(ItemTags.SWORDS) && st.getMaxDamage() > bestDurability) {
                best = i;
                bestDurability = st.getMaxDamage();
            }
        }
        if (best != -1 || requireSword) {
            return best;
        }
        for (int i = 0; i < 9; i++) {
            ItemStack st = inv.getStack(i);
            if (!st.isEmpty() && st.isIn(ItemTags.AXES) && st.getMaxDamage() > bestDurability) {
                best = i;
                bestDurability = st.getMaxDamage();
            }
        }
        return best;
    }

    private void load() {
        try {
            if (Files.exists(configPath)) {
                Properties pr = new Properties();
                try (InputStream in = Files.newInputStream(configPath)) {
                    pr.load(in);
                }
                enabled = Boolean.parseBoolean(pr.getProperty("enabled", "false"));
                requireSword = Boolean.parseBoolean(pr.getProperty("sword", "true"));
                switchBack = Boolean.parseBoolean(pr.getProperty("back", "true"));
                switchDelay = Integer.parseInt(pr.getProperty("delay", "3"));
            }
        } catch (Exception ignored) {
        }
    }

    private void save() {
        try {
            Properties pr = new Properties();
            pr.setProperty("enabled", String.valueOf(enabled));
            pr.setProperty("sword", String.valueOf(requireSword));
            pr.setProperty("back", String.valueOf(switchBack));
            pr.setProperty("delay", String.valueOf(switchDelay));
            try (OutputStream out = Files.newOutputStream(configPath)) {
                pr.store(out, "Hit Optimizer");
            }
        } catch (Exception ignored) {
        }
    }
}
