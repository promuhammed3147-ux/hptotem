package com.example.hptotem;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Vec3d;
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

public class TriggerBotClient implements ClientModInitializer {

    // ---- Ayarlar ----
    private static boolean enabled = false;
    private static int cps = 10;
    private static boolean useCooldown = false;
    private static boolean randomize = true;
    private static boolean criticalsOnly = false;

    // ---- Tuş ataması (Kontroller menüsünde görünmez) ----
    private static InputUtil.Key bindKey = null;
    private static boolean bindWasDown = false;

    // ---- Durum ----
    private static PlayerEntity lastTarget = null;
    private static long reactionUntil = 0L;
    private static long nextAttackAt = 0L;

    private static final Set<String> friends = Collections.synchronizedSet(new HashSet<>());
    private static final Random random = new Random();

    private static final Path FRIENDS_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("hptotem-friends.txt");
    private static final Path BIND_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("hptotem-bind.txt");

    @Override
    public void onInitializeClient() {
        loadFriends();
        loadBind();
        registerCommands();
        ClientTickEvents.END_CLIENT_TICK.register(TriggerBotClient::onTick);
    }

    // ---- Hedef bulma ----
    private static PlayerEntity findTarget(ClientWorld world, ClientPlayerEntity self, HitResult hit) {
        if (!(hit instanceof EntityHitResult ehr)) return null;
        Entity target = ehr.getEntity();
        if (!(target instanceof PlayerEntity victim)) return null;
        if (victim == self || !victim.isAlive() || victim.isSpectator()) return null;
        if (isFriend(victim.getGameProfile().getName())) return null;
        if (!self.canSee(victim)) return null;                      // duvar arkası
        if (webBlocked(world, self.getEyePos(), victim)) return null; // ağ içinde / ağın arkasında
        return victim;
    }

    /** Oyuncu örümcek ağının içindeyse ya da arada ağ varsa true döner. */
    private static boolean webBlocked(ClientWorld world, Vec3d eye, PlayerEntity p) {
        if (world.getBlockState(p.getBlockPos()).isOf(Blocks.COBWEB)) return true;
        Vec3d head = p.getEyePos();
        if (world.getBlockState(BlockPos.ofFloored(head)).isOf(Blocks.COBWEB)) return true;

        Vec3d diff = head.subtract(eye);
        double len = diff.length();
        int steps = (int) Math.ceil(len / 0.25);
        for (int i = 1; i < steps; i++) {
            Vec3d pt = eye.add(diff.multiply(i / (double) steps));
            if (world.getBlockState(BlockPos.ofFloored(pt)).isOf(Blocks.COBWEB)) return true;
        }
        return false;
    }

    // ---- Ana mantık ----
    private static void onTick(MinecraftClient client) {
        handleBind(client);

        if (!enabled) return;
        ClientPlayerEntity self = client.player;
        if (self == null || client.world == null || client.interactionManager == null) return;
        if (client.currentScreen != null) return;
        if (!self.isAlive() || self.isSpectator()) return;

        // Yemek yerken, kalkan tutarken, yay çekerken vb. vurma
        if (self.isUsingItem()) {
            lastTarget = null;
            return;
        }

        PlayerEntity victim = findTarget(client.world, self, client.crosshairTarget);
        if (victim == null) {
            lastTarget = null;
            return;
        }

        long now = System.currentTimeMillis();

        // Yeni bir hedef nişana girdiğinde insan gibi küçük bir tepki süresi bekle
        if (victim != lastTarget) {
            lastTarget = victim;
            reactionUntil = randomize ? now + 90 + random.nextInt(150) : 0L;
        }
        if (now < reactionUntil) return;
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
            long jitter = (long) (delay * 0.30 * (random.nextDouble() * 2 - 1));
            delay = Math.max(50L, delay + jitter);
            if (random.nextInt(100) < 6) {
                delay += 80 + random.nextInt(170);
            }
        }
        nextAttackAt = now + delay;
    }

    // ---- Tuşla aç/kapa (sessiz, ekrana yazı çıkmaz) ----
    private static void handleBind(MinecraftClient client) {
        if (bindKey == null || client.player == null) {
            bindWasDown = false;
            return;
        }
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
            lastTarget = null;
        }
        bindWasDown = down;
    }

    private static InputUtil.Key parseKey(String raw) {
        String s = raw.toLowerCase(Locale.ROOT).trim();
        try {
            if (s.startsWith("mouse")) {
                int n = Integer.parseInt(s.substring(5));
                if (n < 3) {
                    return null;
                }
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
                if (!s.isEmpty()) {
                    bindKey = InputUtil.fromTranslationKey(s);
                }
            }
        } catch (Exception e) {
            bindKey = null;
        }
    }

    private static void saveBind() {
        try {
            if (bindKey == null) {
                Files.deleteIfExists(BIND_FILE);
            } else {
                Files.writeString(BIND_FILE, bindKey.getTranslationKey());
            }
        } catch (IOException e) {
            // yoksay
        }
    }

    // ---- Arkadaş işlemleri ----
    private static boolean isFriend(String name) {
        return friends.contains(name.toLowerCase(Locale.ROOT));
    }

    private static void loadFriends() {
        try {
            if (Files.exists(FRIENDS_FILE)) {
                for (String line : Files.readAllLines(FRIENDS_FILE)) {
                    String n = line.trim().toLowerCase(Locale.ROOT);
                    if (!n.isEmpty()) {
                        friends.add(n);
                    }
                }
            }
        } catch (IOException e) {
            // yoksay
        }
    }

    private static void saveFriends() {
        try {
            List<String> copy;
            synchronized (friends) {
                copy = new ArrayList<>(friends);
            }
            Files.write(FRIENDS_FILE, copy);
        } catch (IOException e) {
            // yoksay
        }
    }

    // ---- Komutlar ----
    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(
                ClientCommandManager.literal("logi")
                    .executes(ctx -> {
                        enabled = !enabled;
                        nextAttackAt = 0L;
                        lastTarget = null;
                        reply(ctx.getSource(), "TriggerBot: " + onOff(enabled));
                        return 1;
                    })
                    .then(ClientCommandManager.literal("cps")
                        .then(ClientCommandManager.argument("deger", IntegerArgumentType.integer(1, 20))
                            .executes(ctx -> {
                                cps = IntegerArgumentType.getInteger(ctx, "deger");
                                reply(ctx.getSource(), "CPS: §e" + cps);
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("bind")
                        .executes(ctx -> {
                            reply(ctx.getSource(), "Atanmış tuş: §e"
                                    + (bindKey == null ? "yok"
                                    : bindKey.getLocalizedText().getString()));
                            return 1;
                        })
                        .then(ClientCommandManager.argument("tus", StringArgumentType.word())
                            .executes(ctx -> {
                                String raw = StringArgumentType.getString(ctx, "tus");
                                if (raw.equalsIgnoreCase("none") || raw.equalsIgnoreCase("yok")
                                        || raw.equalsIgnoreCase("clear")) {
                                    bindKey = null;
                                    bindWasDown = false;
                                    saveBind();
                                    reply(ctx.getSource(), "Tuş ataması §ckaldırıldı§f.");
                                    return 1;
                                }
                                InputUtil.Key key = parseKey(raw);
                                if (key == null) {
                                    reply(ctx.getSource(), "§cGeçersiz tuş: §e" + raw
                                            + " §7(örn: r, g, x, f6, space, left.alt, mouse4)");
                                    return 0;
                                }
                                bindKey = key;
                                bindWasDown = true;
                                saveBind();
                                reply(ctx.getSource(), "Tuş atandı: §e"
                                        + key.getLocalizedText().getString());
                                return 1;
                            })))
                    .then(ClientCommandManager.literal("cooldown")
                        .executes(ctx -> {
                            useCooldown = !useCooldown;
                            reply(ctx.getSource(), "Cooldown modu: " + onOff(useCooldown));
                            return 1;
                        }))
                    .then(ClientCommandManager.literal("random")
                        .executes(ctx -> {
                            randomize = !randomize;
                            reply(ctx.getSource(), "İnsan gibi vurma: " + onOff(randomize));
                            return 1;
                        }))
                    .then(ClientCommandManager.literal("crit")
                        .executes(ctx -> {
                            criticalsOnly = !criticalsOnly;
                            reply(ctx.getSource(), "Sadece crit: " + onOff(criticalsOnly));
                            return 1;
                        }))
                    .then(ClientCommandManager.literal("status")
                        .executes(ctx -> {
                            reply(ctx.getSource(), "TriggerBot: " + onOff(enabled)
                                    + " §7| CPS: §e" + cps
                                    + " §7| Tuş: §e" + (bindKey == null ? "yok"
                                    : bindKey.getLocalizedText().getString())
                                    + " §7| Cooldown: " + onOff(useCooldown)
                                    + " §7| İnsan gibi: " + onOff(randomize)
                                    + " §7| Crit: " + onOff(criticalsOnly)
                                    + " §7| Arkadaş: §e" + friends.size());
                            return 1;
                        }))
                    .then(ClientCommandManager.literal("friends")
                        .then(ClientCommandManager.literal("add")
                            .then(ClientCommandManager.argument("isim", StringArgumentType.word())
                                .executes(ctx -> {
                                    String name = StringArgumentType.getString(ctx, "isim");
                                    friends.add(name.toLowerCase(Locale.ROOT));
                                    saveFriends();
                                    reply(ctx.getSource(), "§a" + name + " §7arkadaş eklendi.");
                                    return 1;
                                })))
                        .then(ClientCommandManager.literal("remove")
                            .then(ClientCommandManager.argument("isim", StringArgumentType.word())
                                .executes(ctx -> {
                                    String name = StringArgumentType.getString(ctx, "isim");
                                    boolean removed = friends.remove(name.toLowerCase(Locale.ROOT));
                                    saveFriends();
                                    reply(ctx.getSource(), removed
                                            ? "§c" + name + " §7arkadaşlıktan çıkarıldı."
                                            : "§e" + name + " §7listede yok.");
                                    return 1;
                                })))
                        .then(ClientCommandManager.literal("list")
                            .executes(ctx -> {
                                reply(ctx.getSource(), "Arkadaşlar: §e"
                                        + (friends.isEmpty() ? "(boş)" : String.join(", ", friends)));
                                return 1;
                            })))
            );
        });
    }

    private static String onOff(boolean v) {
        return v ? "§aAÇIK" : "§cKAPALI";
    }

    private static void reply(FabricClientCommandSource src, String msg) {
        src.sendFeedback(Text.literal("§8[§bLogi§8] §f" + msg));
    }
}
