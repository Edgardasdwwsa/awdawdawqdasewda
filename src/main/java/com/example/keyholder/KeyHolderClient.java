package com.example.keyholder;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.example.keyholder.mixin.KeyboardHandlerInvoker;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.gui.screens.inventory.MerchantScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.awt.Robot;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.Writer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

/**
 * Holds a key down exactly like a real keyboard does: one press, then (after the repeat delay)
 * repeat events at the repeat rate. The repeat events also reach open GUIs (e.g. the villager
 * trade screen), which is what Item Scroller hotkeys listen to.
 */
public class KeyHolderClient implements ClientModInitializer {
    public static final int[] DELAYS = {250, 500, 750, 1000};   // ms, same steps as Windows
    public static final int[] RATES = {2, 3, 5, 10, 15, 20, 30}; // repeats per second

    private static KeyMapping toggleKey;
    private static KeyMapping guiKey;
    /** The key that gets held (default Tab, like in the Item Scroller video). */
    private static InputConstants.Key holdKey = InputConstants.Type.KEYSYM.getOrCreate(GLFW.GLFW_KEY_TAB);

    // Repeat settings
    private static boolean useSystem = true;   // read delay/rate from Windows keyboard settings
    private static int customDelayMs = 500;
    private static int customRate = 3;
    private static int systemDelayMs = 500;
    private static double systemRate = 30.0;

    /** true = press the real key at OS level (so mods like Item Scroller see a physical key); false = fake events. */
    private static boolean realKey = true;
    private static Robot robot;
    private static boolean robotFailed = false;
    private static boolean robotDown = false;
    /** Ticks to wait after the start key before pressing the real key (so the start key is released first). */
    private static int realStartDelay = 0;

    private static boolean holding = false;
    /** Max time the inventory / trade screen may stay open while holding before the mod closes it (0 = never). */
    private static int inventoryTimeMs = 800;
    private static int tradeTimeMs = 0;
    private static Screen timedScreen = null;
    private static long timedSince = 0;
    private static boolean openGui = false;
    private static long nextRepeatMs = 0;

    @Override
    public void onInitializeClient() {
        loadConfig();
        refreshSystemSettings();

        KeyMapping.Category category =
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("keyholder", "main"));
        toggleKey = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.keyholder.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_K, category));
        guiKey = KeyBindingHelper.registerKeyBinding(
                new KeyMapping("key.keyholder.gui", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET, category));

        ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> releaseReal());
        Runtime.getRuntime().addShutdownHook(new Thread(KeyHolderClient::releaseReal));

        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            while (toggleKey.consumeClick()) {
                setHolding(mc, !holding);
            }
            while (guiKey.consumeClick()) {
                openGui = true;
            }
            if (openGui) {
                openGui = false;
                mc.setScreen(new KeyHolderScreen(mc.screen));
            }

            if (!holding) return;
            if (mc.player == null) { setHolding(mc, false); return; }

            // Optional auto-close timers. Inventory: fallback if it gets stuck open (default 800 ms).
            // Trade screen: OFF by default (0) because closing it early cuts the trades short.
            if (mc.screen instanceof InventoryScreen || mc.screen instanceof MerchantScreen) {
                int limit = (mc.screen instanceof MerchantScreen) ? tradeTimeMs : inventoryTimeMs;
                long now = nowMs();
                if (mc.screen != timedScreen) {
                    timedScreen = mc.screen;
                    timedSince = now;
                } else if (limit > 0 && now - timedSince >= limit) {
                    timedScreen = null;
                    mc.player.closeContainer();
                    return;
                }
            } else {
                timedScreen = null;
            }

            // Real OS-level key: Windows itself does the press, delay and auto-repeat.
            if (useRealKey()) {
                boolean suspend = !mc.isWindowActive()
                        || mc.screen instanceof KeyHolderScreen || mc.screen instanceof ChatScreen;
                if (suspend) releaseReal();
                else if (realStartDelay > 0) realStartDelay--;
                else pressReal();
                return;
            }

            // Vanilla releases every key when a screen opens/closes; keep the hold alive in the world.
            if (mc.screen == null) {
                KeyMapping.set(holdKey, true);
            }

            // Simulated keyboard-style auto repeat, delivered to whatever screen is open.
            if (holdKey.getType() == InputConstants.Type.KEYSYM
                    && !(mc.screen instanceof KeyHolderScreen) && !(mc.screen instanceof ChatScreen)) {
                long now = nowMs();
                long interval = getRepeatIntervalMs();
                int sent = 0;
                while (now >= nextRepeatMs && sent < 4) {
                    sendKey(mc, GLFW.GLFW_REPEAT);
                    nextRepeatMs += interval;
                    sent++;
                }
                if (now >= nextRepeatMs) nextRepeatMs = now + interval;
            }
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) ->
            dispatcher.register(ClientCommandManager.literal("keyholder")
                .executes(ctx -> {
                    ctx.getSource().sendFeedback(Component.literal(
                        "Key Holder: " + holdKey.getDisplayName().getString() + " (" + (holding ? "ON" : "off") + "), delay "
                        + getDelayMs() + "ms, rate " + String.format("%.1f", getRate()) + "/s"
                        + (useSystem ? " [system]" : " [custom]")));
                    return 1;
                })
                .then(ClientCommandManager.literal("toggle").executes(ctx -> {
                    setHolding(Minecraft.getInstance(), !holding);
                    return 1;
                }))
                .then(ClientCommandManager.literal("rate")
                    .then(ClientCommandManager.argument("perSecond", IntegerArgumentType.integer(1, 60))
                        .executes(ctx -> {
                            customRate = IntegerArgumentType.getInteger(ctx, "perSecond");
                            useSystem = false;
                            saveConfig();
                            ctx.getSource().sendFeedback(Component.literal("Key Holder: custom repeat rate " + customRate + "/s"));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("delay")
                    .then(ClientCommandManager.argument("ms", IntegerArgumentType.integer(50, 2000))
                        .executes(ctx -> {
                            customDelayMs = IntegerArgumentType.getInteger(ctx, "ms");
                            useSystem = false;
                            saveConfig();
                            ctx.getSource().sendFeedback(Component.literal("Key Holder: custom repeat delay " + customDelayMs + "ms"));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("inventorytime")
                    .then(ClientCommandManager.argument("ms", IntegerArgumentType.integer(0, 5000))
                        .executes(ctx -> {
                            inventoryTimeMs = IntegerArgumentType.getInteger(ctx, "ms");
                            saveConfig();
                            ctx.getSource().sendFeedback(Component.literal(inventoryTimeMs == 0
                                ? "Key Holder: inventory is never auto-closed"
                                : "Key Holder: inventory auto-closes after " + inventoryTimeMs + " ms"));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("tradetime")
                    .then(ClientCommandManager.argument("ms", IntegerArgumentType.integer(0, 5000))
                        .executes(ctx -> {
                            tradeTimeMs = IntegerArgumentType.getInteger(ctx, "ms");
                            saveConfig();
                            ctx.getSource().sendFeedback(Component.literal(tradeTimeMs == 0
                                ? "Key Holder: trade screen is never auto-closed"
                                : "Key Holder: trade screen auto-closes after " + tradeTimeMs + " ms"));
                            return 1;
                        })))
                .then(ClientCommandManager.literal("gui").executes(ctx -> {
                    // Open next tick so the chat screen closing doesn't cancel it.
                    openGui = true;
                    return 1;
                }))));
    }

    // ---- key sending ----

    /** Sends a press/repeat/release of the hold key as if it came from the real keyboard. */
    private static void sendKey(Minecraft mc, int action) {
        if (holdKey.getType() != InputConstants.Type.KEYSYM) return;
        int code = holdKey.getValue();
        int scancode = GLFW.glfwGetKeyScancode(code);
        ((KeyboardHandlerInvoker) mc.keyboardHandler)
                .keyholder$keyPress(mc.getWindow().handle(), action, new KeyEvent(code, scancode, 0));
    }

    private static void setHolding(Minecraft mc, boolean value) {
        if (value == holding) return;
        holding = value;
        if (value) {
            if (useRealKey()) {
                realStartDelay = 10;   // 0.5s: let go of the start key first
            } else {
                nextRepeatMs = nowMs() + getDelayMs();
                sendKey(mc, GLFW.GLFW_PRESS);
                KeyMapping.set(holdKey, true);
            }
        } else {
            releaseReal();
            sendKey(mc, GLFW.GLFW_RELEASE);
            KeyMapping.set(holdKey, false);
        }
        if (mc.player != null) {
            String how = (value && realKey && !useRealKey()) ? " (simulated)" : "";
            mc.player.displayClientMessage(Component.literal(
                "Key Holder: " + (value ? "holding " + holdKey.getDisplayName().getString() + how : "off")), true);
        }
    }

    // ---- real (OS-level) key via java.awt.Robot ----

    private static boolean useRealKey() {
        return realKey && (toAwtVk(holdKey) > 0 || toAwtMouseMask(holdKey) > 0) && getRobot() != null;
    }

    private static Robot getRobot() {
        if (robot == null && !robotFailed) {
            try {
                robot = new Robot();
            } catch (Throwable t) {   // AWTException, HeadlessException, SecurityException...
                robotFailed = true;
            }
        }
        return robot;
    }

    private static void pressReal() {
        if (robotDown) return;
        Robot r = getRobot();
        if (r == null) return;
        try {
            int vk = toAwtVk(holdKey);
            int mask = toAwtMouseMask(holdKey);
            if (vk > 0) r.keyPress(vk);
            else if (mask > 0) r.mousePress(mask);
            else return;
            robotDown = true;
        } catch (RuntimeException ignored) {}
    }

    private static void releaseReal() {
        if (!robotDown) return;
        Robot r = getRobot();
        if (r != null) {
            try {
                int vk = toAwtVk(holdKey);
                int mask = toAwtMouseMask(holdKey);
                if (vk > 0) r.keyRelease(vk);
                else if (mask > 0) r.mouseRelease(mask);
            } catch (RuntimeException ignored) {}
        }
        robotDown = false;
    }

    /** GLFW mouse button -> AWT button mask (real OS click at the current cursor position), or -1. */
    private static int toAwtMouseMask(InputConstants.Key key) {
        if (key.getType() != InputConstants.Type.MOUSE) return -1;
        int awtButton;
        switch (key.getValue()) {
            case GLFW.GLFW_MOUSE_BUTTON_LEFT:   awtButton = 1; break;
            case GLFW.GLFW_MOUSE_BUTTON_MIDDLE: awtButton = 2; break;
            case GLFW.GLFW_MOUSE_BUTTON_RIGHT:  awtButton = 3; break;
            case GLFW.GLFW_MOUSE_BUTTON_4:      awtButton = 4; break;
            case GLFW.GLFW_MOUSE_BUTTON_5:      awtButton = 5; break;
            default: return -1;
        }
        return java.awt.event.InputEvent.getMaskForButton(awtButton);
    }

    /** GLFW key code -> java.awt.event.KeyEvent VK code, or -1 if unsupported. */
    private static int toAwtVk(InputConstants.Key key) {
        if (key.getType() != InputConstants.Type.KEYSYM) return -1;
        int c = key.getValue();
        if (c >= GLFW.GLFW_KEY_A && c <= GLFW.GLFW_KEY_Z) return c;           // same as ASCII
        if (c >= GLFW.GLFW_KEY_0 && c <= GLFW.GLFW_KEY_9) return c;
        if (c >= GLFW.GLFW_KEY_F1 && c <= GLFW.GLFW_KEY_F12) return java.awt.event.KeyEvent.VK_F1 + (c - GLFW.GLFW_KEY_F1);
        switch (c) {
            case GLFW.GLFW_KEY_TAB: return java.awt.event.KeyEvent.VK_TAB;
            case GLFW.GLFW_KEY_SPACE: return java.awt.event.KeyEvent.VK_SPACE;
            case GLFW.GLFW_KEY_ENTER: return java.awt.event.KeyEvent.VK_ENTER;
            case GLFW.GLFW_KEY_BACKSPACE: return java.awt.event.KeyEvent.VK_BACK_SPACE;
            case GLFW.GLFW_KEY_LEFT_SHIFT: return java.awt.event.KeyEvent.VK_SHIFT;
            case GLFW.GLFW_KEY_LEFT_CONTROL: return java.awt.event.KeyEvent.VK_CONTROL;
            case GLFW.GLFW_KEY_LEFT_ALT: return java.awt.event.KeyEvent.VK_ALT;
            case GLFW.GLFW_KEY_UP: return java.awt.event.KeyEvent.VK_UP;
            case GLFW.GLFW_KEY_DOWN: return java.awt.event.KeyEvent.VK_DOWN;
            case GLFW.GLFW_KEY_LEFT: return java.awt.event.KeyEvent.VK_LEFT;
            case GLFW.GLFW_KEY_RIGHT: return java.awt.event.KeyEvent.VK_RIGHT;
            default: return -1;
        }
    }

    private static long nowMs() { return System.nanoTime() / 1_000_000L; }

    // ---- accessors used by the GUI ----

    public static KeyMapping getToggleKey() { return toggleKey; }
    public static InputConstants.Key getHoldKey() { return holdKey; }

    public static void setHoldKey(InputConstants.Key key) {
        Minecraft mc = Minecraft.getInstance();
        if (holding) {
            releaseReal();
            sendKey(mc, GLFW.GLFW_RELEASE);
            KeyMapping.set(holdKey, false);
        }
        holdKey = key;
        if (holding && !useRealKey()) {
            nextRepeatMs = nowMs() + getDelayMs();
            sendKey(mc, GLFW.GLFW_PRESS);
            KeyMapping.set(holdKey, true);
        }
        saveConfig();
    }

    public static void setToggleKey(InputConstants.Key key) {
        toggleKey.setKey(key);
        KeyMapping.resetMapping();
        Minecraft.getInstance().options.save();
    }

    public static boolean isRealKey() { return realKey; }
    public static boolean isRealKeyWorking() { return useRealKey(); }
    public static void setRealKey(boolean v) {
        if (holding) releaseReal();
        realKey = v;
        saveConfig();
    }

    public static boolean isUseSystem() { return useSystem; }
    public static void setUseSystem(boolean v) {
        useSystem = v;
        if (v) refreshSystemSettings();
        saveConfig();
    }

    public static int getDelayMs() { return useSystem ? systemDelayMs : customDelayMs; }
    public static double getRate() { return useSystem ? systemRate : customRate; }
    public static long getRepeatIntervalMs() { return Math.max(1L, Math.round(1000.0 / getRate())); }

    public static void setCustomDelayMs(int v) { customDelayMs = v; saveConfig(); }
    public static void setCustomRate(int v) { customRate = v; saveConfig(); }
    public static int getCustomDelayMs() { return customDelayMs; }
    public static int getCustomRate() { return customRate; }

    // ---- Windows keyboard repeat settings (Control Panel > Keyboard > Speed) ----

    public static void refreshSystemSettings() {
        if (!System.getProperty("os.name", "").toLowerCase().contains("win")) return;
        try {
            Process p = new ProcessBuilder("reg", "query", "HKCU\\Control Panel\\Keyboard")
                    .redirectErrorStream(true).start();
            int delay = -1, speed = -1;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    line = line.trim();
                    String[] parts = line.split("\\s+");
                    if (parts.length < 3) continue;
                    if (parts[0].equals("KeyboardDelay")) delay = Integer.parseInt(parts[parts.length - 1]);
                    if (parts[0].equals("KeyboardSpeed")) speed = Integer.parseInt(parts[parts.length - 1]);
                }
            }
            p.waitFor(2, TimeUnit.SECONDS);
            if (delay >= 0 && delay <= 3) systemDelayMs = 250 * (delay + 1);
            if (speed >= 0 && speed <= 31) systemRate = 2.5 + speed * 27.5 / 31.0;
        } catch (IOException | InterruptedException | NumberFormatException ignored) {}
    }

    // ---- config (toggle key is saved by vanilla options) ----

    private static Path configPath() {
        return FabricLoader.getInstance().getConfigDir().resolve("keyholder.properties");
    }

    private static void loadConfig() {
        Path p = configPath();
        if (!Files.exists(p)) return;
        try (Reader r = Files.newBufferedReader(p)) {
            Properties props = new Properties();
            props.load(r);
            String name = props.getProperty("holdKey");
            if (name != null) holdKey = InputConstants.getKey(name);
            useSystem = Boolean.parseBoolean(props.getProperty("useSystem", "true"));
            realKey = Boolean.parseBoolean(props.getProperty("realKey", "true"));
            inventoryTimeMs = Integer.parseInt(props.getProperty("inventoryTimeMs", "800"));
            tradeTimeMs = Integer.parseInt(props.getProperty("tradeTimeMs", "0"));
            customDelayMs = Integer.parseInt(props.getProperty("delayMs", "500"));
            customRate = Integer.parseInt(props.getProperty("rate", "3"));
        } catch (IOException | IllegalArgumentException ignored) {}
    }

    private static void saveConfig() {
        try (Writer w = Files.newBufferedWriter(configPath())) {
            Properties props = new Properties();
            props.setProperty("holdKey", holdKey.getName());
            props.setProperty("useSystem", Boolean.toString(useSystem));
            props.setProperty("realKey", Boolean.toString(realKey));
            props.setProperty("inventoryTimeMs", Integer.toString(inventoryTimeMs));
            props.setProperty("tradeTimeMs", Integer.toString(tradeTimeMs));
            props.setProperty("delayMs", Integer.toString(customDelayMs));
            props.setProperty("rate", Integer.toString(customRate));
            props.store(w, "Key Holder");
        } catch (IOException ignored) {}
    }
}
