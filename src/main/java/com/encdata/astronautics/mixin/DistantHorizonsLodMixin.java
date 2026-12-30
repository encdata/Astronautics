package com.encdata.astronautics.mixin;

import com.encdata.astronautics.client.DistantHorizonsCompat;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Coerce;

@Mixin(targets = "com.seibel.distanthorizons.core.api.internal.ClientApi")
public abstract class DistantHorizonsLodMixin {
    private static final String LOD_RENDER = "Lcom/seibel/distanthorizons/core/render/renderer/LodRenderer;render("
            + "Lcom/seibel/distanthorizons/core/render/RenderParam;"
            + "Lcom/seibel/distanthorizons/core/wrapperInterfaces/minecraft/IProfilerWrapper;)V";
    private static final String DEFERRED_LOD_RENDER = "Lcom/seibel/distanthorizons/core/render/renderer/LodRenderer;renderDeferred("
            + "Lcom/seibel/distanthorizons/core/render/RenderParam;"
            + "Lcom/seibel/distanthorizons/core/wrapperInterfaces/minecraft/IProfilerWrapper;)V";

    @WrapWithCondition(method = "renderLodLayer", at = @At(value = "INVOKE",
            target = LOD_RENDER), require = 1)
    private boolean astronautics$allowLodRender(@Coerce Object renderer, @Coerce Object renderParams,
                                                 @Coerce Object profiler) {
        return !DistantHorizonsCompat.shouldDisableForCamera();
    }

    @WrapWithCondition(method = "renderLodLayer", at = @At(value = "INVOKE",
            target = DEFERRED_LOD_RENDER), require = 1)
    private boolean astronautics$allowDeferredLodRender(@Coerce Object renderer, @Coerce Object renderParams,
                                                         @Coerce Object profiler) {
        return !DistantHorizonsCompat.shouldDisableForCamera();
    }
}
