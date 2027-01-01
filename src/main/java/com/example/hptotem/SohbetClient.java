package com.example.hptotem;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.MinecraftClient;
import net.minecraft.text.Text;

import java.io.Reader;
import java.io.Writer;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class SohbetClient implements ClientModInitializer {

    // Cevap gecikmesi (20 tick = 1 saniye)
    private static final int GECIKME_TICK = 10;
    // Aynı soruya tekrar cevap vermeden önce beklenecek süre
    private static final long BEKLEME_MS = 15000;

    private static boolean acik = false;
    private static String bekleyenCevap = null;
    private static int sayac = 0;

    private static final String MODEL = "gemini-3.5-flash-lite";
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(8)).build();
    private static final Path ANAHTAR_DOSYASI =
            FabricLoader.getInstance().getConfigDir().resolve("sohbet-anahtar.txt");
    private static final Pattern SORU = Pattern.compile(
            "\\?|(?<![a-z])(neresi|nedir|kimdir|kim|kac|hangi|hangisi|ne zaman|nasil|neden)(?![a-z])");

    private static String anahtarApi = "";
    private static long sonIstek = 0;
    private static final Properties OGRENILEN = new Properties();
    private static final Map<String, Long> SON_CEVAP = new HashMap<>();

    // "ilk çit yazana vip", "İlk 'elma' yazan kazanır"
    private static final Pattern ILK_YAZAN = Pattern.compile(
            "(?<!\\p{L})[iİ]lk\\s+(?:olarak\\s+|kim\\s+)?[\"'“]?(.{1,32}?)[\"'”]?\\s+yaz(?:an|arsa)",
            Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);

    // "5+3 kaç", "12 x 4 = ?"
    private static final Pattern ISLEM = Pattern.compile(
            "(?<![\\d.,])(\\d{1,6})\\s*([+\\-*x/])\\s*(\\d{1,6})(?![\\d.,])");

    private static final Path DOSYA =
            FabricLoader.getInstance().getConfigDir().resolve("sohbet-cevaplar.properties");

    @Override
    public void onInitializeClient() {
        yukle();

        ClientReceiveMessageEvents.CHAT.register((message, signed, sender, params, time) -> {
            MinecraftClient mc = MinecraftClient.getInstance();
            if (sender != null && mc.player != null && sender.getId().equals(mc.player.getUuid())) return;
            isle(message.getString());
        });

        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (!overlay) isle(message.getString());
        });

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (bekleyenCevap == null) return;
            if (!acik || client.player == null) {
                bekleyenCevap = null;
                return;
            }
            if (--sayac <= 0) {
                client.player.networkHandler.sendChatMessage(bekleyenCevap);
                bekleyenCevap = null;
            }
        });

        // Tuş ataması kaydedilmiyor, bu yüzden Kontroller menüsünde görünmez
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
                ClientCommandManager.literal("sohbet")
                        .executes(ctx -> {
                            acik = !acik;
                            bekleyenCevap = null;
                            ctx.getSource().sendFeedback(Text.literal(
                                    acik ? "§aSohbet modu açık" : "§cSohbet modu kapalı"));
                            return 1;
                        })
                        .then(ClientCommandManager.literal("anahtar")
                                .then(ClientCommandManager.argument("key", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            anahtarApi = StringArgumentType.getString(ctx, "key").trim();
                                            try {
                                                Files.writeString(ANAHTAR_DOSYASI, anahtarApi);
                                                ctx.getSource().sendFeedback(Text.literal("§aAnahtar kaydedildi"));
                                            } catch (Exception e) {
                                                ctx.getSource().sendFeedback(Text.literal("§cAnahtar kaydedilemedi"));
                                            }
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("ekle")
                                .then(ClientCommandManager.argument("metin", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            String[] p = StringArgumentType.getString(ctx, "metin").split("=", 2);
                                            if (p.length < 2 || sade(p[0]).isEmpty() || p[1].trim().isEmpty()
                                                    || p[1].trim().startsWith("/")) {
                                                ctx.getSource().sendFeedback(Text.literal(
                                                        "§cKullanım: /sohbet ekle soru = cevap"));
                                                return 0;
                                            }
                                            OGRENILEN.setProperty(sade(p[0]), p[1].trim());
                                            kaydet();
                                            ctx.getSource().sendFeedback(Text.literal("§aEklendi"));
                                            return 1;
                                        })))
                        .then(ClientCommandManager.literal("sil")
                                .then(ClientCommandManager.argument("soru", StringArgumentType.greedyString())
                                        .executes(ctx -> {
                                            String anahtar = sade(StringArgumentType.getString(ctx, "soru"));
                                            boolean vardi = OGRENILEN.remove(anahtar) != null;
                                            kaydet();
                                            ctx.getSource().sendFeedback(Text.literal(
                                                    vardi ? "§aSilindi" : "§cBöyle bir soru yok"));
                                            return 1;
                                        })))
        ));
    }

    private static void isle(String mesaj) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (!acik || mc.player == null || bekleyenCevap != null) return;

        mesaj = mesaj.replaceAll("§.", "");
        // Kendi mesajlarına cevap verme
        if (mesaj.contains(mc.player.getGameProfile().getName())) return;

        String cevap = cevapBul(mesaj);
        // "/" ile başlayanı gönderme: biri sana komut yazdıramasın
        if (cevap == null) {
            // Yerelde cevap yoksa ve mesaj soruya benziyorsa yapay zekâya sor
            String kucuk = mesaj.contains("?") ? "?" : sade(mesaj);
            if (SORU.matcher(kucuk).find()) yapayZekayaSor(mesaj);
            return;
        }
        if (cevap.isEmpty() || cevap.startsWith("/")) return;

        long simdi = System.currentTimeMillis();
        String anahtar = sade(mesaj);
        if (simdi - SON_CEVAP.getOrDefault(anahtar, 0L) < BEKLEME_MS) return;
        SON_CEVAP.put(anahtar, simdi);

        bekleyenCevap = cevap;
        sayac = GECIKME_TICK;
    }

    private static void yapayZekayaSor(String soru) {
        long simdi = System.currentTimeMillis();
        if (anahtarApi.isEmpty() || simdi - sonIstek < 5000) return;
        sonIstek = simdi;

        JsonObject parca = new JsonObject();
        parca.addProperty("text",
                "Minecraft sohbetinden bir mesaj aşağıda. Bu bir bilgi sorusuysa SADECE kısa cevabı yaz "
                + "(en fazla birkaç kelime, Türkçe). Soru değilse veya bilmiyorsan sadece - yaz.\n\nMesaj: "
                + soru);
        JsonArray parcalar = new JsonArray();
        parcalar.add(parca);
        JsonObject icerik = new JsonObject();
        icerik.add("parts", parcalar);
        JsonArray icerikler = new JsonArray();
        icerikler.add(icerik);
        JsonObject govde = new JsonObject();
        govde.add("contents", icerikler);

        HttpRequest istek = HttpRequest.newBuilder(URI.create(
                        "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", anahtarApi)
                .POST(HttpRequest.BodyPublishers.ofString(govde.toString(), StandardCharsets.UTF_8))
                .build();

        HTTP.sendAsync(istek, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8))
                .whenComplete((yanit, hata) -> MinecraftClient.getInstance().execute(() -> {
                    if (!acik) return;
                    if (hata != null || yanit.statusCode() != 200) {
                        bilgi("§cYapay zekâ hatası: "
                                + (hata != null ? "bağlantı yok" : "kod " + yanit.statusCode()));
                        return;
                    }
                    try {
                        String cevap = JsonParser.parseString(yanit.body()).getAsJsonObject()
                                .getAsJsonArray("candidates").get(0).getAsJsonObject()
                                .getAsJsonObject("content")
                                .getAsJsonArray("parts").get(0).getAsJsonObject()
                                .get("text").getAsString()
                                .replace("§", "").replaceAll("\\s+", " ").trim();
                        if (cevap.isEmpty() || cevap.equals("-") || cevap.startsWith("/")) return;
                        bekleyenCevap = cevap.length() > 100 ? cevap.substring(0, 100) : cevap;
                        sayac = GECIKME_TICK;
                    } catch (Exception e) {
                        bilgi("§cCevap okunamadı");
                    }
                }));
    }

    private static void bilgi(String metin) {
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) mc.player.sendMessage(Text.literal(metin), false);
    }

    private static String cevapBul(String mesaj) {
        Matcher ilk = ILK_YAZAN.matcher(mesaj);
        if (ilk.find()) return ilk.group(1).trim();

        String s = sade(mesaj);
        for (String soru : OGRENILEN.stringPropertyNames()) {
            if (s.contains(soru)) return OGRENILEN.getProperty(soru);
        }

        if (mesaj.contains("?") || s.contains("kac")) {
            Matcher m = ISLEM.matcher(mesaj);
            if (m.find()) {
                long a = Long.parseLong(m.group(1));
                long b = Long.parseLong(m.group(3));
                switch (m.group(2)) {
                    case "+": return String.valueOf(a + b);
                    case "-": return String.valueOf(a - b);
                    case "/": return b != 0 && a % b == 0 ? String.valueOf(a / b) : null;
                    default: return String.valueOf(a * b);
                }
            }
        }
        return null;
    }

    // Küçük harf, Türkçe karakterleri ve noktalamayı temizler
    private static String sade(String s) {
        return s.toLowerCase(Locale.forLanguageTag("tr"))
                .replace('ç', 'c').replace('ğ', 'g').replace('ı', 'i')
                .replace('ö', 'o').replace('ş', 's').replace('ü', 'u')
                .replaceAll("['’]", "")
                .replaceAll("[^a-z0-9]+", " ")
                .trim();
    }

    private static void yukle() {
        try {
            if (Files.exists(ANAHTAR_DOSYASI)) anahtarApi = Files.readString(ANAHTAR_DOSYASI).trim();
        } catch (Exception e) {
            System.err.println("Anahtar okunamadı: " + e.getMessage());
        }
        if (!Files.exists(DOSYA)) return;
        try (Reader r = Files.newBufferedReader(DOSYA, StandardCharsets.UTF_8)) {
            OGRENILEN.load(r);
        } catch (Exception e) {
            System.err.println("Sohbet cevapları okunamadı: " + e.getMessage());
        }
    }

    private static void kaydet() {
        try (Writer w = Files.newBufferedWriter(DOSYA, StandardCharsets.UTF_8)) {
            OGRENILEN.store(w, "Sohbet modu cevaplari");
        } catch (Exception e) {
            System.err.println("Sohbet cevapları kaydedilemedi: " + e.getMessage());
        }
    }
}
