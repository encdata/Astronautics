package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.client.screens.AstraComputerControlScreen;
import com.encdata.astronautics.client.screens.AstraComputerScreen;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.GAME)
public final class AstraComputerInputEvents {
    private AstraComputerInputEvents() {}

    @SubscribeEvent
    public static void onKeyInput(InputEvent.Key event) {
        Minecraft minecraft = Minecraft.getInstance();
        boolean inputActive = minecraft.screen instanceof AstraComputerControlScreen
                || minecraft.screen instanceof AstraComputerScreen screen && screen.scriptRunning();
        if (!inputActive) return;

        for (KeyMapping mapping : minecraft.options.keyMappings) {
            if (mapping.matches(event.getKey(), event.getScanCode())) {
                mapping.consumeClick();
                mapping.setDown(false);
            }
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (Minecraft.getInstance().screen instanceof AstraComputerScreen screen) {
            screen.tickScriptInput();
        }
    }
}
