package com.example.keyholder;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.brigadier.arguments.DoubleArgumentType;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.lwjgl.glfw.GLFW;

import java.awt.Robot;
import java.awt.event.KeyEvent;
import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.concurrent.TimeUnit;

/**
 * Holds TAB like a real keyboard: one press, wait the repeat delay,
 * then repeat at the repeat rate until toggled off.
 * Uses your Windows "Keyboard Properties" speed/delay by default.
 */
public class KeyHolderClient implements ClientModInitializer {

    private static KeyMapping toggleKey;
    private static Robot robot;
    private static boolean robotFailed = false;

    private static volatile Run current = null;

    // Settings. Defaults to Windows keyboard settings (read at start).
    private static boolean useSystem = false;
    private static int delayMs = 500;
    private static double ratePerSecond = 5.0;

    private static final class Run {
        volatile boolean stop = false;
    }

    @Override
    public void onInitializeClient() {
        KeyMapping.Category category =
                KeyMapping.Category.register(Identifier.fromNamespaceAndPath("keyholder", "main"));
        toggleKey = KeyBindingHelper.registerKeyBinding(new KeyMapping(
                "key.keyholder.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_RIGHT_BRACKET, category));

        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (toggleKey.consumeClick()) {
                toggle(client);
            }
        });

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> stop());
        Runtime.getRuntime().addShutdownHook(new Thread(KeyHolderClient::stop));

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> {
            dispatcher.register(ClientCommandManager.literal("holdtab")
                    .executes(ctx -> {
                        toggle(Minecraft.getInstance());
                        return 1;
                    })
                    .then(ClientCommandManager.literal("system").executes(ctx -> {
                        useSystem = true;
                        ctx.getSource().sendFeedback(Component.literal("Hold Tab: using Windows keyboard settings"));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("delay")
                            .then(ClientCommandManager.argument("ms", IntegerArgumentType.integer(0, 5000))
                                    .executes(ctx -> {
                                        useSystem = false;
                                        delayMs = IntegerArgumentType.getInteger(ctx, "ms");
                                        ctx.getSource().sendFeedback(Component.literal("Hold Tab: custom delay " + delayMs + " ms"));
                                        return 1;
                                    })))
                    .then(ClientCommandManager.literal("rate")
                            .then(ClientCommandManager.argument("perSecond", DoubleArgumentType.doubleArg(1.0, 60.0))
                                    .executes(ctx -> {
                                        useSystem = false;
                                        ratePerSecond = DoubleArgumentType.getDouble(ctx, "perSecond");
                                        ctx.getSource().sendFeedback(Component.literal(
                                                String.format("Hold Tab: custom rate %.1f per second", ratePerSecond)));
                                        return 1;
                                    }))));
        });
    }

    private static void toggle(Minecraft client) {
        if (current != null) {
            stop();
            message(client, "Hold Tab: off");
        } else {
            if (start()) {
                message(client, String.format("Hold Tab: on (delay %d ms, rate %.1f/s)", delayMs, ratePerSecond));
            } else {
                message(client, "Hold Tab: could not start (Java Robot unavailable)");
            }
        }
    }

    private static void message(Minecraft client, String text) {
        if (client != null && client.player != null) {
            client.player.displayClientMessage(Component.literal(text), true);
        }
    }

    private static Robot getRobot() {
        if (robot == null && !robotFailed) {
            try {
                robot = new Robot();
            } catch (Throwable t) {
                robotFailed = true;
            }
        }
        return robot;
    }

    private static boolean start() {
        Robot r = getRobot();
        if (r == null) return false;
        if (useSystem) readWindowsSettings();

        final Run run = new Run();
        current = run;
        final int delay = delayMs;
        final long interval = Math.max(1L, Math.round(1000.0 / ratePerSecond));

        Thread t = new Thread(() -> {
            try {
                r.keyPress(KeyEvent.VK_TAB);            // first press
                sleep(run, delay);                       // repeat delay
                while (!run.stop) {
                    r.keyPress(KeyEvent.VK_TAB);        // repeat (no release, like a held key)
                    sleep(run, interval);
                }
            } catch (Throwable ignored) {
            } finally {
                try {
                    r.keyRelease(KeyEvent.VK_TAB);
                } catch (Throwable ignored) {
                }
            }
        }, "keyholder-tab");
        t.setDaemon(true);
        t.start();
        return true;
    }

    private static void stop() {
        Run run = current;
        if (run != null) {
            run.stop = true;
            current = null;
        }
    }

    private static void sleep(Run run, long ms) throws InterruptedException {
        long end = System.nanoTime() + ms * 1_000_000L;
        while (!run.stop && System.nanoTime() < end) {
            Thread.sleep(5);
        }
    }

    /** Reads KeyboardDelay (0-3) and KeyboardSpeed (0-31) from the Windows registry. */
    private static void readWindowsSettings() {
        if (!System.getProperty("os.name", "").toLowerCase().contains("win")) return;
        try {
            Process p = new ProcessBuilder("reg", "query", "HKCU\\Control Panel\\Keyboard")
                    .redirectErrorStream(true).start();
            int delayVal = 1;
            int speedVal = 31;
            try (BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String[] parts = line.trim().split("\\s+");
                    if (parts.length >= 3) {
                        if (parts[0].equals("KeyboardDelay")) delayVal = Integer.parseInt(parts[parts.length - 1]);
                        if (parts[0].equals("KeyboardSpeed")) speedVal = Integer.parseInt(parts[parts.length - 1]);
                    }
                }
            }
            p.waitFor(3, TimeUnit.SECONDS);
            delayMs = 250 * (delayVal + 1);                       // 0..3 -> 250..1000 ms
            ratePerSecond = 2.5 + speedVal * (27.5 / 31.0);       // 0..31 -> ~2.5..30 per second
        } catch (Throwable ignored) {
        }
    }
}
