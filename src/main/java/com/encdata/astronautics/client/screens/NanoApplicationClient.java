package com.encdata.astronautics.client.screens;

import com.encdata.astronautics.api.astra.client.AstraComputerApplicationClient;
import net.minecraft.client.StringSplitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.Whence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class NanoApplicationClient implements AstraComputerApplicationClient {
    private static final String CONTENTS = "contents";
    private final AstraComputerScreen screen;
    private String path;
    private MultilineTextField editor;
    private int editorWidth;
    private String savedContents;
    private String status = "ctrl o save    ctrl x exit";
    private boolean exitConfirm;
    private boolean exitAfterSave;
    private boolean closing;
    private boolean filenamePrompt;
    private String filenameInput = "";
    private int scrollOffset;
    private int selectionAnchor;
    private boolean followCursor = true;
    private boolean selectingText;
    private boolean draggingScrollbar;
    private final Set<Long> pendingInputs = new HashSet<>();

    public NanoApplicationClient(AstraComputerScreen screen, CompoundTag state) {
        this.screen = screen;
        path = state.getString("path");
        savedContents = state.getString(CONTENTS);
        editorWidth = editorTextWidth();
        editor = createEditor(editorWidth, savedContents, state.getInt("cursor"));
        selectionAnchor = editor.cursor();
    }

    @Override
    public void update(CompoundTag state, boolean snapshot) {
        update(state, snapshot, null, -1L);
    }

    @Override
    public void update(CompoundTag state, boolean snapshot, UUID sourcePlayer, long inputSequence) {
        boolean localAcknowledgement = inputSequence >= 0 && sourcePlayer != null
                && Minecraft.getInstance().player != null
                && sourcePlayer.equals(Minecraft.getInstance().player.getUUID())
                && pendingInputs.remove(inputSequence);
        if (snapshot) {
            if (pendingInputs.isEmpty()) {
                editor = createEditor(editorWidth, state.getString(CONTENTS), state.getInt("cursor"));
                selectionAnchor = editor.cursor();
                followCursor = true;
            }
        } else if (localAcknowledgement) {
            if (!state.getString("_error").isEmpty()) {
                editor = createEditor(editorWidth, state.getString(CONTENTS), state.getInt("cursor"));
                selectionAnchor = editor.cursor();
                pendingInputs.clear();
                followCursor = true;
            }
            if (state.getString("action").equals("save") && state.getString("_error").isEmpty()) {
                savedContents = state.getString(CONTENTS);
                path = state.getString("path");
            }
        } else {
            applyUpdate(state);
            followCursor = false;
        }
        String error = state.getString("_error");
        status = error.isEmpty() ? state.getString("status") : error;
        if (status.isEmpty()) status = "ctrl o save    ctrl x exit";
        if (snapshot && state.getString("status").equals("saved")) savedContents = state.getString(CONTENTS);
        if (state.getString("action").equals("save") && error.isEmpty()) {
            savedContents = state.getString(CONTENTS);
            path = state.getString("path");
            if (exitAfterSave) close();
        }
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        resizeEditorIfNeeded();
        graphics.drawString(screen.applicationFont(), path.isEmpty() ? "New Buffer" : path,
                11, 8, 0xFFB8B8B8, false);
        List<FormattedCharSequence> lines = screen.applicationFont().split(
                Component.literal(editor.value().isEmpty() ? " " : editor.value()), editorWidth);
        int visibleLines = visibleLines();
        scrollOffset = Math.clamp(scrollOffset, 0, Math.max(0, lines.size() - visibleLines));
        int[] cursorPosition = cursorPosition(editor.value(), editor.cursor(),
                screen.applicationFont().getSplitter(), editorWidth);
        int cursorLine = cursorPosition[0];
        if (followCursor) {
            if (cursorLine < scrollOffset) scrollOffset = cursorLine;
            if (cursorLine >= scrollOffset + visibleLines) scrollOffset = cursorLine - visibleLines + 1;
            scrollOffset = Math.clamp(scrollOffset, 0, Math.max(0, lines.size() - visibleLines));
            followCursor = false;
        }
        List<int[]> lineRanges = visualLineRanges(editor.value(), screen.applicationFont().getSplitter(),
                editorWidth);
        int[] selection = selectionRange();
        for (int i = 0; i < visibleLines && scrollOffset + i < lines.size(); i++) {
            drawSelection(graphics, scrollOffset + i, 25 + i * screen.applicationFont().lineHeight,
                    lineRanges, selection);
            graphics.drawString(screen.applicationFont(), lines.get(scrollOffset + i), 11,
                    25 + i * screen.applicationFont().lineHeight, 0xFFB8B8B8, false);
        }
        int relativeCursorLine = cursorLine - scrollOffset;
        if (relativeCursorLine >= 0 && relativeCursorLine < visibleLines
                && (screen.applicationTicks() / 6) % 2 == 0) {
            int cursor = Math.clamp(editor.cursor(), cursorPosition[1], cursorPosition[2]);
            int x = 11 + screen.applicationFont().width(
                    editor.value().substring(cursorPosition[1], cursor));
            int y = 25 + relativeCursorLine * screen.applicationFont().lineHeight;
            graphics.fill(x, y, x + 1, y + screen.applicationFont().lineHeight, 0xFFB8B8B8);
        }
        String footer = filenamePrompt ? "File Name to Write: " + filenameInput
                : exitConfirm ? "save changes  y save  n discard  esc cancel" : status;
        graphics.drawString(screen.applicationFont(), footer, 11, screen.applicationHeight() - 16,
                0xFFB8B8B8, false);
        Component characterCount = Component.translatable("gui.multiLineEditBox.character_limit",
                editor.value().length(), 1_048_576);
        graphics.drawString(screen.applicationFont(), characterCount,
                screen.applicationWidth() - 11 - screen.applicationFont().width(characterCount),
                screen.applicationHeight() - 16, 0xFFA0A0A0, false);
        drawScrollbar(graphics, visibleLines, lines.size());
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (closing) return true;
        if (filenamePrompt) {
            if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
                if (!filenameInput.isBlank()) save(filenameInput);
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) {
                filenamePrompt = false;
                exitAfterSave = false;
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_BACKSPACE && !filenameInput.isEmpty()) {
                filenameInput = filenameInput.substring(0, filenameInput.length() - 1);
                return true;
            }
            return true;
        }
        if (exitConfirm) {
            if (keyCode == GLFW.GLFW_KEY_Y) {
                exitAfterSave = true;
                beginFilenamePrompt();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_N) {
                close();
                return true;
            }
            if (keyCode == GLFW.GLFW_KEY_ESCAPE) exitConfirm = false;
            return true;
        }
        if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0 && keyCode == GLFW.GLFW_KEY_O) {
            beginFilenamePrompt();
            return true;
        }
        if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0 && keyCode == GLFW.GLFW_KEY_X) {
            if (isModified()) exitConfirm = true;
            else close();
            return true;
        }
        if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0 && keyCode == GLFW.GLFW_KEY_C) {
            String selected = editor.getSelectedText();
            if (!selected.isEmpty()) Minecraft.getInstance().keyboardHandler.setClipboard(selected);
            return true;
        }
        if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0 && keyCode == GLFW.GLFW_KEY_V) {
            sendInsert(Minecraft.getInstance().keyboardHandler.getClipboard());
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_BACKSPACE || keyCode == GLFW.GLFW_KEY_DELETE) {
            CompoundTag input = new CompoundTag();
            int[] selection = selectionRange();
            int start = selection[0];
            int end = selection[1];
            if (start == end && keyCode == GLFW.GLFW_KEY_BACKSPACE && start > 0) {
                end = start;
                start = Character.offsetByCodePoints(editor.value(), start, -1);
            }
            if (start == end && keyCode == GLFW.GLFW_KEY_DELETE && end < editor.value().length()) {
                end = Character.offsetByCodePoints(editor.value(), end, 1);
            }
            input.putInt("start", start);
            input.putInt("end", end);
            input.putInt("cursor", start);
            editor.setSelecting(false);
            editor.seekCursor(Whence.ABSOLUTE, start);
            editor.deleteText(end - start);
            selectionAnchor = editor.cursor();
            sendInput(keyCode == GLFW.GLFW_KEY_BACKSPACE ? "backspace" : "delete", input);
            followCursor = true;
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_ENTER || keyCode == GLFW.GLFW_KEY_KP_ENTER) {
            sendInsert("\n");
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_TAB) {
            sendInsert("    ");
            return true;
        }
        int previousCursor = editor.cursor();
        boolean hadSelection = editor.hasSelection();
        if (editor.keyPressed(keyCode)) {
            if ((modifiers & GLFW.GLFW_MOD_CONTROL) != 0 && keyCode == GLFW.GLFW_KEY_A) {
                selectionAnchor = 0;
            } else if ((modifiers & GLFW.GLFW_MOD_SHIFT) == 0) {
                selectionAnchor = editor.cursor();
            } else if (!hadSelection) {
                selectionAnchor = previousCursor;
            }
            CompoundTag input = new CompoundTag();
            input.putInt("cursor", editor.cursor());
            sendInput("cursor", input);
            followCursor = true;
            return true;
        }
        return false;
    }

    @Override
    public boolean charTyped(char codePoint, int modifiers) {
        if (exitConfirm || closing) return true;
        if (filenamePrompt) {
            if (!Character.isISOControl(codePoint)) filenameInput += codePoint;
            return true;
        }
        if (Character.isISOControl(codePoint)) return false;
        sendInsert(String.valueOf(codePoint));
        return true;
    }

    @Override
    public boolean mouseClicked(double mouseX, double mouseY, int button) {
        if (button != 0) return false;
        if (inScrollbar(mouseX, mouseY)) {
            draggingScrollbar = true;
            scrollFromMouse(mouseY);
            return true;
        }
        if (!inEditor(mouseX, mouseY)) return false;
        editor.setSelecting(false);
        editor.seekCursorToPoint(mouseX - screen.applicationLeft() - 11,
                mouseY - screen.applicationTop() - 25 + scrollOffset * screen.applicationFont().lineHeight);
        selectionAnchor = editor.cursor();
        editor.setSelecting(true);
        selectingText = true;
        CompoundTag input = new CompoundTag();
        input.putInt("cursor", editor.cursor());
        sendInput("cursor", input);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (button != 0) return false;
        if (draggingScrollbar) {
            scrollFromMouse(mouseY);
            return true;
        }
        if (!selectingText) return false;
        editor.seekCursorToPoint(mouseX - screen.applicationLeft() - 11,
                mouseY - screen.applicationTop() - 25 + scrollOffset * screen.applicationFont().lineHeight);
        return true;
    }

    @Override
    public boolean mouseReleased(double mouseX, double mouseY, int button) {
        if (button != 0) return false;
        boolean handled = selectingText || draggingScrollbar;
        if (selectingText) {
            editor.setSelecting(false);
            CompoundTag input = new CompoundTag();
            input.putInt("cursor", editor.cursor());
            sendInput("cursor", input);
        }
        selectingText = false;
        draggingScrollbar = false;
        return handled;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        int lineCount = visualLineCount(editor.value(), editorWidth);
        int amount = Math.max(1, (int) Math.ceil(Math.abs(scrollY) * 3.0));
        scrollOffset = Math.clamp(scrollOffset - (scrollY > 0.0 ? amount : -amount),
                0, Math.max(0, lineCount - visibleLines()));
        return true;
    }

    private void applyUpdate(CompoundTag update) {
        editor.setSelecting(false);
        String action = update.getString("action");
        if (action.equals("insert")) {
            editor.seekCursor(Whence.ABSOLUTE, update.getInt("start"));
            editor.insertText(update.getString("text"));
        } else if (action.equals("backspace") || action.equals("delete")) {
            editor.seekCursor(Whence.ABSOLUTE, update.getInt("start"));
            editor.deleteText(update.getInt("end") - update.getInt("start"));
        }
        if (update.contains("cursor")) {
            editor.seekCursor(Whence.ABSOLUTE, update.getInt("cursor"));
            selectionAnchor = editor.cursor();
        }
    }

    private void sendInsert(String text) {
        CompoundTag input = new CompoundTag();
        input.putString("text", text);
        int[] selection = selectionRange();
        input.putInt("start", selection[0]);
        input.putInt("end", selection[1]);
        int start = selection[0];
        int end = selection[1];
        editor.setSelecting(false);
        editor.seekCursor(Whence.ABSOLUTE, start);
        editor.deleteText(end - start);
        editor.insertText(text);
        selectionAnchor = editor.cursor();
        input.putInt("cursor", editor.cursor());
        sendInput("insert", input);
        followCursor = true;
    }

    private void sendInput(String action, CompoundTag input) {
        long sequence = screen.sendApplicationInput(action, input);
        if (sequence >= 0) pendingInputs.add(sequence);
    }

    private int[] selectionRange() {
        if (!editor.hasSelection()) return new int[]{editor.cursor(), editor.cursor()};
        return new int[]{Math.min(selectionAnchor, editor.cursor()), Math.max(selectionAnchor, editor.cursor())};
    }

    private MultilineTextField createEditor(int width, String contents, int cursor) {
        MultilineTextField field = new MultilineTextField(screen.applicationFont(), width);
        field.setCharacterLimit(1_048_576);
        field.setValue(contents);
        field.seekCursor(Whence.ABSOLUTE, cursor);
        return field;
    }

    private void resizeEditorIfNeeded() {
        int width = editorTextWidth();
        if (width == editorWidth) return;
        editorWidth = width;
        editor = createEditor(editorWidth, editor.value(), editor.cursor());
        selectionAnchor = editor.cursor();
    }

    private int editorTextWidth() {
        return Math.max(1, screen.applicationWidth() - 32);
    }

    private int visibleLines() {
        return Math.max(1, (screen.applicationHeight() - 49) / screen.applicationFont().lineHeight);
    }

    private List<int[]> visualLineRanges(String text, StringSplitter splitter, int width) {
        List<int[]> ranges = new ArrayList<>();
        splitter.splitLines(text, width, Style.EMPTY, false,
                (style, start, end) -> ranges.add(new int[]{start, end}));
        if (ranges.isEmpty()) ranges.add(new int[]{0, 0});
        else if (text.endsWith("\n")) ranges.add(new int[]{text.length(), text.length()});
        return ranges;
    }

    private void drawSelection(GuiGraphics graphics, int visibleLine, int y,
                               List<int[]> ranges, int[] selection) {
        if (selection[0] == selection[1] || visibleLine >= ranges.size()) return;
        int[] range = ranges.get(visibleLine);
        int start = Math.max(range[0], selection[0]);
        int end = Math.min(range[1], selection[1]);
        if (end <= start) return;
        int x = 11 + screen.applicationFont().width(editor.value().substring(range[0], start));
        int right = 11 + screen.applicationFont().width(editor.value().substring(range[0], end));
        graphics.fill(x, y, Math.max(x + 1, right), y + screen.applicationFont().lineHeight, 0xFF315B78);
    }

    private int visualLineCount(String text, int width) {
        return Math.max(1, visualLineRanges(text, screen.applicationFont().getSplitter(), width).size());
    }

    private void drawScrollbar(GuiGraphics graphics, int visibleLineCount, int totalLines) {
        int maximum = Math.max(0, totalLines - visibleLineCount);
        if (maximum == 0) return;
        int trackY = 25;
        int trackHeight = visibleLineCount * screen.applicationFont().lineHeight;
        int thumbHeight = Math.max(12, trackHeight * visibleLineCount / Math.max(1, totalLines));
        int travel = Math.max(0, trackHeight - thumbHeight);
        int thumbY = trackY + travel * scrollOffset / maximum;
        int x = screen.applicationWidth() - 16;
        graphics.fill(x, trackY, x + 4, trackY + trackHeight, 0xFF292929);
        graphics.fill(x, thumbY, x + 4, thumbY + thumbHeight, 0xFF747474);
    }

    private void scrollFromMouse(double mouseY) {
        int totalLines = visualLineCount(editor.value(), editorWidth);
        int visibleLineCount = visibleLines();
        int maximum = Math.max(0, totalLines - visibleLineCount);
        if (maximum == 0) return;
        int trackHeight = visibleLineCount * screen.applicationFont().lineHeight;
        int thumbHeight = Math.max(12, trackHeight * visibleLineCount / totalLines);
        int travel = Math.max(0, trackHeight - thumbHeight);
        if (travel == 0) return;
        double trackStart = screen.applicationTop() + 25;
        double progress = (mouseY - trackStart - thumbHeight * 0.5) / travel;
        scrollOffset = Math.clamp((int) Math.round(Math.clamp(progress, 0.0, 1.0) * maximum), 0, maximum);
    }

    private boolean inEditor(double mouseX, double mouseY) {
        int left = screen.applicationLeft();
        int top = screen.applicationTop();
        return mouseX >= left + 8 && mouseX < left + screen.applicationWidth() - 20
                && mouseY >= top + 22 && mouseY < top + screen.applicationHeight() - 22;
    }

    private boolean inScrollbar(double mouseX, double mouseY) {
        int left = screen.applicationLeft();
        int top = screen.applicationTop();
        return mouseX >= left + screen.applicationWidth() - 20 && mouseX < left + screen.applicationWidth() - 8
                && mouseY >= top + 25 && mouseY < top + screen.applicationHeight() - 22;
    }

    private boolean isModified() {
        return !editor.value().equals(savedContents);
    }

    private void beginFilenamePrompt() {
        filenamePrompt = true;
        filenameInput = path;
    }

    private void save(String savePath) {
        status = "saving";
        filenamePrompt = false;
        CompoundTag input = new CompoundTag();
        input.putString("path", savePath);
        input.putString(CONTENTS, editor.value());
        screen.sendApplicationInput("save", input);
    }

    private void close() {
        closing = true;
        screen.sendApplicationInput("close", new CompoundTag());
    }

    private static int[] cursorPosition(String text, int cursor, StringSplitter splitter, int width) {
        int position = Math.clamp(cursor, 0, text.length());
        int[] result = {0, 0, text.length()};
        if (text.isEmpty()) return result;

        int[] visualLine = {0};
        splitter.splitLines(text, width, Style.EMPTY, false, (style, start, end) -> {
            if (position >= start && position <= end) {
                result[0] = visualLine[0];
                result[1] = start;
                result[2] = end;
            }
            visualLine[0]++;
        });
        if (position == text.length() && text.endsWith("\n")) {
            result[0] = visualLine[0];
            result[1] = position;
            result[2] = position;
        }
        return result;
    }
}
