package com.example.hptotem;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.util.InputUtil;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import org.lwjgl.glfw.GLFW;

import java.io.*;
import java.util.*;

public class QComboClient implements ClientModInitializer {

    // ---- Ayarlar ----
    private static boolean enabled = false;
    private static int keyCode = GLFW.GLFW_KEY_R;
    private static int fireworkDelay = 4; // iki fisek arasi minimum tick
    private static final Set<String> friends = new HashSet<>();
    private static final double HIT_RANGE = 3.0;
    private static final double LOCK_RANGE = 50.0;
    private static final float TURN_SPEED = 30f;   // tick basina max derece
    private static final float TURN_EASE
