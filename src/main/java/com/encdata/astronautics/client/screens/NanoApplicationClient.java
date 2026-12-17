package com.encdata.astronautics.client.screens;

import com.encdata.astronautics.api.astra.client.AstraComputerApplicationClient;
import net.minecraft.client.StringSplitter;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.Whence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.util.FormattedCharSequence;
import org.lwjgl.glfw.GLFW;

import java.util.List;

public final class NanoApplicationClient implements AstraComputerApplicationClient {
    private static final String CONTENTS = "contents";
    private final AstraComputerScreen screen;
    private String path;
    private final MultilineTextField editor;
    private String savedContents;
    private String status = "ctrl o save    ctrl x exit";
    private boolean exitConfirm;
    private boolean exitAfterSave;
    private boolean closing;
    private boolean filenamePrompt;
    private String filenameInput = "";
    private int scrollOffset;

    public NanoApplicationClient(AstraComputerScreen screen, CompoundTag state) {
        this.screen = screen;
        path = state.getString("path");
        savedContents = state.getString(CONTENTS);
        editor = new MultilineTextField(screen.applicationFont(), screen.applicationWidth() - 22);
        editor.setCharacterLimit(1_048_576);
        editor.setValue(savedContents);
        editor.seekCursor(Whence.ABSOLUTE, state.getInt("cursor"));
    }

    @Override
    public void update(CompoundTag state, boolean snapshot) {
        if (snapshot) {
            editor.setValue(state.getString(CONTENTS));
            editor.seekCursor(Whence.ABSOLUTE, state.getInt("cursor"));
        } else {
            applyUpdate(state);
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
        graphics.drawString(screen.applicationFont(), path.isEmpty() ? "New Buffer" : path,
                11, 8, 0xFFB8B8B8, false);
        List<FormattedCharSequence> lines = screen.applicationFont().split(
                Component.literal(editor.value().isEmpty() ? " " : editor.value()), screen.applicationWidth() - 22);
        int visibleLines = Math.max(1, (screen.applicationHeight() - 49) / screen.applicationFont().lineHeight);
        int[] cursorPosition = cursorPosition(editor.value(), editor.cursor(),
                screen.applicationFont().getSplitter(), screen.applicationWidth() - 22);
        int cursorLine = cursorPosition[0];
        if (cursorLine < scrollOffset) scrollOffset = cursorLine;
        if (cursorLine >= scrollOffset + visibleLines) scrollOffset = cursorLine - visibleLines + 1;
        for (int i = 0; i < visibleLines && scrollOffset + i < lines.size(); i++) {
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
            screen.sendApplicationInput(keyCode == GLFW.GLFW_KEY_BACKSPACE ? "backspace" : "delete", input);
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
        if (editor.keyPressed(keyCode)) {
            CompoundTag input = new CompoundTag();
            input.putInt("cursor", editor.cursor());
            screen.sendApplicationInput("cursor", input);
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
        editor.seekCursorToPoint(mouseX - screen.applicationLeft() - 11,
                mouseY - screen.applicationTop() - 25 + scrollOffset * screen.applicationFont().lineHeight);
        CompoundTag input = new CompoundTag();
        input.putInt("cursor", editor.cursor());
        screen.sendApplicationInput("cursor", input);
        return true;
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scrollOffset = Math.max(0, scrollOffset - (int) Math.signum(scrollY));
        return true;
    }

    private void applyUpdate(CompoundTag update) {
        String action = update.getString("action");
        if (action.equals("insert")) {
            editor.seekCursor(Whence.ABSOLUTE, update.getInt("start"));
            editor.insertText(update.getString("text"));
        } else if (action.equals("backspace") || action.equals("delete")) {
            editor.seekCursor(Whence.ABSOLUTE, update.getInt("start"));
            editor.deleteText(update.getInt("end") - update.getInt("start"));
        }
        editor.seekCursor(Whence.ABSOLUTE, update.getInt("cursor"));
    }

    private void sendInsert(String text) {
        CompoundTag input = new CompoundTag();
        input.putString("text", text);
        int[] selection = selectionRange();
        input.putInt("start", selection[0]);
        input.putInt("end", selection[1]);
        screen.sendApplicationInput("insert", input);
    }

    private int[] selectionRange() {
        String selected = editor.getSelectedText();
        if (selected.isEmpty()) return new int[]{editor.cursor(), editor.cursor()};
        int cursor = editor.cursor();
        int start = cursor - selected.length();
        if (start >= 0 && editor.value().regionMatches(start, selected, 0, selected.length())) {
            return new int[]{start, cursor};
        }
        if (editor.value().regionMatches(cursor, selected, 0, selected.length())) {
            return new int[]{cursor, cursor + selected.length()};
        }
        return new int[]{cursor, cursor};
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
