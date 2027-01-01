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
        try {
            if (Files.exists(friendFile)) friends.addAll(Files.readAllLines(friendFile));
        } catch (Exception ignored) {}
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

    // ---- Tuş ataması (ayarlar menüsünde görünmez) ----
    private InputUtil.Key readKey(String s) {
        if (s == null || s.isEmpty()) return null;
        try {
            return InputUtil.fromTran
