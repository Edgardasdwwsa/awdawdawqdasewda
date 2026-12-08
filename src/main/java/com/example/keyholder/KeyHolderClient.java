package com.example.keyholder;

import com.example.keyholder.mixin.KeyboardHandlerInvoker;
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
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.ClickType;
import net.minecraft.world.item.Items;
import org.lwjgl.glfw.GLFW;

/**
 * Holds TAB like a real keyboard inside the game:
 * one press, wait the repeat delay, then repeat at the repeat rate.
 */
public class KeyHolderClient implements ClientModInitializer {

    private static KeyMapping toggleKey;

    private static boolean holding = false;
    private static long nextRepeatNs = 0;

    private static boolean dropGlassWhenNoEmeralds = true;
    private static int dropCooldown = 0;

    private static int delayMs = 500;
    private static double ratePerSecond = 5.0;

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
            if (holding) {
                long now = System.nanoTime();
                if (now >= nextRepeatNs) {
                    send(client, GLFW.GLFW_REPEAT);
                    long interval = Math.max(1L, Math.round(1_000_000_000.0 / ratePerSecond));
                    nextRepeatNs += interval;
                    if (nextRepeatNs < now) nextRepeatNs = now + interval;
                }
            }
        });

        ClientTickEvents.END_CLIENT_TICK.register(KeyHolderClient::autoDropGlass);

        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (holding) setHolding(client, false);
        });

        ClientCommandRegistrationCallback.EVENT.register((dispatcher, buildContext) -> {
            dispatcher.register(ClientCommandManager.literal("holdtab")
                    .executes(ctx -> {
                        toggle(Minecraft.getInstance());
                        return 1;
                    })
                    .then(ClientCommandManager.literal("dropglass").executes(ctx -> {
                        dropGlassWhenNoEmeralds = !dropGlassWhenNoEmeralds;
                        ctx.getSource().sendFeedback(Component.literal(
                                "Drop glass when out of emeralds: " + (dropGlassWhenNoEmeralds ? "ON" : "OFF")));
                        return 1;
                    }))
                    .then(ClientCommandManager.literal("delay")
                            .then(ClientCommandManager.argument("ms", IntegerArgumentType.integer(0, 5000))
                                    .executes(ctx -> {
                                        delayMs = IntegerArgumentType.getInteger(ctx, "ms");
                                        ctx.getSource().sendFeedback(Component.literal("Hold Tab: delay " + delayMs + " ms"));
                                        return 1;
                                    })))
                    .then(ClientCommandManager.literal("rate")
                            .then(ClientCommandManager.argument("perSecond", DoubleArgumentType.doubleArg(1.0, 60.0))
                                    .executes(ctx -> {
                                        ratePerSecond = DoubleArgumentType.getDouble(ctx, "perSecond");
                                        ctx.getSource().sendFeedback(Component.literal(
                                                String.format("Hold Tab: rate %.1f per second", ratePerSecond)));
                                        return 1;
                                    }))));
        });
    }

    private static void toggle(Minecraft client) {
        setHolding(client, !holding);
        if (client != null && client.player != null) {
            String text = holding
                    ? String.format("Hold Tab: on (delay %d ms, rate %.1f/s)", delayMs, ratePerSecond)
                    : "Hold Tab: off";
            client.player.displayClientMessage(Component.literal(text), true);
        }
    }

    private static void setHolding(Minecraft client, boolean value) {
        if (value == holding) return;
        holding = value;
        if (value) {
            send(client, GLFW.GLFW_PRESS);
            nextRepeatNs = System.nanoTime() + delayMs * 1_000_000L;
        } else {
            send(client, GLFW.GLFW_RELEASE);
        }
    }

    private static void send(Minecraft client, int action) {
        if (client == null || client.keyboardHandler == null) return;
        int scancode = GLFW.glfwGetKeyScancode(GLFW.GLFW_KEY_TAB);
        ((KeyboardHandlerInvoker) client.keyboardHandler).keyholder$keyPress(
                client.getWindow().handle(), action, new KeyEvent(GLFW.GLFW_KEY_TAB, scancode, 0));
    }

    /** When the player has no emeralds, throw glass out of the inventory (one stack every 4 ticks). */
    private static void autoDropGlass(Minecraft client) {
        if (!dropGlassWhenNoEmeralds) return;
        if (client.player == null || client.gameMode == null || client.screen != null) return;
        if (dropCooldown > 0) {
            dropCooldown--;
            return;
        }

        Inventory inv = client.player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i).is(Items.EMERALD)) return;   // still has emeralds
        }
        if (!client.player.containerMenu.getCarried().isEmpty()) return;

        var menu = client.player.inventoryMenu;
        for (int slot = 9; slot <= 44; slot++) {            // main inventory + hotbar
            if (menu.getSlot(slot).getItem().is(Items.GLASS)) {
                client.gameMode.handleInventoryMouseClick(menu.containerId, slot, 1, ClickType.THROW, client.player);
                dropCooldown = 4;
                return;
            }
        }
    }
}
