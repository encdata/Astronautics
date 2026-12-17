package com.encdata.astronautics.client.screens;

import com.mojang.blaze3d.platform.InputConstants;
import com.encdata.astronautics.api.astra.AstraComputerStorageService;
import com.encdata.astronautics.api.astra.client.AstraComputerApplicationClient;
import com.encdata.astronautics.api.astra.client.AstraComputerApplicationClientRegistry;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerMenu;
import com.encdata.astronautics.network.AstraComputerApplicationInputPayload;
import com.encdata.astronautics.network.AstraComputerApplicationPayload;
import com.encdata.astronautics.network.AstraComputerCommandPayload;
import com.encdata.astronautics.network.AstraComputerCancelScriptPayload;
import com.encdata.astronautics.network.AstraComputerOutputPayload;
import com.encdata.astronautics.network.AstraComputerScriptInputPayload;
import com.encdata.astronautics.network.AstraComputerStateRequestPayload;
import com.encdata.panelworks.client.gui.GuiRenderer;
import com.encdata.panelworks.client.gui.GuiTheme;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.FormattedCharSequence;
import net.minecraft.world.entity.player.Inventory;
import net.neoforged.neoforge.network.PacketDistributor;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public final class AstraComputerScreen extends AbstractContainerScreen<AstraComputerMenu> {
    private static final int MAX_TERMINAL_LINES = 256;
    private static final int VISIBLE_TERMINAL_LINES = 12;
    private static final GuiTheme BLACK_SCREEN = GuiTheme.builder(GuiTheme.MINECRAFT)
            .outerBorder(0xFF303030)
            .windowFace(0xFF111111)
            .windowHighlight(0xFF454545)
            .windowShadow(0xFF080808)
            .windowOutline(0xFF000000)
            .panelBorder(0xFF050505)
            .panelFace(0xFF000000)
            .text(0xFFB8B8B8)
            .build();
    private final List<String> terminalText = new ArrayList<>();
    private final List<FormattedCharSequence> wrappedText = new ArrayList<>();
    private final List<String> commandHistory = new ArrayList<>();
    private EditBox commandInput;
    private AstraComputerApplicationClient applicationClient;
    private ResourceLocation applicationId;
    private CompoundTag applicationState = new CompoundTag();
    private int historyIndex;
    private int scrollOffset;
    private boolean scriptRunning;
    private boolean hiddenForScript;
    private boolean scriptHideDismissed;
    private List<Integer> lastScriptKeys = List.of();
    private int scriptInputHeartbeat;

    public AstraComputerScreen(AstraComputerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = 256;
        imageHeight = 166;
        terminalText.add(Component.translatable("gui.astronautics.astra_computer.welcome").getString());
        terminalText.add(Component.translatable("gui.astronautics.astra_computer.help_hint").getString());
    }

    @Override
    protected void init() {
        super.init();
        commandInput = new EditBox(font, leftPos + 11, topPos + 25, imageWidth - 22, 12, Component.empty());
        commandInput.setBordered(false);
        commandInput.setMaxLength(512);
        commandInput.setTextColor(BLACK_SCREEN.text());
        addRenderableWidget(commandInput);
        setInitialFocus(commandInput);
        if (applicationId != null) openApplicationClient();
        rebuildWrappedText();
        updateInputPosition();
        PacketDistributor.sendToServer(new AstraComputerStateRequestPayload(menu.containerId));
    }

    @Override
    protected void renderBg(GuiGraphics graphics, float partialTick, int mouseX, int mouseY) {
        GuiRenderer.renderWindow(graphics, leftPos, topPos, imageWidth, imageHeight, BLACK_SCREEN);
        GuiRenderer.renderMachinePanel(graphics, leftPos + 7, topPos + 19,
                imageWidth - 14, imageHeight - 26, BLACK_SCREEN);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        if (!hiddenForScript) super.render(graphics, mouseX, mouseY, partialTick);
    }

    public void tickScriptInput() {
        if (!scriptRunning) return;

        Set<Integer> keysDown = new HashSet<>();
        long window = minecraft.getWindow().getWindow();
        for (int keyCode = 0; keyCode <= AstraComputerScriptInputPayload.MAX_KEY_CODE; keyCode++) {
            if (GLFW.glfwGetKey(window, keyCode) != GLFW.GLFW_RELEASE) keysDown.add(keyCode);
        }
        updateScriptInput(keysDown);
        clearMovementKeys();
    }

    void updateScriptInput(Set<Integer> keysDown) {
        List<Integer> keys = keysDown.stream().sorted().toList();
        if (!keys.equals(lastScriptKeys) || ++scriptInputHeartbeat >= 10) {
            sendScriptInput(keys);
            lastScriptKeys = List.copyOf(keys);
            scriptInputHeartbeat = 0;
        }
    }

    @Override
    public void removed() {
        clearScriptInput();
        super.removed();
    }

    void clearScriptInput() {
        sendScriptInput(List.of());
        lastScriptKeys = List.of();
        scriptInputHeartbeat = 0;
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

    @Override
    protected void renderLabels(GuiGraphics graphics, int mouseX, int mouseY) {
        if (applicationClient != null) {
            applicationClient.render(graphics, mouseX, mouseY, 0.0F);
            return;
        }
        graphics.drawString(font, title, 9, 8, BLACK_SCREEN.text(), false);
        int visible = Math.min(VISIBLE_TERMINAL_LINES, wrappedText.size());
        int start = Math.max(0, wrappedText.size() - visible - scrollOffset);
        for (int line = 0; line < visible; line++) {
            graphics.drawString(font, wrappedText.get(start + line), 11,
                    25 + line * font.lineHeight, BLACK_SCREEN.text(), false);
        }
        graphics.drawString(font, Component.literal(promptText()), 11,
                25 + visible * font.lineHeight, BLACK_SCREEN.text(), false);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (applicationClient != null && applicationClient.keyPressed(keyCode, scanCode, modifiers)) return true;
        if (hiddenForScript) {
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                dismissHiddenScreen();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_C && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
                PacketDistributor.sendToServer(new AstraComputerCancelScriptPayload(menu.containerId));
            }
            return true;
        }
        if (scriptRunning && keyCode == GLFW.GLFW_KEY_C
                && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            PacketDistributor.sendToServer(new AstraComputerCancelScriptPayload(menu.containerId));
            return true;
        }
        if (scriptRunning && keyCode != GLFW.GLFW_KEY_ESCAPE) return true;
        if (commandInput.isFocused()
                && minecraft.options.keyInventory.isActiveAndMatches(InputConstants.getKey(keyCode, scanCode))) {
            return true;
        }
        if (commandInput.isFocused() && keyCode == GLFW.GLFW_KEY_C
                && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            commandInput.setValue("");
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            submitCommand();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_UP && !commandHistory.isEmpty()) {
            historyIndex = Math.max(0, historyIndex - 1);
            commandInput.setValue(commandHistory.get(historyIndex));
            commandInput.moveCursorToEnd(false);
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_DOWN && !commandHistory.isEmpty()) {
            historyIndex = Math.min(commandHistory.size(), historyIndex + 1);
            commandInput.setValue(historyIndex == commandHistory.size() ? "" : commandHistory.get(historyIndex));
            commandInput.moveCursorToEnd(false);
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean keyReleased(int keyCode, int scanCode, int modifiers) {
        if (hiddenForScript || scriptRunning && keyCode != GLFW.GLFW_KEY_ESCAPE) return true;
        return super.keyReleased(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        return applicationClient != null && applicationClient.charTyped(codePoint, modifiers)
                || super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (hiddenForScript) return true;
        return applicationClient != null && applicationClient.mouseClicked(mouseX, mouseY, button)
                || super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (hiddenForScript) return true;
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (hiddenForScript) return true;
        if (applicationClient != null
                && applicationClient.mouseScrolled(mouseX, mouseY, scrollX, scrollY)) return true;
        if (mouseX >= leftPos + 7 && mouseX < leftPos + imageWidth - 7
                && mouseY >= topPos + 19 && mouseY < topPos + imageHeight - 28) {
            scrollOffset = Math.clamp(scrollOffset + (int) Math.signum(scrollY),
                    0, Math.max(0, wrappedText.size() - VISIBLE_TERMINAL_LINES));
            updateInputPosition();
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    public void receive(AstraComputerOutputPayload payload) {
        if (payload.menuId() != menu.containerId) return;
        menu.setWorkingDirectory(payload.workingDirectory());
        terminalText.clear();
        terminalText.addAll(payload.terminalLines());
        commandHistory.clear();
        commandHistory.addAll(payload.commandHistory());
        boolean wasScriptRunning = scriptRunning;
        scriptRunning = payload.scriptRunning();
        if (!wasScriptRunning && scriptRunning) scriptHideDismissed = false;
        if (wasScriptRunning && !scriptRunning) {
            scriptHideDismissed = false;
            if (hiddenForScript) showScreen();
        }
        commandInput.setEditable(!scriptRunning);
        historyIndex = commandHistory.size();
        rebuildWrappedText();
        scrollOffset = 0;
        updateInputPosition();
    }

    public int menuId() {
        return menu.containerId;
    }

    public boolean scriptRunning() {
        return scriptRunning;
    }

    public void hideScreen() {
        if (minecraft.screen != this || scriptHideDismissed) return;
        hiddenForScript = true;
        commandInput.setFocused(false);
        minecraft.mouseHandler.grabMouse();
        clearMovementKeys();
    }

    public void showScreen() {
        scriptHideDismissed = false;
        hiddenForScript = false;
        if (minecraft.mouseHandler.isMouseGrabbed()) minecraft.mouseHandler.releaseMouse();
        setFocused(commandInput);
    }

    private void dismissHiddenScreen() {
        scriptHideDismissed = true;
        hiddenForScript = false;
        if (minecraft.mouseHandler.isMouseGrabbed()) minecraft.mouseHandler.releaseMouse();
        setFocused(commandInput);
    }

    public boolean hiddenForScript() {
        return hiddenForScript;
    }

    public void receiveApplication(AstraComputerApplicationPayload payload) {
        if (payload.menuId() != menu.containerId) return;
        if (payload.close()) {
            applicationClient = null;
            applicationId = null;
            applicationState = new CompoundTag();
            commandInput.visible = true;
            setFocused(commandInput);
            return;
        }
        boolean newApplication = !payload.applicationId().equals(applicationId);
        applicationId = payload.applicationId();
        applicationState = payload.state().copy();
        commandInput.visible = false;
        if (applicationClient == null || newApplication) openApplicationClient();
        else applicationClient.update(applicationState.copy(), payload.snapshot());
    }

    public void sendApplicationInput(String action, CompoundTag input) {
        if (applicationId == null) return;
        PacketDistributor.sendToServer(new AstraComputerApplicationInputPayload(
                menu.containerId, applicationId, action, input));
    }

    private void sendScriptInput(List<Integer> keys) {
        PacketDistributor.sendToServer(new AstraComputerScriptInputPayload(menu.containerId, keys));
    }

    private void openApplicationClient() {
        applicationClient = AstraComputerApplicationClientRegistry.create(applicationId, this, applicationState);
        if (applicationClient == null) {
            applicationId = null;
            commandInput.visible = true;
            appendOutput("application ui is not available");
            rebuildWrappedText();
            return;
        }
        commandInput.visible = false;
    }

    private void submitCommand() {
        if (scriptRunning) return;
        String command = commandInput.getValue().trim();
        if (command.isEmpty()) return;
        if (commandHistory.isEmpty() || !commandHistory.getLast().equals(command)) {
            commandHistory.add(command);
            if (commandHistory.size() > 100) commandHistory.removeFirst();
        }
        historyIndex = commandHistory.size();
        appendOutput(promptPrefix() + command);
        rebuildWrappedText();
        scrollOffset = 0;
        updateInputPosition();
        commandInput.setValue("");
        PacketDistributor.sendToServer(new AstraComputerCommandPayload(menu.containerId, command));
    }

    private String promptPrefix() {
        return AstraComputerStorageService.promptPrefix(menu.workingDirectory());
    }

    private String promptText() {
        return scriptRunning ? promptPrefix() + " running  ctrl+c to stop" : promptPrefix();
    }

    private void updateInputPosition() {
        int visible = Math.min(VISIBLE_TERMINAL_LINES, wrappedText.size());
        int promptWidth = font.width(promptText());
        commandInput.setX(leftPos + 11 + promptWidth);
        commandInput.setY(topPos + 25 + visible * font.lineHeight);
        commandInput.setWidth(Math.max(1, imageWidth - 22 - promptWidth));
    }

    private void appendOutput(String text) {
        for (String line : text.split("\\R", -1)) terminalText.add(line);
        if (terminalText.size() > MAX_TERMINAL_LINES) {
            terminalText.subList(0, terminalText.size() - MAX_TERMINAL_LINES).clear();
        }
    }

    private void rebuildWrappedText() {
        wrappedText.clear();
        int width = imageWidth - 22;
        for (String line : terminalText) {
            List<FormattedCharSequence> wrapped = font.split(Component.literal(line.isEmpty() ? " " : line), width);
            wrappedText.addAll(wrapped);
        }
        if (commandInput != null) updateInputPosition();
    }

    public Font applicationFont() {
        return font;
    }

    public int applicationWidth() {
        return imageWidth;
    }

    public int applicationHeight() {
        return imageHeight;
    }

    public int applicationLeft() {
        return leftPos;
    }

    public int applicationTop() {
        return topPos;
    }

    public int applicationTicks() {
        return minecraft.gui.getGuiTicks();
    }
}
