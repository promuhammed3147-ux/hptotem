import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/**
 * /tl            -> ac/kapat
 * /tl on | off   -> acik/kapali
 * /tl bind <tus> -> tus ata (ornek: /tl bind r, /tl bind f6, /tl bind lalt)
 * /tl bind none  -> tusu kaldir
 * /tl bind       -> mevcut tusu goster
 *
 * Kendi kodunda kullanmak icin: if (!ElytraPredictModule.isEnabled()) return;
 */
public class ElytraPredictModule implements ClientModInitializer {
    private static boolean enabled = false;
    private static String bindName = "none";
    private static boolean wasDown = false;
    private static Path configPath;

    public static boolean isEnabled() {
        return enabled;
    }

    @Override
    public void onInitializeClient() {
        configPath = FabricLoader.getInstance().getConfigDir().resolve("tl.properties");
        load();

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            try {
                tick();
            } catch (Throwable ignored) {
            }
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
            dispatcher.register(ClientCommandManager.literal("tl")
                .executes(ctx -> {
                    setEnabled(!enabled);
                    ctx.getSource().sendFeedback(Component.literal(statusText()));
                    return 1;
                })
                .then(ClientCommandManager.literal("on").executes(ctx -> {
                    setEnabled(true);
                    ctx.getSource().sendFeedback(Component.literal(statusText()));
                    return 1;
                }))
                .then(ClientCommandManager.literal("off").executes(ctx -> {
                    setEnabled(false);
                    ctx.getSource().sendFeedback(Component.literal(statusText()));
                    return 1;
                }))
                .then(ClientCommandManager.literal("unbind").executes(ctx -> {
                    bindName = "none";
                    save();
                    ctx.getSource().sendFeedback(Component.literal("TL tusu kaldirildi"));
                    return 1;
                }))
                .then(ClientCommandManager.literal("bind")
                    .executes(ctx -> {
                        ctx.getSource().sendFeedback(Component.literal("TL tusu: " + bindName.toUpperCase()));
                        return 1;
                    })
                    .then(ClientCommandManager.argument("key", StringArgumentType.word())
                        .executes(ctx -> {
                            String name = StringArgumentType.getString(ctx, "key").toLowerCase();
                            if (name.equals("none") || name.equals("clear")) {
                                bindName = "none";
                                save();
                                ctx.getSource().sendFeedback(Component.literal("TL tusu kaldirildi"));
                                return 1;
                            }
                            if (parseKey(name) == -1) {
                                ctx.getSource().sendFeedback(Component.literal(
                                    "Gecersiz tus. Ornek: r, f6, space, lalt, lctrl, insert, up"));
                                return 0;
                            }
                            bindName = name;
                            save();
                            ctx.getSource().sendFeedback(Component.literal(
                                "TL tusu: " + bindName.toUpperCase()));
                            return 1;
                        })))));
    }

    private static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null || mc.screen != null) {
            return;
        }
        int key = parseKey(bindName);
        if (key == -1) {
            wasDown = false;
            return;
        }
        long window = GLFW.glfwGetCurrentContext();
        if (window == 0L) {
            return;
        }
        boolean down = GLFW.glfwGetKey(window, key) == GLFW.GLFW_PRESS;
        if (down && !wasDown) {
            setEnabled(!enabled);
            mc.player.displayClientMessage(Component.literal(statusText()), true);
        }
        wasDown = down;
    }

    private static void setEnabled(boolean value) {
        enabled = value;
        save();
    }

    private static String statusText() {
        return "TL: " + (enabled ? "ACIK" : "KAPALI");
    }

    private static int parseKey(String name) {
        if (name == null) {
            return -1;
        }
        String n = name.toLowerCase();
        if (n.length() == 1) {
            char c = n.charAt(0);
            if (c >= 'a' && c <= 'z') {
                return GLFW.GLFW_KEY_A + (c - 'a');
            }
            if (c >= '0' && c <= '9') {
                return GLFW.GLFW_KEY_0 + (c - '0');
            }
        }
        if (n.matches("f([1-9]|1[0-2])")) {
            return GLFW.GLFW_KEY_F1 + Integer.parseInt(n.substring(1)) - 1;
        }
        switch (n) {
            case "space": return GLFW.GLFW_KEY_SPACE;
            case "tab": return GLFW.GLFW_KEY_TAB;
            case "lshift": return GLFW.GLFW_KEY_LEFT_SHIFT;
            case "rshift": return GLFW.GLFW_KEY_RIGHT_SHIFT;
            case "lctrl": return GLFW.GLFW_KEY_LEFT_CONTROL;
            case "rctrl": return GLFW.GLFW_KEY_RIGHT_CONTROL;
            case "lalt": return GLFW.GLFW_KEY_LEFT_ALT;
            case "ralt": return GLFW.GLFW_KEY_RIGHT_ALT;
            case "insert": return GLFW.GLFW_KEY_INSERT;
            case "delete": return GLFW.GLFW_KEY_DELETE;
            case "home": return GLFW.GLFW_KEY_HOME;
            case "end": return GLFW.GLFW_KEY_END;
            case "pageup": return GLFW.GLFW_KEY_PAGE_UP;
            case "pagedown": return GLFW.GLFW_KEY_PAGE_DOWN;
            case "up": return GLFW.GLFW_KEY_UP;
            case "down": return GLFW.GLFW_KEY_DOWN;
            case "left": return GLFW.GLFW_KEY_LEFT;
            case "right": return GLFW.GLFW_KEY_RIGHT;
            case "capslock": return GLFW.GLFW_KEY_CAPS_LOCK;
            default: return -1;
        }
    }

    private static void load() {
        try {
            if (Files.exists(configPath)) {
                Properties pr = new Properties();
                try (InputStream in = Files.newInputStream(configPath)) {
                    pr.load(in);
                }
                enabled = Boolean.parseBoolean(pr.getProperty("enabled", "false"));
                bindName = pr.getProperty("bind", "none");
            }
        } catch (Exception ignored) {
        }
    }

    private static void save() {
        try {
            Properties pr = new Properties();
            pr.setProperty("enabled", String.valueOf(enabled));
            pr.setProperty("bind", bindName);
            try (OutputStream out = Files.newOutputStream(configPath)) {
                pr.store(out, "TL");
            }
        } catch (Exception ignored) {
        }
    }
}
