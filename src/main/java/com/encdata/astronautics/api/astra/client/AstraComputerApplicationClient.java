package com.encdata.astronautics.api.astra.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;

import java.util.UUID;

public interface AstraComputerApplicationClient {
    void update(CompoundTag state, boolean snapshot);

    default void update(CompoundTag state, boolean snapshot, UUID sourcePlayer, long inputSequence) {
        update(state, snapshot);
    }

    void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick);

    boolean keyPressed(int keyCode, int scanCode, int modifiers);

    boolean charTyped(char codePoint, int modifiers);

    boolean mouseClicked(double mouseX, double mouseY, int button);

    default boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        return false;
    }

    default boolean mouseReleased(double mouseX, double mouseY, int button) {
        return false;
    }

    default boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return false;
    }
}
