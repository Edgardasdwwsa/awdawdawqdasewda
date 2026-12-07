package com.example.keyholder;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

public class KeyHolderScreen extends Screen {
    private static final int NONE = 0, CAPTURE_START = 1, CAPTURE_HOLD = 2;

    private final Screen parent;
    private int capturing = NONE;
    private Button startButton, holdButton, methodButton, sourceButton, delayButton, rateButton;

    public KeyHolderScreen(Screen parent) {
        super(Component.literal("Key Holder"));
        this.parent = parent;
    }

    @Override
    protected void init() {
        KeyHolderClient.refreshSystemSettings();
        int cx = this.width / 2;
        int y = this.height / 2 - 55;

        startButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            capturing = CAPTURE_START; refresh();
        }).bounds(cx - 110, y, 220, 20).build());

        holdButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            capturing = CAPTURE_HOLD; refresh();
        }).bounds(cx - 110, y + 25, 220, 20).build());

        methodButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            KeyHolderClient.setRealKey(!KeyHolderClient.isRealKey()); refresh();
        }).bounds(cx - 110, y + 55, 220, 20).build());

        sourceButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            KeyHolderClient.setUseSystem(!KeyHolderClient.isUseSystem()); refresh();
        }).bounds(cx - 110, y + 85, 220, 20).build());

        delayButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            KeyHolderClient.setCustomDelayMs(next(KeyHolderClient.DELAYS, KeyHolderClient.getCustomDelayMs()));
            refresh();
        }).bounds(cx - 110, y + 110, 220, 20).build());

        rateButton = this.addRenderableWidget(Button.builder(Component.empty(), b -> {
            KeyHolderClient.setCustomRate(next(KeyHolderClient.RATES, KeyHolderClient.getCustomRate()));
            refresh();
        }).bounds(cx - 110, y + 135, 220, 20).build());

        this.addRenderableWidget(Button.builder(CommonComponents.GUI_DONE, b -> onClose())
                .bounds(cx - 110, y + 170, 220, 20).build());

        refresh();
    }

    private static int next(int[] values, int current) {
        for (int i = 0; i < values.length; i++) {
            if (values[i] == current) return values[(i + 1) % values.length];
        }
        return values[0];
    }

    private void refresh() {
        startButton.setMessage(capturing == CAPTURE_START
                ? Component.literal("Start key: > ? <")
                : Component.literal("Start key: ").append(KeyHolderClient.getToggleKey().getTranslatedKeyMessage()));
        holdButton.setMessage(capturing == CAPTURE_HOLD
                ? Component.literal("Key to hold: > ? <")
                : Component.literal("Key to hold: ").append(KeyHolderClient.getHoldKey().getDisplayName()));

        methodButton.setMessage(Component.literal("Key method: " + (KeyHolderClient.isRealKey()
                ? "Real key (OS-level)" : "Simulated events")));

        boolean sys = KeyHolderClient.isUseSystem();
        sourceButton.setMessage(Component.literal(real_text(sys)));
        boolean real = KeyHolderClient.isRealKey() && KeyHolderClient.getHoldKey().getType() == InputConstants.Type.KEYSYM;
        sourceButton.active = !real;
        delayButton.active = !sys && !real;
        rateButton.active = !sys && !real;
        delayButton.setMessage(Component.literal("Repeat delay: " + KeyHolderClient.getDelayMs() + " ms"));
        rateButton.setMessage(Component.literal("Repeat rate: "
                + String.format("%.1f", KeyHolderClient.getRate()) + " per second"));
    }

    private String real_text(boolean sys) {
        if (KeyHolderClient.isRealKey()) return "Repeat settings: Windows (automatic)";
        return "Repeat settings: " + (sys ? "Windows keyboard" : "Custom");
    }

    private void apply(InputConstants.Key key) {
        if (capturing == CAPTURE_START) KeyHolderClient.setToggleKey(key);
        else if (capturing == CAPTURE_HOLD) KeyHolderClient.setHoldKey(key);
        capturing = NONE;
        refresh();
    }

    @Override
    public boolean keyPressed(KeyEvent event) {
        if (capturing != NONE) {
            if (event.key() == GLFW.GLFW_KEY_ESCAPE) {
                capturing = NONE;
                refresh();
            } else {
                apply(InputConstants.Type.KEYSYM.getOrCreate(event.key()));
            }
            return true;
        }
        return super.keyPressed(event);
    }

    @Override
    public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (capturing != NONE) {
            apply(InputConstants.Type.MOUSE.getOrCreate(event.button()));
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        graphics.drawCenteredString(this.font, this.title, this.width / 2, this.height / 2 - 80, 0xFFFFFFFF);
        Component hint = capturing != NONE
                ? Component.literal("Press a key or mouse button (Esc to cancel)")
                : Component.literal("Real key: the OS holds it like your finger would. Pauses when the window is unfocused.");
        graphics.drawCenteredString(this.font, hint, this.width / 2, this.height / 2 + 145, 0xFFAAAAAA);
    }

    @Override
    public void onClose() {
        this.minecraft.setScreen(parent);
    }
}
