package com.encdata.astronautics.content.entities;

import com.simibubi.create.content.contraptions.actors.seat.SeatEntity;
import net.minecraft.world.level.Level;

public final class AstronauticsSeatEntity extends SeatEntity {
    public AstronauticsSeatEntity(Level level) {
        super(level);
    }

    @Override
    public void tick() {
        if (!level().isClientSide() && !isVehicle()) discard();
    }
}
