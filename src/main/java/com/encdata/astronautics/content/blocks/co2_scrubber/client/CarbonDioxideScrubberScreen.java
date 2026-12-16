package com.encdata.astronautics.content.blocks.co2_scrubber.client;

import com.encdata.astronautics.client.screens.OxygenMachineScreen;
import com.encdata.astronautics.content.blocks.co2_scrubber.CarbonDioxideScrubberMenu;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Inventory;

public final class CarbonDioxideScrubberScreen extends OxygenMachineScreen<CarbonDioxideScrubberMenu> {
    public CarbonDioxideScrubberScreen(CarbonDioxideScrubberMenu menu, Inventory inventory, Component title) {
        super(menu, inventory, title);
    }

    @Override
    protected int progress() {
        return menu.filterCondition();
    }

    @Override
    protected int progressCapacity() {
        return menu.filterConditionCapacity();
    }

    @Override
    protected Component progressText() {
        return Component.translatable("gui.astronautics.co2_scrubber.filter_condition",
                menu.filterCondition() / 10);
    }
}
