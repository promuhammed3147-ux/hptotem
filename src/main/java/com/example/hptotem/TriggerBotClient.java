package com.example.hptotem;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.Set;

public class TriggerBot {

    // ---- Ayarlar ----
    private static boolean enabled = false;
    private static int cps = 10;                  // 1-20
    private static boolean useCooldown = false;   // true: silah cooldown'u dolunca vurur
    private static boolean randomize = true;      // cps'e rastgele sapma ekler
    private static boolean criticalsOnly = false; // true: sadece düşerken (crit) vurur

    // ---- Tuş ataması (Kontroller menüsünde görünmez, GLFW ile doğrudan okunur) ----
    private static InputUtil.Key bindKey = null;
    private static boolean bindWasDown = false;

    private static final Set<String> friends = Collections.synchronizedSet(new HashSet<>());
    private static final Random random = new Random();
    private static long nextAttackAt = 0L;

    private static final Path FRIENDS_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("hptotem-friends.txt");
    private static final Path BIND_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("hptotem-bind.txt");

    public static void init() {
        loadFriends();
        loadBind();
        registerCommands();
        ClientTickEvents.END_CLIENT_TICK.register(TriggerBot::onTick);
    }

    // ---- Ana mantık ----
    private static void onTick(MinecraftClient client) {
        handleBind(client);

        if (!enabled) return;
        ClientPlayerEntity self = client.player;
        if (self == null || client.world == null || client.interactionManager == null) return;
        if (client.currentScreen != null) return; // envanter/sohbet açıkken vurma
        if (!self.isAlive() || self.isSpectator()) return;

        // Vanilla crosshairTarget blokların arkasındaki varlıkları zaten döndürmez
        // (duvar arkası vurmaz). Aşağıda ek olarak canSee kontrolü de var.
        HitResult hit = client.crosshairTarget;
        if (!(hit instanceof EntityHitResult ehr)) return;

        Entity target = ehr.getEntity();
        if (!(target instanceof PlayerEntity victim)) return; // sadece oyuncular
        if (victim == self || !victim.isAlive() || victim.isSpectator()) return;
        if (isFriend(victim.getGameProfile().getName())) return;
        if (!self.canSee(victim)) return; // duvar arkası kontrolü

        long now = System.currentTimeMillis();
        if (now < nextAttackAt) return;

        if (useCooldown && self.getAttackCooldownProgress(0.5f) < 0.95f) return;

        if (criticalsOnly) {
            boolean canCrit = self.fallDistance > 0.0f && !self.isOnGround()
                    && !self.isClimbing() && !self.isTouchingWater();
            if (!canCrit) return;
        }

        client.interactionManager.attackEntity(self, victim);
        self.swingHand(Hand.MAIN_HAND);

        long delay = 1000L / Math.max(1, cps);
        if (randomize) {
            // %25'e kadar rastgele sapma
            long jitter = (long) (delay * 0.25 * (random.nextDouble() * 2 - 1));
            delay = Math.max(50L, delay + jitter);
        }
        nextAttackAt = now + delay;
    }

    // ---- Tuşla aç/kapa ----
    private static void handleBind(MinecraftClient client) {
        if (bindKey == null || client.player == null) {
            bindWasDown = false;
            return;
        }
        // Chat/envanter vb. açıkken tuş algılanmasın
        if (client.currentScreen != null) {
            bindWasDown = false;
            return;
        }
        long window = client.getWindow().getHandle();
        boolean down;
        if (bindKey.getCategory() == InputUtil.Type.MOUSE) {
            down = GLFW.glfwGetMouseButton(window, bindKey.getCode()) == GLFW.GLFW_PRESS;
        } else {
            down = InputUtil.isKeyPressed(window, bindKey.getCode());
        }
        if (down && !bindWasDown) {
            enabled = !enabled;
            nextAttackAt = 0L;
            client.player.sendMessage(
                    Text.literal("§8[§bLogi§8] §fTriggerBot: " + onOff(enabled)), true);
        }
        bindWasDown = down;
    }

    /**
     * Girilen ismi tuşa çevirir.
     * Örnekler: r, f, g, x, f6, space, left.shift, right.alt, mouse4, mouse5
     */
    private static InputUtil.Key parseKey(String raw) {
        String s = raw.toLowerCase(Locale.ROOT).trim();
        try {
            if (s.startsWith("mouse")) {
                int n = Integer.parseInt(s.substring(5));
                // Sol/sağ tık atanmasın, yoksa oyun kullanılamaz
                if (n < 3) return null;
                return InputUtil.fromTranslationKey("key.mouse." + n);
            }
            return InputUtil.fromTranslationKey("key.keyboard." + s);
        } catch (Exception e) {
            return null;
        }
    }

    private static void loadBind() {
        try {
            if (Files.exists(BIND_FILE)) {
                String s = Files.readString(BIND_FILE).trim();
                if (!s.isEmpty()) bindKey = InputUtil.fromTranslationKey(s);
            }
        } catch (Exception ignored) {
        }
    }

    private static void saveBind() {
        try {
            if (bindKey == null) {
                Files.deleteIfExists(BIND_FILE);
            } else {
                Files.writeString(BIND_FIL
