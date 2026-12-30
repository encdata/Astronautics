package com.encdata.astronautics.client.screens;

import com.encdata.astronautics.api.astra.client.AstraComputerApplicationClient;
import com.encdata.astronautics.content.blocks.astra_computer.script.AstraScriptEngine;
import net.minecraft.client.StringSplitter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.MultilineTextField;
import net.minecraft.client.gui.components.Whence;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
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
    private static final int LUA_DEFAULT_COLOR = 0xFFD4D4D4;
    private static final int LUA_KEYWORD_COLOR = 0xFFC678DD;
    private static final int LUA_STRING_COLOR = 0xFF98C379;
    private static final int LUA_NUMBER_COLOR = 0xFF56B6C2;
    private static final int LUA_COMMENT_COLOR = 0xFF7A8494;
    private static final int LUA_API_COLOR = 0xFFE5C07B;
    private static final int COMPLETION_BACKGROUND = 0xEE080B10;
    private static final int COMPLETION_SELECTED = 0xFF707070;
    private static final int COMPLETION_TEXT = 0xFFFFFFFF;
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
    private List<AstraScriptEngine.ScriptCompletion> completionCandidates = List.of();
    private int completionIndex = -1;
    private int completionStart;
    private final Set<Long> pendingInputs = new HashSet<>();
    private String layoutSource;
    private int layoutWidth;
    private Component layoutComponent;
    private List<FormattedCharSequence> layoutLines = List.of();
    private List<int[]> layoutRanges = List.of();
    private boolean layoutLuaFile;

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
        ensureLayout();
        graphics.drawString(screen.applicationFont(), path.isEmpty() ? "New Buffer" : path,
                11, 8, 0xFFB8B8B8, false);
        List<FormattedCharSequence> lines = layoutLines;
        int visibleLines = visibleLines();
        scrollOffset = Math.clamp(scrollOffset, 0, Math.max(0, lines.size() - visibleLines));
        int[] cursorPosition = cursorPosition(editor.cursor(), layoutRanges, editor.value().length());
        int cursorLine = cursorPosition[0];
        if (followCursor) {
            if (cursorLine < scrollOffset) scrollOffset = cursorLine;
            if (cursorLine >= scrollOffset + visibleLines) scrollOffset = cursorLine - visibleLines + 1;
            scrollOffset = Math.clamp(scrollOffset, 0, Math.max(0, lines.size() - visibleLines));
            followCursor = false;
        }
        List<int[]> lineRanges = layoutRanges;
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
        if (!completionCandidates.isEmpty()) {
            drawCompletions(graphics, cursorLine, lineRanges);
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
            clearCompletions();
            sendInsert(Minecraft.getInstance().keyboardHandler.getClipboard());
            return true;
        }
        if (!completionCandidates.isEmpty() && keyCode == GLFW.GLFW_KEY_UP) {
            completionIndex = Math.floorMod(completionIndex - 1, completionCandidates.size());
            return true;
        }
        if (!completionCandidates.isEmpty() && keyCode == GLFW.GLFW_KEY_DOWN) {
            completionIndex = (completionIndex + 1) % completionCandidates.size();
            return true;
        }
        if (keyCode == GLFW.GLFW_KEY_TAB) {
            if (!acceptSelectedCompletion() && !completeLuaModuleName() && !completeLuaIdentifier()) {
                sendInsert("    ");
            }
            return true;
        }
        clearCompletions();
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
        clearCompletions();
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
        int lineCount = visualLineCount();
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

    private boolean completeLuaIdentifier() {
        if (!path.toLowerCase(java.util.Locale.ROOT).endsWith(".lua")) return false;
        if (editor.hasSelection()) {
            clearCompletions();
            return false;
        }
        String source = editor.value();
        int cursor = editor.cursor();
        int start = cursor;
        while (start > 0 && isIdentifierPart(source.charAt(start - 1))) start--;
        int end = cursor;
        while (end < source.length() && isIdentifierPart(source.charAt(end))) end++;
        String prefix = source.substring(start, cursor);
        String receiver = memberReceiver(source, start);
        if (prefix.isEmpty() && receiver == null) return false;

        if (!completionCandidates.isEmpty() && start == completionStart
                && source.substring(start, end).equals(completionCandidates.get(completionIndex).name())) {
            completionIndex = (completionIndex + 1) % completionCandidates.size();
            replaceCompletion(start, end, completionCandidates.get(completionIndex).name());
            return true;
        }

        completionCandidates = AstraScriptEngine.completionCandidates(source.substring(0, start), prefix, receiver);
        completionIndex = completionCandidates.isEmpty() ? -1 : 0;
        completionStart = start;
        if (completionCandidates.isEmpty()) return false;
        replaceCompletion(start, end, completionCandidates.getFirst().name());
        return true;
    }

    private boolean completeLuaModuleName() {
        if (!isLuaFile() || editor.hasSelection()) return false;
        String source = editor.value();
        int cursor = editor.cursor();
        int[] range = moduleNameRange(source, cursor);
        if (range == null) return false;
        int start = range[0];
        int end = range[1];
        String current = source.substring(start, end);
        String prefix = source.substring(start, Math.min(cursor, end));
        if (!completionCandidates.isEmpty() && start == completionStart
                && current.equals(completionCandidates.get(completionIndex).name())) {
            completionIndex = (completionIndex + 1) % completionCandidates.size();
            replaceCompletion(start, end, completionCandidates.get(completionIndex).name());
            return true;
        }

        completionCandidates = AstraScriptEngine.moduleCompletionCandidates(prefix);
        completionIndex = completionCandidates.isEmpty() ? -1 : 0;
        completionStart = start;
        if (completionCandidates.isEmpty()) return false;
        replaceCompletion(start, end, completionCandidates.getFirst().name());
        return true;
    }

    private boolean acceptSelectedCompletion() {
        if (completionCandidates.isEmpty()) return false;
        String source = editor.value();
        int cursor = editor.cursor();
        int[] moduleRange = moduleNameRange(source, cursor);
        int start;
        int end;
        String prefix;
        if (moduleRange != null) {
            start = moduleRange[0];
            end = moduleRange[1];
            prefix = source.substring(start, Math.min(cursor, end));
        } else {
            start = cursor;
            while (start > 0 && isIdentifierPart(source.charAt(start - 1))) start--;
            end = cursor;
            while (end < source.length() && isIdentifierPart(source.charAt(end))) end++;
            prefix = source.substring(start, cursor);
            if (prefix.isEmpty() && memberReceiver(source, start) == null) return false;
        }
        if (start != completionStart) return false;

        String current = source.substring(start, end);
        String selected = completionCandidates.get(completionIndex).name();
        if (current.equals(selected)) {
            completionIndex = (completionIndex + 1) % completionCandidates.size();
            selected = completionCandidates.get(completionIndex).name();
        } else if (!completionCandidates.stream().anyMatch(candidate -> candidate.name().equals(current))
                && !selected.startsWith(prefix)) {
            return false;
        }
        replaceCompletion(start, end, selected);
        return true;
    }

    private static int[] moduleNameRange(String source, int cursor) {
        int expressionEnd = cursor;
        while (expressionEnd > 0 && Character.isWhitespace(source.charAt(expressionEnd - 1))) expressionEnd--;
        if (expressionEnd > 0 && source.charAt(expressionEnd - 1) == ')') {
            expressionEnd--;
            while (expressionEnd > 0 && Character.isWhitespace(source.charAt(expressionEnd - 1))) expressionEnd--;
        }
        if (expressionEnd > 0) {
            char closingQuote = source.charAt(expressionEnd - 1);
            if (closingQuote == '\'' || closingQuote == '"') {
                int openingQuote = source.lastIndexOf(closingQuote, expressionEnd - 2);
                if (openingQuote >= 0 && isModuleCall(source, openingQuote)) {
                    return new int[]{openingQuote + 1, expressionEnd - 1};
                }
            }
        }

        int doubleQuote = source.lastIndexOf('"', cursor - 1);
        int singleQuote = source.lastIndexOf('\'', cursor - 1);
        int quoteStart = Math.max(doubleQuote, singleQuote);
        if (quoteStart < 0) return null;
        char quote = source.charAt(quoteStart);
        int quoteEnd = source.indexOf(quote, cursor);
        if (!isModuleCall(source, quoteStart)) return null;
        if (quoteEnd <= cursor) {
            if (quoteEnd >= 0) return null;
            return new int[]{quoteStart + 1, cursor};
        }
        return new int[]{quoteStart + 1, quoteEnd};
    }

    private static boolean isModuleCall(String source, int quoteStart) {
        String call = source.substring(0, quoteStart);
        return call.matches("(?s).*\\b(?:require|GetModule)\\s*\\(\\s*");
    }

    private static String memberReceiver(String source, int identifierStart) {
        if (identifierStart == 0 || source.charAt(identifierStart - 1) != '.'
                && source.charAt(identifierStart - 1) != ':') return null;
        int end = identifierStart - 1;
        int start = end;
        while (start > 0 && isIdentifierPart(source.charAt(start - 1))) start--;
        return start == end ? null : source.substring(start, end);
    }

    private void replaceCompletion(int start, int end, String value) {
        CompoundTag input = new CompoundTag();
        input.putString("text", value);
        input.putInt("start", start);
        input.putInt("end", end);
        editor.setSelecting(false);
        editor.seekCursor(Whence.ABSOLUTE, start);
        editor.deleteText(end - start);
        editor.insertText(value);
        selectionAnchor = editor.cursor();
        input.putInt("cursor", editor.cursor());
        sendInput("insert", input);
        followCursor = true;
    }

    private void clearCompletions() {
        completionCandidates = List.of();
        completionIndex = -1;
    }

    private void drawCompletions(GuiGraphics graphics, int cursorLine, List<int[]> lineRanges) {
        int first = Math.max(0, Math.min(completionIndex - 2, completionCandidates.size() - 6));
        int last = Math.min(completionCandidates.size(), first + 6);
        int lineStart = lineRanges.get(cursorLine)[0];
        int cursor = Math.clamp(editor.cursor(), lineStart, lineRanges.get(cursorLine)[1]);
        int cursorX = 11 + screen.applicationFont().width(editor.value().substring(lineStart, cursor));
        int boxWidth = 0;
        for (int index = first; index < last; index++) {
            boxWidth = Math.max(boxWidth,
                    screen.applicationFont().width(completionCandidates.get(index).name()));
        }
        String selectedUsage = completionCandidates.get(completionIndex).usage();
        if (!selectedUsage.isEmpty()) {
            boxWidth = Math.max(boxWidth, screen.applicationFont().width(selectedUsage));
        }
        boxWidth = Math.min(screen.applicationWidth() - 22, boxWidth + 10);
        int detailRows = selectedUsage.isEmpty() ? 0 : 1;
        int boxHeight = (last - first + detailRows) * screen.applicationFont().lineHeight + 4;
        int boxX = Math.clamp(cursorX, 11, Math.max(11, screen.applicationWidth() - boxWidth - 11));
        int cursorY = 25 + (cursorLine - scrollOffset + 1) * screen.applicationFont().lineHeight;
        int boxY = cursorY + boxHeight <= screen.applicationHeight() - 24
                ? cursorY : Math.max(24, cursorY - boxHeight - screen.applicationFont().lineHeight);
        graphics.fill(boxX, boxY, boxX + boxWidth, boxY + boxHeight, COMPLETION_BACKGROUND);
        for (int index = first; index < last; index++) {
            int rowY = boxY + 2 + (index - first) * screen.applicationFont().lineHeight;
            if (index == completionIndex) {
                graphics.fill(boxX + 1, rowY, boxX + boxWidth - 1,
                        rowY + screen.applicationFont().lineHeight, COMPLETION_SELECTED);
            }
            graphics.drawString(screen.applicationFont(), completionCandidates.get(index).name(),
                    boxX + 5, rowY, COMPLETION_TEXT, false);
        }
        if (detailRows > 0) {
            int detailY = boxY + 2 + (last - first) * screen.applicationFont().lineHeight;
            graphics.drawString(screen.applicationFont(), selectedUsage, boxX + 5, detailY, 0xFFB8B8B8, false);
        }
    }

    private static boolean isIdentifierPart(char character) {
        return Character.isLetterOrDigit(character) || character == '_';
    }

    private boolean isLuaFile() {
        return path.toLowerCase(java.util.Locale.ROOT).endsWith(".lua");
    }

    private Component highlightedSource(String source) {
        if (source.isEmpty()) return Component.literal(" ");
        Set<String> apiNames = AstraScriptEngine.apiNames();
        MutableComponent highlighted = Component.empty();
        int plainStart = 0;
        int index = 0;
        while (index < source.length()) {
            int tokenEnd = index;
            int color = 0;
            char character = source.charAt(index);
            if (character == '-' && index + 1 < source.length() && source.charAt(index + 1) == '-') {
                tokenEnd = index + 2;
                while (tokenEnd < source.length() && source.charAt(tokenEnd) != '\n') tokenEnd++;
                color = LUA_COMMENT_COLOR;
            } else if (character == '\'' || character == '"') {
                char quote = character;
                tokenEnd = index + 1;
                boolean escaped = false;
                while (tokenEnd < source.length()) {
                    char current = source.charAt(tokenEnd++);
                    if (escaped) escaped = false;
                    else if (current == '\\') escaped = true;
                    else if (current == quote) break;
                }
                color = LUA_STRING_COLOR;
            } else if (Character.isLetter(character) || character == '_') {
                tokenEnd = index + 1;
                while (tokenEnd < source.length() && isIdentifierPart(source.charAt(tokenEnd))) tokenEnd++;
                String name = source.substring(index, tokenEnd);
                if (AstraScriptEngine.isKeyword(name)) color = LUA_KEYWORD_COLOR;
                else if (apiNames.contains(name)) color = LUA_API_COLOR;
            } else if (Character.isDigit(character)) {
                tokenEnd = index + 1;
                while (tokenEnd < source.length()) {
                    char current = source.charAt(tokenEnd);
                    if (Character.isLetterOrDigit(current) || current == '_') tokenEnd++;
                    else if (current == '.' && (tokenEnd + 1 >= source.length()
                            || source.charAt(tokenEnd + 1) != '.')) tokenEnd++;
                    else break;
                }
                color = LUA_NUMBER_COLOR;
            }

            if (color == 0) {
                index++;
                continue;
            }
            if (plainStart < index) {
                highlighted.append(Component.literal(source.substring(plainStart, index))
                        .withStyle(Style.EMPTY.withColor(LUA_DEFAULT_COLOR)));
            }
            highlighted.append(Component.literal(source.substring(index, tokenEnd))
                    .withStyle(Style.EMPTY.withColor(color)));
            index = tokenEnd;
            plainStart = index;
        }
        if (plainStart < source.length()) {
            highlighted.append(Component.literal(source.substring(plainStart))
                    .withStyle(Style.EMPTY.withColor(LUA_DEFAULT_COLOR)));
        }
        return highlighted;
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

    private int visualLineCount() {
        ensureLayout();
        return layoutRanges.size();
    }

    private void ensureLayout() {
        String source = editor.value();
        boolean luaFile = isLuaFile();
        if (source == layoutSource && editorWidth == layoutWidth && luaFile == layoutLuaFile
                && layoutComponent != null) return;
        layoutSource = source;
        layoutWidth = editorWidth;
        layoutLuaFile = luaFile;
        layoutComponent = luaFile ? highlightedSource(source)
                : Component.literal(source.isEmpty() ? " " : source);
        layoutLines = screen.applicationFont().split(layoutComponent, editorWidth);
        layoutRanges = visualLineRanges(source, screen.applicationFont().getSplitter(), editorWidth);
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
        int totalLines = visualLineCount();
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

    private static int[] cursorPosition(int cursor, List<int[]> ranges, int textLength) {
        int position = Math.clamp(cursor, 0, textLength);
        int low = 0;
        int high = ranges.size();
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (ranges.get(middle)[1] < position) low = middle + 1;
            else high = middle;
        }
        int line = Math.min(low, ranges.size() - 1);
        int[] range = ranges.get(line);
        return new int[]{line, range[0], range[1]};
    }
}
