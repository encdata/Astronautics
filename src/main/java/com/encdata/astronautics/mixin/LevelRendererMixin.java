package com.encdata.astronautics.mixin;

import com.encdata.astronautics.client.SpaceSkyClient;
import com.encdata.astronautics.space.SpaceConstants;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Camera;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.DimensionSpecialEffects;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(LevelRenderer.class)
public abstract class LevelRendererMixin {
    @Inject(method = "renderSnowAndRain", at = @At("HEAD"), cancellable = true)
    private void astronautics$suppressSpacePrecipitation(CallbackInfo ci) {
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        if (camera.getEntity() != null && SpaceConstants.isSpace(camera.getEntity().level())) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "renderSnowAndRain", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float astronautics$fadePrecipitationAboveClouds(ClientLevel level, float partialTick,
                                                            Operation<Float> original,
                                                            @Local(argsOnly = true, ordinal = 1) double cameraY) {
        return SpaceSkyClient.precipitation(level, original.call(level, partialTick), cameraY);
    }

    @Inject(method = "renderSky", at = @At("HEAD"), cancellable = true)
    private void astronautics$suppressPlanetSky(Matrix4f modelView, Matrix4f projection, float partialTick,
                                             Camera camera, boolean isFoggy, Runnable skyFogSetup,
                                             CallbackInfo ci) {
        if (SpaceSkyClient.shouldSuppressVanillaSky(camera)) {
            ci.cancel();
        }
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getMoonPhase()I"))
    private int astronautics$placeMoon(ClientLevel level, Operation<Integer> original,
                                       @Local PoseStack poseStack,
                                       @Local(argsOnly = true, ordinal = 0) Matrix4f modelView,
                                       @Local(argsOnly = true) float partialTick) {
        return SpaceSkyClient.placeMoon(level, original.call(level), poseStack.last().pose(), modelView, partialTick);
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getStarBrightness(F)F"))
    private float astronautics$restoreMoonPose(ClientLevel level, float partialTick, Operation<Float> original,
                                               @Local PoseStack poseStack) {
        SpaceSkyClient.restoreMoonPose(poseStack.last().pose());
        return original.call(level, partialTick);
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getSkyColor(Lnet/minecraft/world/phys/Vec3;F)Lnet/minecraft/world/phys/Vec3;"))
    private Vec3 astronautics$fadeSkyColor(ClientLevel level, Vec3 position, float partialTick,
                                           Operation<Vec3> original) {
        return SpaceSkyClient.skyColor(original.call(level, position, partialTick));
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/DimensionSpecialEffects;getSunriseColor(FF)[F"))
    private float[] astronautics$fadeSunrise(DimensionSpecialEffects effects, float timeOfDay, float partialTick,
                                             Operation<float[]> original) {
        return SpaceSkyClient.sunriseColor(original.call(effects, timeOfDay, partialTick));
    }

    @WrapOperation(method = "renderSky", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/ClientLevel;getRainLevel(F)F"))
    private float astronautics$fadeCelestials(ClientLevel level, float partialTick, Operation<Float> original) {
        return SpaceSkyClient.rainLevel(original.call(level, partialTick));
    }

    @Inject(method = "renderClouds", at = @At("HEAD"), cancellable = true)
    private void astronautics$suppressSpaceClouds(PoseStack poseStack, Matrix4f modelView, Matrix4f projection,
                                                float partialTick, double cameraX, double cameraY, double cameraZ,
                                                CallbackInfo ci) {
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        if (camera.getEntity() != null && SpaceSkyClient.shouldSuppressVanillaSky(camera)) {
            ci.cancel();
        }
    }
}
