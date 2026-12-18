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
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.client.world.ClientWorld;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.entity.projectile.ProjectileUtil;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.EntityHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Box;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.glfw.GLFWMouseButtonCallback;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Random;

public class TriggerBotClient implements ClientModInitializer {

    // ---- Ayarlar ----
    private static boolean enabled = false;
    private static int cps = 12;
    private static boolean useCooldown = false;
    private static boolean randomize = true;
    private static boolean criticalsOnly = false;
    private static boolean simulateClicks = true; // true: gerçek fare tıklaması gibi (CPS sayaçları görür)

    // ---- Tuş ataması (Kontroller menüsünde görünmez) ----
    private static InputUtil.Key bindKey = null;
    private static boolean bindWasDown = false;

    // ---- Durum ----
    private static PlayerEntity lastTarget = null;
    private static long reactionUntil = 0L;
    private static long nextAttackAt = 0L;
    private static boolean clickHeld = false;
    private static PlayerEntity clickVictim = null;   // bu tick'te tıkladığımız hedef
    private static float clickBefore = 1.0f;          // tık anındaki saldırı cooldown ilerlemesi

    private static final Random random = new Random();

    private static final Path BIND_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("hptotem-bind.txt");

    @Override
    public void onInitializeClient() {
        loadBind();
        registerCommands();
        // Tık, tick'in başında basılır (oyun aynı tick'te işler), sonunda bırakılır ve doğrulanır
        ClientTickEvents.START_CLIENT_TICK.register(TriggerBotClient::onStartTick);
        ClientTickEvents.END_CLIENT_TICK.register(TriggerBotClient::onEndTick);
    }

    // ---- Fare tıklaması simülasyonu ----
    /**
     * Oyunun kendi fare callback'ini çağırarak sol tuşa basılmış/bırakılmış gibi yapar.
     * Böylece Mouse sınıfı, KeyBinding ve CPS sayaçları bunu gerçek tık olarak görür.
     */
    private static void setLeftMouse(MinecraftClient client, boolean press) {
        long window = client.getWindow().getHandle();
        GLFWMouseButtonCallback cb = GLFW.glfwSetMouseButtonCallback(window, null);
        GLFW.glfwSetMouseButtonCallback(window, cb); // callback'i hemen geri koy
        if (cb != null) {
            cb.invoke(window, GLFW.GLFW_MOUSE_BUTTON_LEFT,
                    press ? GLFW.GLFW_PRESS : GLFW.GLFW_RELEASE, 0);
        } else {
            // Yedek yol: tuşu doğrudan KeyBinding sistemine bildir
            InputUtil.Key key = InputUtil.fromTranslationKey(
                    client.options.attackKey.getBoundKeyTranslationKey());
            KeyBinding.setKeyPressed(key, press);
            if (press) {
                KeyBinding.onKeyPressed(key);
            }
        }
    }

    // ---- Hedef bulma ----
    private static EntityHitResult findTarget(MinecraftClient client, ClientWorld world,
                                              ClientPlayerEntity self) {
        HitResult vanilla = client.crosshairTarget;
        EntityHitResult found = null;

        if (vanilla instanceof EntityHitResult ehr) {
            found = ehr;
        } else if (vanilla instanceof BlockHitResult bhr
                && world.getBlockState(bhr.getBlockPos()).isOf(Blocks.COBWEB)) {
            // Oyunun nişanı ağ bloğuna kilitlenir; ağın arkasındaki oyuncuyu kendi ışınımızla buluruz
            found = rayThroughWeb(world, self);
        }
        if (found == null) return null;

        Entity target = found.getEntity();
        if (!(target instanceof PlayerEntity victim)) return null;
        if (victim == self || !victim.isAlive() || victim.isSpectator()) return null;
        if (LoCokClient.isFriend(victim.getGameProfile().getName())) return null;
        if (!self.canSee(victim)) return null;       // duvar arkası
        if (fullyInWeb(world, victim)) return null;  // tam ağın içinde
        return found;
    }

    /** Ağları (çarpışması yok) görmezden gelip nişan yönündeki ilk varlığı bulur. */
    private static EntityHitResult rayThroughWeb(ClientWorld world, ClientPlayerEntity self) {
        double reach = self.getEntityInteractionRange();
        Vec3d start = self.getCameraPosVec(1.0f);
        Vec3d dir = self.getRotationVec(1.0f);
        Vec3d end = start.add(dir.multiply(reach));
        Box box = self.getBoundingBox().stretch(dir.multiply(reach)).expand(1.0, 1.0, 1.0);

        EntityHitResult res = ProjectileUtil.raycast(self, start, end, box,
                en -> !en.isSpectator() && en.canHit(), reach * reach);
        if (res == null) return null;

        // Arada katı blok (duvar) varsa vurma. Ağın çarpışması olmadığı için engel sayılmaz.
        BlockHitResult wall = world.raycast(new RaycastContext(start, res.getPos(),
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, self));
        if (wall.getType() != HitResult.Type.MISS) return null;
        return res;
    }

    /** Oyuncunun hem ayağı hem kafası ağ bloğundaysa (tam ağın içinde) true döner. */
    private static boolean fullyInWeb(ClientWorld world, PlayerEntity p) {
        boolean feet = world.getBlockState(p.getBlockPos()).isOf(Blocks.COBWEB);
        boolean head = world.getBlockState(BlockPos.ofFloored(p.getEyePos())).isOf(Blocks.COBWEB);
        return feet && head;
    }

    /** Hedefin hitbox'ına göz hizasından menzil içinde mi? */
    private static boolean inReach(ClientPlayerEntity self, PlayerEntity victim) {
        Vec3d eye = self.getEyePos();
        Box b = victim.getBoundingBox();
        double x = MathHelper.clamp(eye.x, b.minX, b.maxX);
        double y = MathHelper.clamp(eye.y, b.minY, b.maxY);
        double z = MathHelper.clamp(eye.z, b.minZ, b.maxZ);
        double reach = self.getEntityInteractionRange() + 0.3;
        return eye.squaredDistanceTo(x, y, z) <= reach * reach;
    }

    // ---- Tick sonu: tıkı bırak ve vuruşu doğrula ----
    private static void onEndTick(MinecraftClient client) {
        if (clickHeld) {
            setLeftMouse(client, false);
            clickHeld = false;
        }

        if (clickVictim != null) {
            PlayerEntity victim = clickVictim;
            clickVictim = null;
            ClientPlayerEntity self = client.player;
            if (self != null && client.interactionManager != null && victim.isAlive()) {
                // Vuruş gerçekleştiyse cooldown sıfırlanır, yani ilerleme tık öncesinden küçük olur.
                // Küçük değilse oyun tıkı ıskalamıştır: vuruşu doğrudan yap.
                float after = self.getAttackCooldownProgress(0.0f);
                if (after >= clickBefore && inReach(self, victim)) {
                    client.interactionManager.attackEntity(self, victim);
                    self.swingHand(Hand.MAIN_HAND);
                }
            }
        }
    }

    // ---- Tick başı: ana mantık ----
    private static void onStartTick(MinecraftClient client) {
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

        EntityHitResult hit = findTarget(client, client.world, self);
        if (hit == null) {
            lastTarget = null;
            return;
        }
        PlayerEntity victim = (PlayerEntity) hit.getEntity();

        long now = System.currentTimeMillis();

        // Yeni hedefte çok kısa bir tepki süresi (25-70 ms)
        if (victim != lastTarget) {
            lastTarget = victim;
            reactionUntil = randomize ? now + 25 + random.nextInt(45) : 0L;
        }
        if (now < reactionUntil) return;
        if (now < nextAttackAt) return;

        if (useCooldown && self.getAttackCooldownProgress(0.5f) < 0.95f) return;

        if (criticalsOnly) {
            boolean canCrit = self.fallDistance > 0.0f && !self.isOnGround()
                    && !self.isClimbing() && !self.isTouchingWater();
            if (!canCrit) return;
        }

        if (simulateClicks) {
            clickBefore = self.getAttackCooldownProgress(0.0f);
            clickVictim = victim;
            // Oyunun tıkı tam bu hedefe uygulaması için nişan hedefini ayarla
            client.crosshairTarget = hit;
            setLeftMouse(client, true);
            clickHeld = true;
        } else {
            client.interactionManager.attackEntity(self, victim);
            self.swingHand(Hand.MAIN_HAND);
        }

        long delay = 1000L / Math.max(1, cps);
        if (randomize) {
            long jitter = (long) (delay * 0.20 * (random.nextDouble() * 2 - 1));
            delay = Math.max(50L, delay + jitter);
            if (random.nextInt(100) < 3) {
                delay += 40 + random.nextInt(60);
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
                    .then(ClientCommandManager.literal("sim")
                        .executes(ctx -> {
                            simulateClicks = !simulateClicks;
                            reply(ctx.getSource(), "Tıklama simülasyonu (CPS sayaçta görünür): "
                                    + onOff(simulateClicks));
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
                                    + " §7| Tık sim: " + onOff(simulateClicks)
                                    + " §7| Arkadaş: §e" + LoCokClient.count());
                            return 1;
                        }))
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
