package com.encdata.astronautics.client.screens;

import com.encdata.astronautics.network.AstraComputerCancelScriptPayload;
import com.encdata.astronautics.network.AstraComputerOutputPayload;
import com.encdata.astronautics.network.AstraComputerScriptInputPayload;
import com.encdata.astronautics.network.AstraComputerScriptScreenPayload;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.Set;

public final class AstraComputerControlScreen extends Screen {
    private final AstraComputerScreen terminal;
    private final Set<Integer> pressedKeys = new HashSet<>();

    public AstraComputerControlScreen(AstraComputerScreen terminal) {
        super(Component.empty());
        this.terminal = terminal;
    }

    @Override
    protected void init() {
        super.init();
        minecraft.mouseHandler.grabMouse();
    }

    @Override
    public void tick() {
        super.tick();
        long window = minecraft.getWindow().getWindow();
        pressedKeys.clear();
        for (int keyCode = 0; keyCode <= AstraComputerScriptInputPayload.MAX_KEY_CODE; keyCode++) {
            if (GLFW.glfwGetKey(window, keyCode) != GLFW.GLFW_RELEASE) pressedKeys.add(keyCode);
        }
        terminal.updateScriptInput(pressedKeys);
        clearMovementKeys();
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
            minecraft.setScreen(terminal);
            return true;
        }
        if (keyCode >= 0 && keyCode <= AstraComputerScriptInputPayload.MAX_KEY_CODE) {
            pressedKeys.add(keyCode);
            terminal.updateScriptInput(pressedKeys);
        }
        if (keyCode == GLFW.GLFW_KEY_C && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            PacketDistributor.sendToServer(new AstraComputerCancelScriptPayload(terminal.menuId()));
        }
        return true;
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (pressedKeys.remove(keyCode)) terminal.updateScriptInput(pressedKeys);
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return true;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    public static void applyScriptScreen(AstraComputerScriptScreenPayload payload) {
        var minecraft = net.minecraft.client.Minecraft.getInstance();
        if (minecraft.screen instanceof AstraComputerScreen screen
                && screen.menuId() == payload.menuId() && payload.hidden()) {
            screen.hideScreen();
        } else if (minecraft.screen instanceof AstraComputerScreen screen
                && screen.menuId() == payload.menuId() && !payload.hidden()) {
            screen.showScreen();
        } else if (minecraft.screen instanceof AstraComputerControlScreen screen
                && screen.terminal().menuId() == payload.menuId() && !payload.hidden()) {
            minecraft.setScreen(screen.terminal());
        }
    }

    public AstraComputerScreen terminal() {
        return terminal;
    }

    private void clearMovementKeys() {
        minecraft.options.keyUp.setDown(false);
        minecraft.options.keyDown.setDown(false);
        minecraft.options.keyLeft.setDown(false);
        minecraft.options.keyRight.setDown(false);
        minecraft.options.keyJump.setDown(false);
        minecraft.options.keyShift.setDown(false);
        minecraft.options.keySprint.setDown(false);
        minecraft.options.keyInventory.setDown(false);
    }

    public void receive(AstraComputerOutputPayload payload) {
        terminal.receive(payload);
    }

    @Override
    public void removed() {
        terminal.clearScriptInput();
        super.removed();
    }
}
