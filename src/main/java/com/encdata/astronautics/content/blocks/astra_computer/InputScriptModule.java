package com.encdata.astronautics.content.blocks.astra_computer;

import com.encdata.astronautics.api.astra.AstraScriptExecutionContext;
import com.encdata.astronautics.api.astra.AstraScriptModule;
import com.encdata.astronautics.api.astra.AstraScriptModuleBuilder;
import com.encdata.astronautics.api.astra.AstraScriptTable;
import com.encdata.astronautics.api.astra.AstraScriptType;
import com.encdata.astronautics.network.AstraComputerScriptInputPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.util.List;
import java.util.UUID;

public final class InputScriptModule implements AstraScriptModule {
    @Override
    public void register(AstraScriptModuleBuilder builder) {
        builder.registerValue("KeyCode", "KeyCode.<name> -> number", keyCodes());
        builder.registerFunction("IsKeyDown", "IsKeyDown(keyCode: number) -> boolean", this::isKeyDown,
                AstraScriptType.BOOLEAN);
        builder.registerFunction("HideScreen", "HideScreen() -> boolean",
                (context, arguments) -> setHidden(context, true), AstraScriptType.BOOLEAN);
        builder.registerFunction("ShowScreen", "ShowScreen() -> boolean",
                (context, arguments) -> setHidden(context, false), AstraScriptType.BOOLEAN);
    }

    private static AstraScriptTable keyCodes() {
        AstraScriptTable keys = new AstraScriptTable();
        String[] numberNames = {"Zero", "One", "Two", "Three", "Four", "Five", "Six", "Seven", "Eight", "Nine"};
        register(keys, "Space", GLFW.GLFW_KEY_SPACE);
        register(keys, "Apostrophe", GLFW.GLFW_KEY_APOSTROPHE);
        register(keys, "Comma", GLFW.GLFW_KEY_COMMA);
        register(keys, "Minus", GLFW.GLFW_KEY_MINUS);
        register(keys, "Period", GLFW.GLFW_KEY_PERIOD);
        register(keys, "Slash", GLFW.GLFW_KEY_SLASH);
        for (int number = 0; number <= 9; number++) {
            register(keys, numberNames[number], GLFW.GLFW_KEY_0 + number);
        }
        register(keys, "Semicolon", GLFW.GLFW_KEY_SEMICOLON);
        register(keys, "Equal", GLFW.GLFW_KEY_EQUAL);
        for (int letter = 0; letter < 26; letter++) {
            register(keys, Character.toString('A' + letter), GLFW.GLFW_KEY_A + letter);
        }
        register(keys, "LeftBracket", GLFW.GLFW_KEY_LEFT_BRACKET);
        register(keys, "Backslash", GLFW.GLFW_KEY_BACKSLASH);
        register(keys, "RightBracket", GLFW.GLFW_KEY_RIGHT_BRACKET);
        register(keys, "Backquote", GLFW.GLFW_KEY_GRAVE_ACCENT);
        register(keys, "World1", GLFW.GLFW_KEY_WORLD_1);
        register(keys, "World2", GLFW.GLFW_KEY_WORLD_2);
        register(keys, "Escape", GLFW.GLFW_KEY_ESCAPE);
        register(keys, "Enter", GLFW.GLFW_KEY_ENTER);
        register(keys, "Tab", GLFW.GLFW_KEY_TAB);
        register(keys, "Backspace", GLFW.GLFW_KEY_BACKSPACE);
        register(keys, "Insert", GLFW.GLFW_KEY_INSERT);
        register(keys, "Delete", GLFW.GLFW_KEY_DELETE);
        register(keys, "Right", GLFW.GLFW_KEY_RIGHT);
        register(keys, "Left", GLFW.GLFW_KEY_LEFT);
        register(keys, "Down", GLFW.GLFW_KEY_DOWN);
        register(keys, "Up", GLFW.GLFW_KEY_UP);
        register(keys, "PageUp", GLFW.GLFW_KEY_PAGE_UP);
        register(keys, "PageDown", GLFW.GLFW_KEY_PAGE_DOWN);
        register(keys, "Home", GLFW.GLFW_KEY_HOME);
        register(keys, "End", GLFW.GLFW_KEY_END);
        register(keys, "CapsLock", GLFW.GLFW_KEY_CAPS_LOCK);
        register(keys, "ScrollLock", GLFW.GLFW_KEY_SCROLL_LOCK);
        register(keys, "NumLock", GLFW.GLFW_KEY_NUM_LOCK);
        register(keys, "PrintScreen", GLFW.GLFW_KEY_PRINT_SCREEN);
        register(keys, "Pause", GLFW.GLFW_KEY_PAUSE);
        for (int function = 1; function <= 25; function++) {
            register(keys, "F" + function, GLFW.GLFW_KEY_F1 + function - 1);
        }
        for (int number = 0; number <= 9; number++) {
            register(keys, "Keypad" + numberNames[number], GLFW.GLFW_KEY_KP_0 + number);
        }
        register(keys, "KeypadDecimal", GLFW.GLFW_KEY_KP_DECIMAL);
        register(keys, "KeypadDivide", GLFW.GLFW_KEY_KP_DIVIDE);
        register(keys, "KeypadMultiply", GLFW.GLFW_KEY_KP_MULTIPLY);
        register(keys, "KeypadSubtract", GLFW.GLFW_KEY_KP_SUBTRACT);
        register(keys, "KeypadAdd", GLFW.GLFW_KEY_KP_ADD);
        register(keys, "KeypadEnter", GLFW.GLFW_KEY_KP_ENTER);
        register(keys, "KeypadEqual", GLFW.GLFW_KEY_KP_EQUAL);
        register(keys, "LeftShift", GLFW.GLFW_KEY_LEFT_SHIFT);
        register(keys, "LeftControl", GLFW.GLFW_KEY_LEFT_CONTROL);
        register(keys, "LeftAlt", GLFW.GLFW_KEY_LEFT_ALT);
        register(keys, "LeftSuper", GLFW.GLFW_KEY_LEFT_SUPER);
        register(keys, "RightShift", GLFW.GLFW_KEY_RIGHT_SHIFT);
        register(keys, "RightControl", GLFW.GLFW_KEY_RIGHT_CONTROL);
        register(keys, "RightAlt", GLFW.GLFW_KEY_RIGHT_ALT);
        register(keys, "RightSuper", GLFW.GLFW_KEY_RIGHT_SUPER);
        register(keys, "Menu", GLFW.GLFW_KEY_MENU);
        return keys;
    }

    private static void register(AstraScriptTable keys, String name, int keyCode) {
        keys.put(name, (double) keyCode);
    }

    private Object isKeyDown(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        Object key = context.argument(arguments, 0, "Input:IsKeyDown expects Input.KeyCode.X");
        if (!(key instanceof Double keyCode) || keyCode != Math.rint(keyCode)
                || keyCode < 0 || keyCode > AstraComputerScriptInputPayload.MAX_KEY_CODE) {
            throw new IllegalArgumentException("Input:IsKeyDown expects a keyboard key code");
        }

        ServerLevel level = context.computer().level();
        BlockPos position = context.computer().computerPosition();
        if (!level.hasChunkAt(position)
                || !(level.getBlockEntity(position) instanceof AstraComputerBlockEntity computer)
                || computer.computerId() != context.computer().computerId()) {
            throw new IOException("A.S.T.R.A. computer is not loaded");
        }
        UUID playerId = context.computer().player().getUUID();
        return computer.session().isScriptKeyDown(playerId, keyCode.intValue(), level.getGameTime());
    }

    private boolean setHidden(AstraScriptExecutionContext context, boolean hidden) throws IOException {
        if (!(context.computer().player() instanceof ServerPlayer player)
                || !(player.containerMenu instanceof AstraComputerMenu menu)
                || !menu.setScriptScreen(player, context.computer().computerPosition(),
                        context.computer().computerId(), hidden)) {
            throw new IOException("open the running computer terminal to change its screen");
        }
        return true;
    }
}
