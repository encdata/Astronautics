package com.encdata.astronautics.mixin;

import com.encdata.astronautics.client.screens.AstraComputerScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(MouseHandler.class)
public abstract class AstraComputerMouseHandlerMixin {
    @Redirect(
            method = "grabMouse",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/Minecraft;setScreen(Lnet/minecraft/client/gui/screens/Screen;)V")
    )
    private void keepAstraComputerScreenOpen(Minecraft minecraft, Screen screen) {
        if (minecraft.screen instanceof AstraComputerScreen computerScreen
                && computerScreen.hiddenForScript()) return;
        minecraft.setScreen(screen);
    }
}
