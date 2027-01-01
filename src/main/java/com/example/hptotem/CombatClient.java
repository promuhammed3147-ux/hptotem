package com.example.hptotem;

import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.math.MathHelper;
import org.lwjgl.glfw.GLFW;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;
import java.util.Properties;
import java.util.Random;
import java.util.Set;

import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.argument;
import static net.fabricmc.fabric.api.client.command.v2.ClientCommandManager.literal;

public class CombatClient implements ClientModInitializer {
    private boolean aim, trigger, aimWasDown, triggerWasDown;
    private double fov = 60, aimRange = 4.0, speed = 4, triggerRange = 3.0;
    private int delay = 100;
    private long lastAttack;
    private final Random rnd = new Random();
    private final Set<String> friends = new LinkedHashSet<>();
    private final Path friendFile = FabricLoader.getInstance().getConfigDir().resolve("combat-friends.txt");
    private final Path bindFile = FabricLoader.getInstance().getConfigDir().resolve("combat-binds.properties");

    // Kontroller menüsünde görünmeyen tuşlar (doğrudan okunur)
    private InputUtil.Key aimKey, triggerKey;

    @Override
    public void onInitializeClient() {
        loadFriends();
        loadBinds();

        ClientCommandRegistrationCallback.EVENT.register((d, access) -> {
            d.register(literal("a1")
                .executes(c -> { aim = !aim; return 1; })
                .then(literal("fov").then(argument("v", DoubleArgumentType.doubleArg(1, 180))
                    .executes(c -> { fov = DoubleArgumentType.getDouble(c, "v"); return say(c.getSource(), "FOV: " + fov); })))
                .then(literal("mesafe").then(argument("v", DoubleArgumentType.doubleArg(1, 6))
                    .executes(c -> { aimRange = DoubleArgumentType.getDouble(c, "v"); return say(c.getSource(), "Aim mesafe: " + aimRange); })))
                .then(literal("hiz").then(argument("v", DoubleArgumentType.doubleArg(0.5, 30))
                    .executes(c -> { speed = DoubleArgumentType.getDouble(c, "v"); return say(c.getSource(), "Aim hız: " + speed); })))
                .then(literal("bind").then(argument("tus", StringArgumentType.word())
                    .executes(c -> bind(c.getSource(), true, StringArgumentType.getString(c, "tus"))))));

            d.register(literal("t1")
                .executes(c -> { trigger = !trigger; return 1; })
                .then(literal("delay").then(argument("ms", IntegerArgumentType.integer(0, 2000))
                    .executes(c -> { delay = IntegerArgumentType.getInteger(c, "ms"); return say(c.getSource(), "Delay: " + delay + " ms"); })))
                .then(literal("mesafe").then(argument("v", DoubleArgumentType.doubleArg(1, 3))
                    .executes(c -> { triggerRange = DoubleArgumentType.getDouble(c, "v"); return say(c.getSource(), "Trigger mesafe: " + triggerRange); })))
                .then(literal("bind").then(argument("tus", StringArgumentType.word())
                    .executes(c -> bind(c.getSource(), false, StringArgumentType.getString(c, "tus"))))));

            d.register(literal("f1")
                .then(literal("add").then(argument("isim", StringArgumentType.word())
                    .executes(c -> friend(c.getSource(), StringArgumentType.getString(c, "isim"), true))))
                .then(literal("remove").then(argument("isim", StringArgumentType.word())
                    .executes(c -> friend(c.getSource(), StringArgumentType.getString(c, "isim"), false))))
                .then(literal("list").executes(c -> say(c.getSource(), "Arkadaşlar: " + friends))));
        });

        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private int say(FabricClientCommandSource s, String msg) {
        s.sendFeedback(Text.literal(msg));
        return 1;
    }

    // ---- Arkadaş dosyası ----
    private void loadFriends() {
        try { loadFriendsUnsafe(); } catch (Exception ignored) { }
    }

    private void loadFriendsUnsafe() throws Exception {
        if (Files.exists(friendFile)) friends.addAll(Files.readAllLines(friendFile));
    }

    private boolean saveFriends() {
        try { Files.write(friendFile, friends); return true; } catch (Exception e) { return false; }
    }

    // ---- Tuş ataması (ayarlar menüsünde görünmez) ----
    private InputUtil.Key readKey(String s) {
        if (s == null || s.isEmpty()) return null;
        try { return InputUtil.fromTranslationKey(s); } catch (Exception e) { return null; }
    }

    private void loadBinds() {
        try { loadBindsUnsafe(); } catch (Exception ignored) { }
    }

    private void loadBindsUnsafe() throws Exception {
        if (!Files.exists(bindFile)) return;
        Properties p = new Properties();
        try (var r = Files.newBufferedReader(bindFile)) {
            p.load(r);
        }
        aimKey = readKey(p.getProperty("aim"));
        triggerKey = readKey(p.getProperty("trigger"));
    }

    private void saveBinds() {
        try { saveBindsUnsafe(); } catch (Exception ignored) { }
    }

    private void saveBindsUnsafe() throws Exception {
        Properties p = new Properties();
        if (aimKey != null) p.setProperty("aim", aimKey.getTranslationKey());
        if (triggerKey != null) p.setProperty("trigger", triggerKey.getTranslationKey());
        try (var w = Files.newBufferedWriter(bindFile)) {
            p.store(w, null);
        }
    }

    /** Tuş adını çevirir; geçersizse null döner. Örnekler: r, g, f6, space, mouse4 */
    private InputUtil.Key parseKey(String n) {
        try { return parseKeyUnsafe(n); } catch (Exception e) { return null; }
    }

    private InputUtil.Key parseKeyUnsafe(String n) throws Exception {
        if (n.startsWith("mouse")) {
            int b = Integer.parseInt(n.substring(5));
            if (b < 3) return null;
            return InputUtil.fromTranslationKey("key.mouse." + b);
        }
        return InputUtil.fromTranslationKey("key.keyboard." + n);
    }

    private int bind(FabricClientCommandSource s, boolean forAim, String name) {
        String n = name.toLowerCase();
        InputUtil.Key key = null;
        if (!(n.equals("none") || n.equals("yok"))) {
            key = parseKey(n);
            if (key == null) return say(s, "Geçersiz tuş: " + name);
        }
        if (forAim) {
            aimKey = key;
            aimWasDown = true;   // atama anında yanlışlıkla açılıp kapanmasın
        } else {
            triggerKey = key;
            triggerWasDown = true;
        }
        saveBinds();
        return say(s, key == null ? "Tuş ataması kaldırıldı" : "Tuş atandı: " + name);
    }

    private int friend(FabricClientCommandSource s, String name, boolean add) {
        String n = name.toLowerCase();
        if (add) friends.add(n); else friends.remove(n);
        if (!saveFriends()) return say(s, "Liste kaydedilemedi");
        return say(s, (add ? "Eklendi: " : "Silindi: ") + name);
    }

    private boolean down(MinecraftClient mc, InputUtil.Key key) {
        if (key == null) return false;
        long window = mc.getWindow().getHandle();
        if (key.getCategory() == InputUtil.Type.MOUSE) {
            return GLFW.glfwGetMouseButton(window, key.getCode()) == GLFW.GLFW_PRESS;
        }
        return key.getCode() != InputUtil.UNKNOWN_KEY.getCode()
            && InputUtil.isKeyPressed(window, key.getCode());
    }

    private boolean valid(MinecraftClient mc, PlayerEntity e) {
        return e != mc.player && e.isAlive() && !e.isInvisible() && !e.isSpectator()
            && !friends.contains(e.getGameProfile().getName().toLowerCase());
    }

    private void tick(MinecraftClient mc) {
        if (mc.player == null || mc.world == null || mc.interactionManager == null || mc.currentScreen != null) return;

        // Aynı tuş ikisine de atanabilsin diye tuşlar ayrı ayrı okunuyor
        boolean aimNow = down(mc, aimKey);
        boolean triggerNow = down(mc, triggerKey);
        if (aimNow && !aimWasDown) aim = !aim;
        if (triggerNow && !triggerWasDown) trigger = !trigger;
        aimWasDown = aimNow;
        triggerWasDown = triggerNow;

        if (aim) {
            PlayerEntity best = null;
            double bestAngle = fov / 2;
            float bestDiff = 0, bestPitch = 0;
            for (PlayerEntity e : mc.world.getPlayers()) {
                if (!valid(mc, e) || mc.player.distanceTo(e) > aimRange || !mc.player.canSee(e)) continue;
                double dx = e.getX() - mc.player.getX();
                double dz = e.getZ() - mc.player.getZ();
                double dy = e.getY() + e.getHeight() * 0.7 - mc.player.getEyeY();
                float yaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90f;
                float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.sqrt(dx * dx + dz * dz)));
                float diff = MathHelper.wrapDegrees(yaw - mc.player.getYaw());
                if (Math.abs(diff) <= bestAngle) {
                    best = e;
                    bestAngle = Math.abs(diff);
                    bestDiff = diff;
                    bestPitch = pitch - mc.player.getPitch();
                }
            }
            if (best != null) {
                // Yumusak donus: adim buyuklugu "hiz" ayariyla sinirli, hedefe yaklastikca
                // yavaslar ve her tick hafif degisken olur. Yaw ve pitch ayni oranda
                // ilerler, boylece nisan dogrusal bir yolla hedefe gider.
                float dist = mc.player.distanceTo(best);
                float distFactor = MathHelper.clamp(dist / 2.0f, 0.1f, 1.0f);
                float variation = 0.7f + rnd.nextFloat() * 0.3f;
                float maxStep = (float) speed * distFactor * variation;

                float mag = (float) Math.hypot(bestDiff, bestPitch);
                if (mag > 0.001f) {
                    float limitYaw = Math.abs(bestDiff / mag) * maxStep;
                    float limitPitch = Math.abs(bestPitch / mag) * maxStep;
                    mc.player.setYaw(mc.player.getYaw() + MathHelper.clamp(bestDiff, -limitYaw, limitYaw));
                    mc.player.setPitch(mc.player.getPitch() + MathHelper.clamp(bestPitch, -limitPitch, limitPitch));
                }
            }
        }

        if (trigger && mc.crosshairTarget instanceof EntityHitResult hit
                && hit.getEntity() instanceof PlayerEntity target
                && valid(mc, target)
                && mc.player.distanceTo(target) <= triggerRange
                && !mc.player.isUsingItem()
                && mc.player.getAttackCooldownProgress(0.5f) >= 0.9f
                && System.currentTimeMillis() - lastAttack >= delay) {
            mc.interactionManager.attackEntity(mc.player, target);
            mc.player.swingHand(Hand.MAIN_HAND);
            lastAttack = System.currentTimeMillis();
        }
    }
}
