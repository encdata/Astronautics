package com.encdata.astronautics.api.astra.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.nbt.CompoundTag;

public interface AstraComputerApplicationClient {
    void update(CompoundTag state, boolean snapshot);

    void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick);

    boolean keyPressed(int keyCode, int scanCode, int modifiers);

    boolean charTyped(char codePoint, int modifiers);

    boolean mouseClicked(double mouseX, double mouseY, int button);

    default boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        return false;
    }
}
