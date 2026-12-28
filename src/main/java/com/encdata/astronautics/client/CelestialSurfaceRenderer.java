package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.client.CelestialMeshCache.PlanetMesh;
import com.encdata.astronautics.client.CelestialMeshCache.PlanetQuad;
import com.encdata.astronautics.client.CelestialMeshCache.PlanetVertex;
import com.encdata.astronautics.space.CelestialVisualData;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.math.Axis;
import foundry.veil.api.client.render.rendertype.VeilRenderType;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

final class CelestialSurfaceRenderer {
    private static final ResourceLocation CELESTIAL_TYPE = id("celestial");
    private static final ResourceLocation CELESTIAL_MATERIAL_TYPE = id("celestial_material");
    private static final ResourceLocation CELESTIAL_EMISSIVE_TYPE = id("celestial_emissive");
    private static final ResourceLocation CELESTIAL_GLOW_TYPE = id("celestial_glow");
    private static final Map<CelestialVisualData, SurfaceOrientation> ORIENTATIONS = new WeakHashMap<>();
    private static final Quaternionf BODY_ORIENTATION = new Quaternionf();
    private static final Vector3f TO_CAMERA = new Vector3f();
    private static final Vector3f ORIENTED_NORMAL = new Vector3f();
    private static final Vector3f QUAD_NORMAL = new Vector3f();
    private static boolean[] visibleQuads = new boolean[0];
    private static int[] normalGenerations = new int[0];
    private static float[] orientedNormals = new float[0];
    private static PlanetMesh visibleMesh;
    private static CelestialVisualData visibleVisual;
    private static SpaceVec3 visiblePosition;
    private static SpaceVec3 visibleObserver;
    private static long visibleTimeBits;
    private static long visibleRadiusBits;
    private static int normalGeneration;

    private CelestialSurfaceRenderer() {}

    static void renderBodyPass(PoseStack poseStack, MultiBufferSource bufferSource, SpaceVec3 position,
                               double radius, CelestialVisualData visual, SpaceVec3 observerSpace,
                               List<SpaceVec3> suns, double timeDays, boolean emissive, boolean bloomPass,
                               boolean emissivePass) {
        ResourceLocation texture = emissivePass ? visual.emissiveTexture().orElse(null)
                : visual.texture().orElse(null);
        if (texture == null && !emissivePass) texture = visual.emissiveTexture().orElse(null);
        ResourceLocation normalTexture = visual.normalTexture().orElse(null);
        ResourceLocation specularTexture = visual.specularTexture().orElse(null);
        if (position == null || texture == null) return;
        SpaceVec3 relative = position.subtract(observerSpace);
        double distance = Math.sqrt(relative.x() * relative.x() + relative.y() * relative.y()
                + relative.z() * relative.z());
        if (distance < 1.0e-6) return;

        boolean materialPass = !bloomPass && !emissivePass && normalTexture != null && specularTexture != null;
        ResourceLocation renderType = bloomPass ? CELESTIAL_GLOW_TYPE : emissivePass ? CELESTIAL_EMISSIVE_TYPE
                : materialPass ? CELESTIAL_MATERIAL_TYPE : CELESTIAL_TYPE;
        ResourceLocation ringProfile = visual.geometry().rings().isEmpty()
                ? texture : visual.geometry().rings().getFirst().texture();
        Object[] renderParams = materialPass ? new Object[]{texture, normalTexture, specularTexture, ringProfile}
                : new Object[]{texture, ringProfile};
        RenderType celestialType = VeilRenderType.get(renderType, renderParams);
        if (celestialType == null) return;
        VertexConsumer builder = bufferSource.getBuffer(celestialType);

        float projectedRadius = CelestialBodyRenderer.projectedRadiusPixels(radius, distance)
                * AstronauticsClientConfig.PLANET_MESH_DETAIL.get().floatValue();
        int slices;
        int rings;
        if (projectedRadius > 6.7f) {
            slices = 128;
            rings = 64;
        } else if (projectedRadius > 2.5f) {
            slices = 64;
            rings = 32;
        } else if (projectedRadius > 0.67f) {
            slices = 32;
            rings = 16;
        } else if (projectedRadius > 0.17f) {
            slices = 16;
            rings = 8;
        } else {
            slices = 8;
            rings = 4;
        }
        poseStack.pushPose();
        poseStack.translate(relative.x(), relative.y(), relative.z());
        SurfaceOrientation orientation = ORIENTATIONS.computeIfAbsent(visual, CelestialSurfaceRenderer::createOrientation);
        poseStack.mulPose(orientation.poleYaw());
        poseStack.mulPose(orientation.polePitch());
        poseStack.mulPose(orientation.axialTilt());
        float polarScale = (float) (1.0 - Math.clamp(visual.geometry().oblateness(), 0.0, 0.5));
        poseStack.scale(1.0f, polarScale, 1.0f);
        float bodyRotation = visual.rotationAt(timeDays);
        if (visual.rotationPeriod() > 0.0) poseStack.mulPose(Axis.YP.rotation(bodyRotation));

        float meshRadius = (float) Math.max(1.0e-6, radius);
        PlanetMesh mesh = CelestialMeshCache.planetMesh(slices, rings);
        BODY_ORIENTATION.set(orientation.poleYaw()).mul(orientation.polePitch())
                .mul(orientation.axialTilt()).rotateY(bodyRotation);
        PlanetQuad[] quads = mesh.quads();
        long timeBits = Double.doubleToLongBits(timeDays);
        long radiusBits = Double.doubleToLongBits(radius);
        boolean reuseVisibility = mesh == visibleMesh && visual == visibleVisual
                && position == visiblePosition && observerSpace == visibleObserver
                && timeBits == visibleTimeBits && radiusBits == visibleRadiusBits;
        if (!reuseVisibility) {
            if (visibleQuads.length < quads.length) visibleQuads = new boolean[quads.length];
            int vertexCount = mesh.vertexCount();
            if (normalGenerations.length < vertexCount) {
                normalGenerations = new int[vertexCount];
                orientedNormals = new float[vertexCount * 3];
                normalGeneration = 0;
            }
            if (normalGeneration == Integer.MAX_VALUE) {
                java.util.Arrays.fill(normalGenerations, 0);
                normalGeneration = 1;
            } else {
                normalGeneration++;
            }
            TO_CAMERA.set((float) (observerSpace.x() - position.x()),
                    (float) (observerSpace.y() - position.y()),
                    (float) (observerSpace.z() - position.z())).normalize();
            BODY_ORIENTATION.transformInverse(TO_CAMERA);
            for (int index = 0; index < quads.length; index++) {
                visibleQuads[index] = isFrontHemisphere(quads[index], polarScale, TO_CAMERA, QUAD_NORMAL);
            }
            visibleMesh = mesh;
            visibleVisual = visual;
            visiblePosition = position;
            visibleObserver = observerSpace;
            visibleTimeBits = timeBits;
            visibleRadiusBits = radiusBits;
        }
        boolean emittedVertices = false;
        for (int index = 0; index < quads.length; index++) {
            if (!visibleQuads[index]) continue;
            PlanetQuad quad = quads[index];
            vertex(builder, poseStack.last(), quad.first(), meshRadius, relative, visual,
                    emissivePass, bloomPass, polarScale, BODY_ORIENTATION, ORIENTED_NORMAL,
                    normalGenerations, orientedNormals, normalGeneration);
            vertex(builder, poseStack.last(), quad.second(), meshRadius, relative, visual,
                    emissivePass, bloomPass, polarScale, BODY_ORIENTATION, ORIENTED_NORMAL,
                    normalGenerations, orientedNormals, normalGeneration);
            vertex(builder, poseStack.last(), quad.third(), meshRadius, relative, visual,
                    emissivePass, bloomPass, polarScale, BODY_ORIENTATION, ORIENTED_NORMAL,
                    normalGenerations, orientedNormals, normalGeneration);
            vertex(builder, poseStack.last(), quad.fourth(), meshRadius, relative, visual,
                    emissivePass, bloomPass, polarScale, BODY_ORIENTATION, ORIENTED_NORMAL,
                    normalGenerations, orientedNormals, normalGeneration);
            emittedVertices = true;
        }
        poseStack.popPose();
        if (emittedVertices && bufferSource instanceof MultiBufferSource.BufferSource source) {
            CelestialLighting.configureCelestialLighting(position, radius, visual, suns,
                    materialPass, !emissivePass && !bloomPass && !(visual.glow() || emissive),
                    emissivePass && visual.emissiveNightOnly());
            source.endBatch(celestialType);
        }
    }

    private static void vertex(VertexConsumer builder, PoseStack.Pose pose, PlanetVertex vertex, float radius,
                       SpaceVec3 relative,
                       CelestialVisualData visual,
                       boolean emissivePass, boolean bloomPass, float polarScale,
                       Quaternionf orientation, Vector3f orientedNormal,
                       int[] normalGenerations, float[] orientedNormals, int normalGeneration) {
        float x = vertex.x() * radius;
        float y = vertex.y() * radius;
        float z = vertex.z() * radius;
        int index = vertex.index();
        int normalIndex = index * 3;
        if (normalGenerations[index] != normalGeneration) {
            orientedNormal.set(vertex.x(), vertex.y() / polarScale, vertex.z()).normalize();
            orientation.transform(orientedNormal);
            orientedNormals[normalIndex] = orientedNormal.x;
            orientedNormals[normalIndex + 1] = orientedNormal.y;
            orientedNormals[normalIndex + 2] = orientedNormal.z;
            normalGenerations[index] = normalGeneration;
        }
        float nx = orientedNormals[normalIndex];
        float ny = orientedNormals[normalIndex + 1];
        float nz = orientedNormals[normalIndex + 2];
        float corona = 1.0f;
        if (bloomPass) {
            float viewX = (float) -(relative.x() + x);
            float viewY = (float) -(relative.y() + y);
            float viewZ = (float) -(relative.z() + z);
            float viewLength = Math.max(1.0e-5f,
                    (float) Math.sqrt(viewX * viewX + viewY * viewY + viewZ * viewZ));
            float facing = Math.max(0.0f, (nx * viewX + ny * viewY + nz * viewZ) / viewLength);
            corona = (float) Math.pow(1.0f - facing, 2.25);
        }
        int outputAlpha = emissivePass ? Math.clamp(Math.round(255.0f * visual.emissiveStrength()), 0, 255)
                : bloomPass ? Math.clamp(Math.round(255.0f * corona * visual.emissiveStrength()), 0, 255)
                : 255;
        builder.addVertex(pose, x, y, z)
                .setUv(visual.flipHorizontal() ? 1.0f - vertex.u() : vertex.u(), 1.0f - vertex.v())
                .setColor(255, 255, 255, outputAlpha)
                .setNormal(nx, ny, nz);
    }

    private static boolean isFrontHemisphere(PlanetQuad quad, float polarScale,
                                             Vector3f toCamera, Vector3f normal) {
        normal.set(quad.centerX(), quad.centerY() / polarScale, quad.centerZ()).normalize();
        return normal.dot(toCamera) > -0.02f;
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, path);
    }

    private static SurfaceOrientation createOrientation(CelestialVisualData visual) {
        return new SurfaceOrientation(
                Axis.YP.rotation((float) Math.toRadians(visual.geometry().poleYaw())),
                Axis.XP.rotation((float) Math.toRadians(visual.geometry().polePitch())),
                Axis.ZP.rotation((float) Math.toRadians(visual.geometry().axialTilt())));
    }

    private record SurfaceOrientation(Quaternionf poleYaw, Quaternionf polePitch, Quaternionf axialTilt) {}
}
