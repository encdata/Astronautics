package com.encdata.astronautics.api.atmosphere;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

public interface AtmosphereUnit {
    BlockPos getBlockPos();

    Level getLevel();

    boolean isRemoved();

    boolean isPowered();
}
