package com.encdata.astronautics.mixin;

import com.encdata.astronautics.space.AsteroidFields;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.SubLevelOccupancySavedData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.BitSet;

@Mixin(value = SubLevelOccupancySavedData.class, remap = false)
public abstract class SableOccupancyMixin {
    @WrapOperation(
            method = "save",
            at = @At(value = "INVOKE",
                    target = "Ldev/ryanhcode/sable/api/sublevel/SubLevelContainer;getOccupancy()Ljava/util/BitSet;"))
    private BitSet astronautics$skipAsteroidPlots(SubLevelContainer container, Operation<BitSet> original) {
        BitSet occupancy = original.call(container);
        BitSet filtered = null;
        for (SubLevel subLevel : container.getAllSubLevels()) {
            if (!AsteroidFields.isRock(subLevel)) continue;
            if (filtered == null) filtered = (BitSet) occupancy.clone();
            var plot = subLevel.getPlot().plotPos;
            int x = plot.x - container.getOrigin().x;
            int z = plot.z - container.getOrigin().y;
            filtered.clear(container.getIndex(x, z));
        }
        return filtered == null ? occupancy : filtered;
    }
}
