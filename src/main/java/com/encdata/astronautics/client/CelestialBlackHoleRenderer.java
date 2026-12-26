package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.api.client.StellarObjectRenderer;
import com.encdata.astronautics.api.client.StellarObjectRenderContext;
import com.encdata.astronautics.api.stellar.BlackHoleStellarObjectType;
import com.encdata.astronautics.api.stellar.BlackHoleStellarObjectType.Data;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.rendertype.VeilRenderType;
import foundry.veil.api.client.render.shader.program.ShaderProgram;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Vector3f;

public final class CelestialBlackHoleRenderer implements StellarObjectRenderer {
    private static final ResourceLocation SHADER = id("celestial_black_hole");
    private static final ResourceLocation TYPE = id("celestial_black_hole");
    private static final ResourceLocation SHADOW_TYPE = id("celestial_black_hole_shadow");
    public static final CelestialBlackHoleRenderer INSTANCE = new CelestialBlackHoleRenderer();

    private CelestialBlackHoleRenderer() {}

    @Override
    public void render(StellarObjectRenderContext context) {
        if (!(context.bufferSource() instanceof MultiBufferSource.BufferSource source)) return;
        Data data = context.typeData(BlackHoleStellarObjectType.INSTANCE);
        SpaceVec3 relative = context.position().subtract(context.observerPosition());
        double distance = Math.hypot(Math.hypot(relative.x(), relative.y()), relative.z());
        float horizon = (float) (context.star().radius() * context.renderScale());
        float inner = (float) (horizon * data.diskInner());
        float outer = (float) (horizon * data.diskOuter());
        if (CelestialBodyRenderer.projectedRadiusPixels(outer, distance) < 0.3f) return;

        RenderType renderType = VeilRenderType.get(TYPE);
        RenderType shadowType = VeilRenderType.get(SHADOW_TYPE);
        if (renderType == null || shadowType == null) return;
        PoseStack poseStack = context.poseStack();
        poseStack.pushPose();
        poseStack.translate(relative.x(), relative.y(), relative.z());
        Vector3f centerView = CelestialBodyRenderer.viewCenter(poseStack);
        Vector3f axisX = viewAxis(poseStack, 1.0f, 0.0f, 0.0f);
        Vector3f axisY = viewAxis(poseStack, 0.0f, 1.0f, 0.0f);
        Vector3f axisZ = viewAxis(poseStack, 0.0f, 0.0f, 1.0f);
        Vector3f cameraLocalPos = new Vector3f(-centerView.dot(axisX),
                -centerView.dot(axisY), -centerView.dot(axisZ));
        ShaderProgram shader = VeilRenderSystem.setShader(SHADER);
        if (shader == null) {
            poseStack.popPose();
            return;
        }

        CelestialShaderUniforms.setVector(shader, "CenterRelative", centerView);
        CelestialShaderUniforms.setVector(shader, "AxisX", axisX);
        CelestialShaderUniforms.setVector(shader, "AxisY", axisY);
        CelestialShaderUniforms.setVector(shader, "AxisZ", axisZ);
        CelestialShaderUniforms.setVector(shader, "CameraLocalPos", cameraLocalPos);
        CelestialShaderUniforms.setVector(shader, "SunTint", context.atmosphereTransmission());
        CelestialShaderUniforms.setFloat(shader, "HorizonRadius", horizon);
        CelestialShaderUniforms.setFloat(shader, "DiskInner", inner);
        CelestialShaderUniforms.setFloat(shader, "DiskOuter", outer);
        CelestialShaderUniforms.setFloat(shader, "DiskTilt", (float) Math.toRadians(data.tilt()));
        CelestialShaderUniforms.setFloat(shader, "DiskTemperature", (float) data.diskTemperature());
        CelestialShaderUniforms.setFloat(shader, "Spin", (float) data.spin());
        CelestialShaderUniforms.setFloat(shader, "Time",
                (float) (context.timeSeconds() * 40.0 / data.rotationPeriod()));

        float shadowRadius = inner * 1.04f;
        float projectedShadowRadius = CelestialBodyRenderer.projectedRadiusPixels(shadowRadius, distance);
        int shadowSlices = projectedShadowRadius > 6.7f ? 128
                : projectedShadowRadius > 2.5f ? 64
                : projectedShadowRadius > 0.67f ? 32
                : projectedShadowRadius > 0.17f ? 16 : 8;
        int shadowRings = shadowSlices / 2;
        CelestialShaderUniforms.setFloat(shader, "ShadowPass", 1.0f);
        VertexConsumer shadowBuilder = source.getBuffer(shadowType);
        for (CelestialMeshCache.SphereVertex vertex : CelestialMeshCache.sphereMesh(shadowSlices, shadowRings)) {
            shadowBuilder.addVertex(poseStack.last(), vertex.x() * shadowRadius,
                            vertex.y() * shadowRadius, vertex.z() * shadowRadius)
                    .setUv(vertex.u(), vertex.v())
                    .setColor(255, 255, 255, 255)
                    .setNormal(vertex.x(), vertex.y(), vertex.z());
        }
        source.endBatch(shadowType);

        CelestialShaderUniforms.setFloat(shader, "ShadowPass", 0.0f);
        VertexConsumer builder = source.getBuffer(renderType);
        CelestialVolumeMesh.emitCube(builder, poseStack.last(), outer * 1.15f);
        poseStack.popPose();
        source.endBatch(renderType);
    }

    @Override
    public boolean renderGlow(StellarObjectRenderContext context) {
        return true;
    }

    private static Vector3f viewAxis(PoseStack poseStack, float x, float y, float z) {
        Vector3f axis = poseStack.last().pose().transformDirection(new Vector3f(x, y, z)).normalize();
        return CelestialBodyRenderer.VIEW_MATRIX.transformDirection(axis).normalize();
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, path);
    }
}
