package com.example.hptotem;

import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.suggestion.Suggestions;
import com.mojang.brigadier.suggestion.SuggestionsBuilder;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.PlayerListEntry;
import net.minecraft.text.Text;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CompletableFuture;

/**
 * Triggerbot ve AimAssist için ORTAK arkadaş listesi.
 * /locok friends add isim   -> ikisinde de vurmaz / bakmaz
 * /locok remove isim        -> ikisinden de çıkarır
 */
public class LoCokClient implements ClientModInitializer {

    private static final Set<String> friends = Collections.synchronizedSet(new HashSet<>());

    private static final Path FRIENDS_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("hptotem-friends.txt");
    private static final Path OLD_AIM_FILE =
            FabricLoader.getInstance().getConfigDir().resolve("hptotem-aim-friends.txt");

    @Override
    public void onInitializeClient() {
        loadFriends();
        registerCommands();
    }

    // ---- Diğer modüllerin kullandığı fonksiyonlar ----
    public static boolean isFriend(String name) {
        return friends.contains(name.toLowerCase(Locale.ROOT));
    }

    public static int count() {
        return friends.size();
    }

    // ---- Dosya işlemleri ----
    private static void readInto(Path file) throws IOException {
        if (Files.exists(file)) {
            for (String line : Files.readAllLines(file)) {
                String n = line.trim().toLowerCase(Locale.ROOT);
                if (!n.isEmpty()) {
                    friends.add(n);
                }
            }
        }
    }

    private static void loadFriends() {
        try {
            readInto(FRIENDS_FILE);
            if (Files.exists(OLD_AIM_FILE)) {
                // Eski aim assist listesini ortak listeye kat, sonra sil
                readInto(OLD_AIM_FILE);
                saveFriends();
                Files.deleteIfExists(OLD_AIM_FILE);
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

    // ---- Komut işleyicileri ----
    private static int add(CommandContext<FabricClientCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "isim");
        friends.add(name.toLowerCase(Locale.ROOT));
        saveFriends();
        reply(ctx.getSource(), "§a" + name + " §7arkadaş eklendi §8(ikisinde de geçerli)§7.");
        return 1;
    }

    private static int remove(CommandContext<FabricClientCommandSource> ctx) {
        String name = StringArgumentType.getString(ctx, "isim");
        boolean removed = friends.remove(name.toLowerCase(Locale.ROOT));
        saveFriends();
        reply(ctx.getSource(), removed
                ? "§c" + name + " §7arkadaşlıktan çıkarıldı §8(ikisinden de)§7."
                : "§e" + name + " §7listede yok.");
        return 1;
    }

    private static int list(CommandContext<FabricClientCommandSource> ctx) {
        String all;
        synchronized (friends) {
            all = friends.isEmpty() ? "(boş)" : String.join(", ", friends);
        }
        reply(ctx.getSource(), "Arkadaşlar: §e" + all);
        return 1;
    }

    private static int help(CommandContext<FabricClientCommandSource> ctx) {
        reply(ctx.getSource(), "§e/locok friends add <isim> §7| §e/locok remove <isim> §7| §e/locok list");
        return 1;
    }

    // ---- Tab tamamlama ----
    private static CompletableFuture<Suggestions> suggestOnline(
            CommandContext<FabricClientCommandSource> ctx, SuggestionsBuilder builder) {
        MinecraftClient client = MinecraftClient.getInstance();
        if (client.getNetworkHandler() != null) {
            for (PlayerListEntry entry : client.getNetworkHandler().getPlayerList()) {
                builder.suggest(entry.getProfile().getName());
            }
        }
        return builder.buildFuture();
    }

    private static CompletableFuture<Suggestions> suggestFriends(
            CommandContext<FabricClientCommandSource> ctx, SuggestionsBuilder builder) {
        List<String> copy;
        synchronized (friends) {
            copy = new ArrayList<>(friends);
        }
        for (String n : copy) {
            builder.suggest(n);
        }
        return builder.buildFuture();
    }

    // ---- Komutlar ----
    private static void registerCommands() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) -> {
            dispatcher.register(
                ClientCommandManager.literal("locok")
                    .executes(LoCokClient::help)
                    // /locok friends add|remove|list
                    .then(ClientCommandManager.literal("friends")
                        .then(ClientCommandManager.literal("add")
                            .then(ClientCommandManager.argument("isim", StringArgumentType.word())
                                .suggests(LoCokClient::suggestOnline)
                                .executes(LoCokClient::add)))
                        .then(ClientCommandManager.literal("remove")
                            .then(ClientCommandManager.argument("isim", StringArgumentType.word())
                                .suggests(LoCokClient::suggestFriends)
                                .executes(LoCokClient::remove)))
                        .then(ClientCommandManager.literal("list")
                            .executes(LoCokClient::list)))
                    // /locok remove isim (kısayol)
                    .then(ClientCommandManager.literal("remove")
                        .then(ClientCommandManager.argument("isim", StringArgumentType.word())
                            .suggests(LoCokClient::suggestFriends)
                            .executes(LoCokClient::remove)))
                    // /locok add isim (kısayol)
                    .then(ClientCommandManager.literal("add")
                        .then(ClientCommandManager.argument("isim", StringArgumentType.word())
                            .suggests(LoCokClient::suggestOnline)
                            .executes(LoCokClient::add)))
                    // /locok list
                    .then(ClientCommandManager.literal("list")
                        .executes(LoCokClient::list))
            );
        });
    }

    private static void reply(FabricClientCommandSource src, String msg) {
        src.sendFeedback(Text.literal("§8[§bLoÇok§8] §f" + msg));
    }
          }
