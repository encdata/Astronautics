package com.encdata.astronautics.mixin;

import com.encdata.astronautics.client.DistantHorizonsCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(targets = "com.seibel.distanthorizons.core.render.renderer.CloudRenderHandler")
public abstract class DistantHorizonsCloudMixin {
    @ModifyArg(method = "preRender", at = @At(value = "INVOKE",
            target = "Lcom/seibel/distanthorizons/api/interfaces/render/IDhApiRenderableBoxGroup;setActive(Z)V"),
            index = 0, require = 1)
    private boolean astronautics$allowCloudRender(boolean renderClouds) {
        return renderClouds && !DistantHorizonsCompat.shouldDisableForCamera();
    }
}
