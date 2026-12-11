package com.encdata.astronautics.api.astra.client;

import com.encdata.astronautics.client.screens.AstraComputerScreen;
import net.minecraft.nbt.CompoundTag;

@FunctionalInterface
public interface AstraComputerApplicationClientFactory {
    AstraComputerApplicationClient create(AstraComputerScreen screen, CompoundTag state);
}
