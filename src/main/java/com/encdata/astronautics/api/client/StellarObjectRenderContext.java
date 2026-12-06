package com.encdata.astronautics.api.client;

import com.encdata.astronautics.api.stellar.AstronauticsStellarApi;
import com.encdata.astronautics.api.stellar.StellarObjectType;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import org.joml.Vector3f;

import java.util.List;
import java.util.Objects;

public record StellarObjectRenderContext(
        PoseStack poseStack,
        MultiBufferSource bufferSource,
        GalaxyData.StarData star,
        SpaceVec3 position,
        SpaceVec3 observerPosition,
        List<SpaceVec3> suns,
        double timeDays,
        double renderScale,
        Vector3f cameraForward,
        float timeSeconds,
        Vector3f atmosphereTransmission,
        boolean bloomOnly,
        RenderView renderView
) {
    public StellarObjectRenderContext {
        Objects.requireNonNull(poseStack, "poseStack");
        Objects.requireNonNull(bufferSource, "bufferSource");
        Objects.requireNonNull(star, "star");
        Objects.requireNonNull(position, "position");
        Objects.requireNonNull(observerPosition, "observerPosition");
        Objects.requireNonNull(renderView, "renderView");
        if (!Double.isFinite(timeDays) || !Double.isFinite(renderScale) || renderScale <= 0.0
                || !Float.isFinite(timeSeconds)) {
            throw new IllegalArgumentException("stellar render time and scale must be finite and scale positive");
        }
        suns = List.copyOf(suns);
        cameraForward = cameraForward == null ? null : new Vector3f(cameraForward);
        atmosphereTransmission = atmosphereTransmission == null ? new Vector3f(1.0f)
                : new Vector3f(atmosphereTransmission);
    }

    public <T> T typeData(StellarObjectType<T> type) {
        return AstronauticsStellarApi.decodeData(star, type);
    }

    public enum RenderView {
        SKY,
        NAVIGATION
    }
}
