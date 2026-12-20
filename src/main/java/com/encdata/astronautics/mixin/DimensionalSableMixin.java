package com.encdata.astronautics.mixin;

import dev.egg.dimensionalsable.SharedOccupancyContainer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.BitSet;

@Pseudo
@Mixin(targets = "dev.egg.dimensionalsable.storage.SharedOccupancyDataStorage", remap = false)
public abstract class DimensionalSableMixin {
    @Unique
    private BitSet astronautics$written;

    @Inject(method = "save", at = @At("HEAD"), cancellable = true, require = 0)
    private void astronautics$skipUnchanged(SharedOccupancyContainer container, CallbackInfo callback) {
        BitSet occupancy = container.getOccupancy();
        if (occupancy.equals(this.astronautics$written)) {
            callback.cancel();
            return;
        }
        this.astronautics$written = (BitSet) occupancy.clone();
    }
}
