package com.encdata.astronautics.client.screens;

import com.mojang.blaze3d.platform.InputConstants;
import com.encdata.astronautics.api.astra.AstraComputerStorageService;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import com.encdata.astronautics.api.astra.client.AstraComputerApplicationClient;
import com.encdata.astronautics.api.astra.client.AstraComputerApplicationClientRegistry;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerMenu;
import com.encdata.astronautics.network.AstraComputerApplicationInputPayload;
import com.encdata.astronautics.network.AstraComputerApplicationPayload;
import com.encdata.astronautics.network.AstraComputerCommandPayload;
import com.encdata.astronautics.network.AstraComputerCompletionPayload;
import com.encdata.astronautics.network.AstraComputerCompletionRequestPayload;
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
import net.minecraft.client.Minecraft;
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
    private static final int MIN_WINDOW_WIDTH = 300;
    private static final int MIN_WINDOW_HEIGHT = 220;
    private static final int WINDOW_MARGIN = 24;
    private static final int TERMINAL_TOP = 25;
    private static final int TERMINAL_BOTTOM = 37;
    private static final int SCROLLBAR_WIDTH = 8;
    private static int rememberedWindowWidth;
    private static int rememberedWindowHeight;
    private static int rememberedWindowLeft;
    private static int rememberedWindowTop;
    private static boolean hasRememberedWindowPosition;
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
    private final List<String> wrappedPlainText = new ArrayList<>();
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
    private long nextApplicationInputSequence;
    private String pendingInput = "";
    private List<String> completionCandidates = List.of();
    private String completionRequestLine = "";
    private int completionRequestCursor;
    private int completionIndex = -1;
    private String usageHintInput;
    private String cachedUsageHint;
    private boolean resizing;
    private double resizeStartX;
    private double resizeStartY;
    private int resizeStartWidth;
    private int resizeStartHeight;
    private boolean draggingWindow;
    private double windowDragStartX;
    private double windowDragStartY;
    private int windowDragStartLeft;
    private int windowDragStartTop;
    private boolean draggingScrollbar;
    private boolean selectingText;
    private TextPosition selectionStart;
    private TextPosition selectionEnd;

    public AstraComputerScreen(AstraComputerMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
        imageWidth = rememberedWindowWidth > 0 ? rememberedWindowWidth : 640;
        imageHeight = rememberedWindowHeight > 0 ? rememberedWindowHeight : 400;
        terminalText.add(Component.translatable("gui.astronautics.astra_computer.welcome").getString());
        terminalText.add(Component.translatable("gui.astronautics.astra_computer.help_hint").getString());
    }

    @Override
    protected void init() {
        int availableWidth = Math.max(1, width - WINDOW_MARGIN);
        int availableHeight = Math.max(1, height - WINDOW_MARGIN);
        int minimumWidth = Math.min(MIN_WINDOW_WIDTH, availableWidth);
        int minimumHeight = Math.min(MIN_WINDOW_HEIGHT, availableHeight);
        imageWidth = Math.clamp(imageWidth, minimumWidth, availableWidth);
        imageHeight = Math.clamp(imageHeight, minimumHeight, availableHeight);
        rememberedWindowWidth = imageWidth;
        rememberedWindowHeight = imageHeight;
        super.init();
        int horizontalMargin = Math.min(WINDOW_MARGIN / 2, Math.max(0, (width - imageWidth) / 2));
        int verticalMargin = Math.min(WINDOW_MARGIN / 2, Math.max(0, (height - imageHeight) / 2));
        int defaultLeft = (width - imageWidth) / 2;
        int defaultTop = (height - imageHeight) / 2;
        leftPos = Math.clamp(hasRememberedWindowPosition ? rememberedWindowLeft : defaultLeft,
                horizontalMargin, Math.max(horizontalMargin, width - imageWidth - horizontalMargin));
        topPos = Math.clamp(hasRememberedWindowPosition ? rememberedWindowTop : defaultTop,
                verticalMargin, Math.max(verticalMargin, height - imageHeight - verticalMargin));
        rememberedWindowLeft = leftPos;
        rememberedWindowTop = topPos;
        hasRememberedWindowPosition = true;
        commandInput = new EditBox(font, leftPos + 11, topPos + imageHeight - 27,
                imageWidth - 34, 12, Component.empty());
        commandInput.setBordered(false);
        commandInput.setMaxLength(512);
        commandInput.setTextColor(BLACK_SCREEN.text());
        commandInput.setValue(pendingInput);
        pendingInput = "";
        addRenderableWidget(commandInput);
        setInitialFocus(commandInput);
        if (applicationId != null && applicationClient == null) openApplicationClient();
        rebuildWrappedText();
        updateInputPosition();
        PacketDistributor.sendToServer(new AstraComputerStateRequestPayload(menu.containerId));
    }

    @Override
    public void resize(Minecraft minecraft, int width, int height) {
        pendingInput = commandInput == null ? pendingInput : commandInput.getValue();
        super.resize(minecraft, width, height);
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
        int visible = visibleTerminalLines();
        int start = firstVisibleLine();
        for (int row = 0; row < visible; row++) {
            int lineIndex = start + row;
            if (lineIndex >= wrappedText.size()) break;
            int lineY = TERMINAL_TOP + row * font.lineHeight;
            drawSelection(graphics, lineIndex, lineY);
            graphics.drawString(font, wrappedText.get(lineIndex), 11, lineY,
                    isLineSelected(lineIndex) ? 0xFFFFFFFF : BLACK_SCREEN.text(), false);
        }
        graphics.drawString(font, Component.literal(promptText()), 11,
                imageHeight - 26, BLACK_SCREEN.text(), false);
        String hint = usageHint();
        if (!hint.isEmpty()) {
            FormattedCharSequence hintText = font.split(
                    Component.literal(hint), Math.max(1, imageWidth - 24)).getFirst();
            graphics.drawString(font, hintText, 11, imageHeight - 39, 0xFF777777, false);
        }
        drawScrollbar(graphics, visible);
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
        if (keyCode == GLFW.GLFW_KEY_TAB && commandInput.isFocused()) {
            completeCommand();
            return true;
        }
        clearCompletionCycle();
        if (keyCode == GLFW.GLFW_KEY_C && (modifiers & GLFW.GLFW_MOD_CONTROL) != 0) {
            String selection = selectedText();
            if (!selection.isEmpty()) {
                minecraft.keyboardHandler.setClipboard(selection);
                return true;
            }
        }
        if (commandInput.isFocused()
                && minecraft.options.keyInventory.isActiveAndMatches(InputConstants.getKey(keyCode, scanCode))) {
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
        clearCompletionCycle();
        return applicationClient != null && applicationClient.charTyped(codePoint, modifiers)
                || super.charTyped(codePoint, modifiers);
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (hiddenForScript) return true;
        if (applicationClient != null && applicationClient.mouseClicked(mouseX, mouseY, button)) return true;
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && isResizeHandle(mouseX, mouseY)) {
            resizing = true;
            resizeStartX = mouseX;
            resizeStartY = mouseY;
            resizeStartWidth = imageWidth;
            resizeStartHeight = imageHeight;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && isTitleBar(mouseX, mouseY)) {
            draggingWindow = true;
            windowDragStartX = mouseX;
            windowDragStartY = mouseY;
            windowDragStartLeft = leftPos;
            windowDragStartTop = topPos;
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && inTerminalArea(mouseX, mouseY)) {
            if (isScrollbarArea(mouseX, mouseY) && maxScrollOffset() > 0) {
                draggingScrollbar = true;
                scrollFromMouse(mouseY);
                return true;
            }
            selectingText = true;
            selectionStart = textPosition(mouseX, mouseY);
            selectionEnd = selectionStart;
            if (commandInput != null) commandInput.setFocused(false);
            setFocused(null);
            return true;
        }
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (hiddenForScript) return true;
        if (applicationClient != null && applicationClient.mouseReleased(mouseX, mouseY, button)) return true;
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            resizing = false;
            draggingWindow = false;
            draggingScrollbar = false;
            selectingText = false;
        }
        return super.mouseReleased(mouseX, mouseY, button);
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (hiddenForScript) return true;
        if (applicationClient != null
                && applicationClient.mouseDragged(mouseX, mouseY, button, dragX, dragY)) return true;
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && resizing) {
            resizeWindow(mouseX, mouseY);
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && draggingWindow) {
            moveWindow(mouseX, mouseY);
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && draggingScrollbar) {
            scrollFromMouse(mouseY);
            return true;
        }
        if (button == GLFW.GLFW_MOUSE_BUTTON_LEFT && selectingText) {
            selectionEnd = textPosition(mouseX, mouseY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (hiddenForScript) return true;
        if (applicationClient != null
                && applicationClient.mouseScrolled(mouseX, mouseY, scrollX, scrollY)) return true;
        if (inTerminalArea(mouseX, mouseY)) {
            int lines = Math.max(1, (int) Math.ceil(Math.abs(scrollY) * 3.0));
            scrollOffset = Math.clamp(scrollOffset + (scrollY > 0.0 ? lines : -lines),
                    0, maxScrollOffset());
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
        boolean wasAtBottom = scrollOffset == 0;
        rebuildWrappedText();
        scrollOffset = wasAtBottom ? 0 : Math.clamp(scrollOffset, 0, maxScrollOffset());
        selectionStart = null;
        selectionEnd = null;
        updateInputPosition();
    }

    public void receiveCompletion(AstraComputerCompletionPayload payload) {
        if (payload.menuId() != menu.containerId || !payload.commandLine().equals(completionRequestLine)
                || payload.cursor() != completionRequestCursor || commandInput == null
                || !commandInput.getValue().equals(payload.commandLine())
                || commandInput.getCursorPosition() != payload.cursor()) return;
        completionCandidates = payload.candidates();
        completionIndex = completionCandidates.isEmpty() ? -1 : 0;
        if (completionIndex >= 0) {
            commandInput.setValue(completionCandidates.getFirst());
            commandInput.moveCursorToEnd(false);
        }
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
        else applicationClient.update(applicationState.copy(), payload.snapshot(),
                payload.sourcePlayer(), payload.inputSequence());
    }

    public long sendApplicationInput(String action, CompoundTag input) {
        if (applicationId == null) return -1L;
        long sequence = ++nextApplicationInputSequence;
        PacketDistributor.sendToServer(new AstraComputerApplicationInputPayload(
                menu.containerId, applicationId, action, input, sequence));
        return sequence;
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

    private void completeCommand() {
        String commandLine = commandInput.getValue();
        if (completionIndex >= 0 && completionCandidates.contains(commandLine)) {
            completionIndex = (completionIndex + 1) % completionCandidates.size();
            commandInput.setValue(completionCandidates.get(completionIndex));
            commandInput.moveCursorToEnd(false);
            return;
        }
        completionCandidates = List.of();
        completionIndex = -1;
        completionRequestLine = commandLine;
        completionRequestCursor = commandInput.getCursorPosition();
        PacketDistributor.sendToServer(new AstraComputerCompletionRequestPayload(
                menu.containerId, completionRequestLine, completionRequestCursor));
    }

    private void clearCompletionCycle() {
        completionCandidates = List.of();
        completionIndex = -1;
    }

    private String usageHint() {
        String input = commandInput == null ? "" : commandInput.getValue().stripLeading();
        if (input.equals(usageHintInput)) return cachedUsageHint;
        usageHintInput = input;
        cachedUsageHint = findUsageHint(input);
        return cachedUsageHint;
    }

    private String findUsageHint(String input) {
        if (input.isBlank()) return "";
        int separator = input.indexOf(' ');
        String name = separator < 0 ? input : input.substring(0, separator);
        List<AstronauticsAstraApi.RegisteredCommand> commands = AstronauticsAstraApi.commandsNamed(name);
        List<AstronauticsAstraApi.RegisteredApplication> applications =
                AstronauticsAstraApi.applicationsNamed(name);
        if (!commands.isEmpty() || !applications.isEmpty()) {
            List<String> usages = new ArrayList<>();
            commands.forEach(command -> usages.add(command.command().usage()));
            applications.forEach(application -> usages.add(application.application().usage()));
            return String.join("  ", usages);
        }
        if (separator < 0) {
            List<String> matches = new ArrayList<>();
            AstronauticsAstraApi.commands().stream()
                    .filter(command -> command.id().getPath().startsWith(name)
                            || command.command().aliases().stream().anyMatch(alias -> alias.startsWith(name)))
                    .limit(3).forEach(command -> matches.add(command.command().usage()));
            AstronauticsAstraApi.applications().stream()
                    .filter(application -> application.id().getPath().startsWith(name))
                    .limit(3).forEach(application -> matches.add(application.application().usage()));
            if (!matches.isEmpty()) return "tab  " + String.join("  ", matches);
        }
        return "";
    }

    private void updateInputPosition() {
        int promptWidth = font.width(promptText());
        commandInput.setX(Math.min(leftPos + imageWidth - 13, leftPos + 11 + promptWidth));
        commandInput.setY(topPos + imageHeight - 27);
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
        wrappedPlainText.clear();
        int width = Math.max(1, imageWidth - 22 - SCROLLBAR_WIDTH);
        for (String line : terminalText) {
            List<FormattedCharSequence> wrapped = font.split(Component.literal(line.isEmpty() ? " " : line), width);
            wrappedText.addAll(wrapped);
            for (FormattedCharSequence sequence : wrapped) wrappedPlainText.add(plainText(sequence));
        }
        if (commandInput != null) updateInputPosition();
    }

    private static String plainText(FormattedCharSequence sequence) {
        StringBuilder output = new StringBuilder();
        sequence.accept((index, style, codePoint) -> {
            output.appendCodePoint(codePoint);
            return true;
        });
        return output.toString();
    }

    private int visibleTerminalLines() {
        return Math.max(1, (imageHeight - TERMINAL_TOP - TERMINAL_BOTTOM) / font.lineHeight);
    }

    private int maxScrollOffset() {
        return Math.max(0, wrappedText.size() - visibleTerminalLines());
    }

    private int firstVisibleLine() {
        return Math.max(0, wrappedText.size() - visibleTerminalLines() - scrollOffset);
    }

    private void drawSelection(GuiGraphics graphics, int lineIndex, int lineY) {
        if (selectionStart == null || selectionEnd == null) return;
        TextPosition start = selectionStart.compareTo(selectionEnd) <= 0 ? selectionStart : selectionEnd;
        TextPosition end = selectionStart.compareTo(selectionEnd) <= 0 ? selectionEnd : selectionStart;
        if (lineIndex < start.line() || lineIndex > end.line()) return;
        String line = wrappedPlainText.get(lineIndex);
        int startColumn = lineIndex == start.line() ? Math.min(start.column(), line.length()) : 0;
        int endColumn = lineIndex == end.line() ? Math.min(end.column(), line.length()) : line.length();
        if (endColumn <= startColumn) return;
        int x = 11 + font.width(line.substring(0, startColumn));
        int right = 11 + font.width(line.substring(0, endColumn));
        graphics.fill(x, lineY, Math.max(x + 1, right), lineY + font.lineHeight, 0xFF315B78);
    }

    private boolean isLineSelected(int lineIndex) {
        if (selectionStart == null || selectionEnd == null || selectionStart.equals(selectionEnd)) return false;
        TextPosition start = selectionStart.compareTo(selectionEnd) <= 0 ? selectionStart : selectionEnd;
        TextPosition end = selectionStart.compareTo(selectionEnd) <= 0 ? selectionEnd : selectionStart;
        return lineIndex >= start.line() && lineIndex <= end.line();
    }

    private String selectedText() {
        if (selectionStart == null || selectionEnd == null || selectionStart.equals(selectionEnd)) return "";
        TextPosition start = selectionStart.compareTo(selectionEnd) <= 0 ? selectionStart : selectionEnd;
        TextPosition end = selectionStart.compareTo(selectionEnd) <= 0 ? selectionEnd : selectionStart;
        StringBuilder selected = new StringBuilder();
        for (int lineIndex = start.line(); lineIndex <= end.line() && lineIndex < wrappedPlainText.size(); lineIndex++) {
            if (!selected.isEmpty()) selected.append('\n');
            String line = wrappedPlainText.get(lineIndex);
            int from = lineIndex == start.line() ? Math.min(start.column(), line.length()) : 0;
            int to = lineIndex == end.line() ? Math.min(end.column(), line.length()) : line.length();
            selected.append(line, from, Math.max(from, to));
        }
        return selected.toString();
    }

    private TextPosition textPosition(double mouseX, double mouseY) {
        int row = Math.clamp((int) ((mouseY - topPos - TERMINAL_TOP) / font.lineHeight),
                0, visibleTerminalLines() - 1);
        int lineIndex = Math.min(wrappedPlainText.size(), firstVisibleLine() + row);
        if (lineIndex >= wrappedPlainText.size()) return new TextPosition(lineIndex, 0);
        String line = wrappedPlainText.get(lineIndex);
        double targetWidth = mouseX - leftPos - 11.0;
        int offset = 0;
        while (offset < line.length()) {
            int next = Character.offsetByCodePoints(line, offset, 1);
            if (font.width(line.substring(0, next)) > targetWidth) break;
            offset = next;
        }
        return new TextPosition(lineIndex, offset);
    }

    private boolean inTerminalArea(double mouseX, double mouseY) {
        return applicationClient == null && mouseX >= leftPos + 8 && mouseX < leftPos + imageWidth - 12
                && mouseY >= topPos + TERMINAL_TOP
                && mouseY < topPos + imageHeight - TERMINAL_BOTTOM;
    }

    private boolean isScrollbarArea(double mouseX, double mouseY) {
        return mouseX >= leftPos + imageWidth - 19 && mouseX < leftPos + imageWidth - 8
                && mouseY >= topPos + TERMINAL_TOP && mouseY < topPos + imageHeight - TERMINAL_BOTTOM;
    }

    private boolean isResizeHandle(double mouseX, double mouseY) {
        return mouseX >= leftPos + imageWidth - 16 && mouseX < leftPos + imageWidth
                && mouseY >= topPos + imageHeight - 16 && mouseY < topPos + imageHeight;
    }

    private boolean isTitleBar(double mouseX, double mouseY) {
        return mouseX >= leftPos + 4 && mouseX < leftPos + imageWidth - 16
                && mouseY >= topPos + 4 && mouseY < topPos + 19;
    }

    private void moveWindow(double mouseX, double mouseY) {
        int horizontalMargin = Math.min(WINDOW_MARGIN / 2, Math.max(0, (width - imageWidth) / 2));
        int verticalMargin = Math.min(WINDOW_MARGIN / 2, Math.max(0, (height - imageHeight) / 2));
        leftPos = Math.clamp((int) Math.round(windowDragStartLeft + mouseX - windowDragStartX),
                horizontalMargin, Math.max(horizontalMargin, width - imageWidth - horizontalMargin));
        topPos = Math.clamp((int) Math.round(windowDragStartTop + mouseY - windowDragStartY),
                verticalMargin, Math.max(verticalMargin, height - imageHeight - verticalMargin));
        rememberedWindowLeft = leftPos;
        rememberedWindowTop = topPos;
        updateInputPosition();
    }

    private void resizeWindow(double mouseX, double mouseY) {
        int maximumWidth = Math.max(1, width - WINDOW_MARGIN - leftPos);
        int maximumHeight = Math.max(1, height - WINDOW_MARGIN - topPos);
        imageWidth = Math.clamp((int) Math.round(resizeStartWidth + mouseX - resizeStartX),
                Math.min(MIN_WINDOW_WIDTH, maximumWidth), maximumWidth);
        imageHeight = Math.clamp((int) Math.round(resizeStartHeight + mouseY - resizeStartY),
                Math.min(MIN_WINDOW_HEIGHT, maximumHeight), maximumHeight);
        rememberedWindowWidth = imageWidth;
        rememberedWindowHeight = imageHeight;
        rebuildWrappedText();
        scrollOffset = Math.clamp(scrollOffset, 0, maxScrollOffset());
        updateInputPosition();
    }

    private void drawScrollbar(GuiGraphics graphics, int visibleLines) {
        int maximum = maxScrollOffset();
        if (maximum <= 0) return;
        int trackY = TERMINAL_TOP;
        int trackHeight = visibleLines * font.lineHeight;
        int thumbHeight = Math.max(12, trackHeight * visibleLines / wrappedText.size());
        int thumbTravel = Math.max(0, trackHeight - thumbHeight);
        int thumbY = trackY + (maximum == 0 ? 0 : thumbTravel * scrollOffset / maximum);
        int x = imageWidth - 16;
        graphics.fill(x, trackY, x + 4, trackY + trackHeight, 0xFF292929);
        graphics.fill(x, thumbY, x + 4, thumbY + thumbHeight, 0xFF747474);
    }

    private void scrollFromMouse(double mouseY) {
        int visibleLines = visibleTerminalLines();
        int trackHeight = visibleLines * font.lineHeight;
        int thumbHeight = Math.max(12, trackHeight * visibleLines / Math.max(1, wrappedText.size()));
        int thumbTravel = Math.max(0, trackHeight - thumbHeight);
        if (thumbTravel == 0) return;
        double trackStart = topPos + TERMINAL_TOP;
        double progress = (mouseY - trackStart - thumbHeight * 0.5) / thumbTravel;
        scrollOffset = Math.clamp((int) Math.round(Math.clamp(progress, 0.0, 1.0) * maxScrollOffset()),
                0, maxScrollOffset());
    }

    private record TextPosition(int line, int column) implements Comparable<TextPosition> {
        @Override
        public int compareTo(TextPosition other) {
            int lineOrder = Integer.compare(line, other.line);
            return lineOrder == 0 ? Integer.compare(column, other.column) : lineOrder;
        }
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
