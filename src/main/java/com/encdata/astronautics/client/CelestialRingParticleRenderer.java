package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.space.BlackHolePhysics;
import com.encdata.astronautics.space.CelestialRingData;
import com.encdata.astronautics.space.CelestialVisualData;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.MeshData;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.mojang.blaze3d.vertex.VertexFormat;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.rendertype.VeilRenderType;
import foundry.veil.api.client.render.shader.program.ShaderProgram;
import foundry.veil.api.client.render.vertex.VertexArray;
import foundry.veil.api.client.render.vertex.VertexArrayBuilder;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.lwjgl.opengl.GL11C;
import org.lwjgl.opengl.GL15C;
import org.lwjgl.opengl.GL30C;
import org.lwjgl.opengl.GL42C;
import org.lwjgl.opengl.GL43C;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

final class CelestialRingParticleRenderer {
    private static final int INSTANCE_FLOATS = 14;
    private static final int INSTANCE_STRIDE = INSTANCE_FLOATS * Float.BYTES;
    private static final int PARTICLES_PER_TILE = 640;
    private static final int TILE_SAMPLE_STRIDE = 11;
    private static final double TILE_SIZE = 4.0;
    static final double PARTICLE_PATCH_RADIUS = 20.0;
    private static final double MAX_DETAIL_DISTANCE = 2000.0;
    private static final double MAX_DISTANCE = 3000.0;
    private static final double MAX_LOD_SCALE = 15.0;
    private static final double SIMULATION_SECONDS_PER_DAY = 1200.0;
    private static final int MAX_CACHED_TILES = 256;
    private static final int MAX_CACHED_PATCHES = 4;
    private static final int MAX_CACHED_ALPHA_TEXTURES = 16;
    private static final int COMPUTE_GROUP_SIZE = 256;
    private static final int MAX_TILE_RANGE = (int) Math.ceil(PARTICLE_PATCH_RADIUS / TILE_SIZE) + 1;
    private static final int MAX_INSTANCE_COUNT =
            (MAX_TILE_RANGE * 2 + 1) * (MAX_TILE_RANGE * 2 + 1) * PARTICLES_PER_TILE;
    private static final double PATCH_SAMPLE_MARGIN = 4.0 * Math.sqrt(2.0);
    private static final Quaternionf RANDOM_ROTATION = new Quaternionf();
    private static final Random RANDOM = new Random();
    private static final Map<TileKey, float[]> TILE_SAMPLES =
            new LinkedHashMap<TileKey, float[]>(MAX_CACHED_TILES, 0.75f, true) {

                @Override
                protected boolean removeEldestEntry(Map.Entry<TileKey, float[]> eldest) {
                    return this.size() > MAX_CACHED_TILES;
                }
            };
    private static final Map<RingKey, GpuPatch> GPU_PATCHES =
            new LinkedHashMap<RingKey, GpuPatch>(MAX_CACHED_PATCHES, 0.75f, true);
    private static final AlphaTexture MISSING_ALPHA_TEXTURE = new AlphaTexture(0, 0, new byte[0]);
    private static final Map<ResourceLocation, AlphaTexture> ALPHA_TEXTURES =
            new LinkedHashMap<ResourceLocation, AlphaTexture>(MAX_CACHED_ALPHA_TEXTURES, 0.75f, true) {

                @Override
                protected boolean removeEldestEntry(Map.Entry<ResourceLocation, AlphaTexture> eldest) {
                    return this.size() > MAX_CACHED_ALPHA_TEXTURES;
                }
            };
    private static ByteBuffer instanceData =
            MemoryUtil.memAlloc(INSTANCE_STRIDE * MAX_INSTANCE_COUNT);
    private static final ResourceLocation CULL_SHADER;

    private CelestialRingParticleRenderer() {}

    static void render(
            SpaceVec3 bodyPosition,
            SpaceVec3 relative,
            SpaceVec3 sun,
            CelestialRingData ring,
            CelestialVisualData visual,
            Quaternionf ringOrientation,
            ParticlePatch patch,
            double renderScale,
            double bodyRadius,
            double timeDays,
            double bodyMass,
            double modelBodyRadius,
            double surfaceGravity) {
        if (patch == null || patch.fade() <= 0.0f || renderScale <= 0.0) {
            return;
        }
        double patchCenterX = (double) patch.center().x / renderScale;
        double patchCenterZ = (double) patch.center().z / renderScale;
        int centerTileX = (int) Math.floor(patchCenterX / TILE_SIZE);
        int centerTileZ = (int) Math.floor(patchCenterZ / TILE_SIZE);
        RingKey key =
                new RingKey(ring.texture(), ring.innerRadius(), ring.outerRadius(), ring.thickness(),
                        bodyMass, modelBodyRadius, surfaceGravity);
        GpuPatch patchMesh = getGpuPatch(key);
        if (patchMesh.centerTileX != centerTileX || patchMesh.centerTileZ != centerTileZ) {
            uploadPatch(patchMesh, key, centerTileX, centerTileZ, patchCenterX, patchCenterZ);
        }
        if (patchMesh.instanceCount == 0) {
            return;
        }
        boolean compute = useComputeCulling() && dispatchCull(patchMesh, patch);
        String renderTypeName =
                compute ? "celestial_ring_particles" : "celestial_ring_particles_fallback";
        RenderType renderType =
                VeilRenderType.get(
                        ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, renderTypeName),
                        ring.texture());
        if (renderType == null) {
            return;
        }
        ResourceLocation shaderId =
                ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, renderTypeName);
        ShaderProgram shader = VeilRenderSystem.setShader(shaderId);
        if (shader == null && compute) {
            compute = false;
            renderTypeName = "celestial_ring_particles_fallback";
            renderType =
                    VeilRenderType.get(
                            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, renderTypeName),
                            ring.texture());
            if (renderType == null) {
                return;
            }
            shader =
                    VeilRenderSystem.setShader(
                            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, renderTypeName));
        }
        if (shader == null) {
            throw new IllegalStateException("Missing celestial ring particle shader");
        }
        CelestialShaderUniforms.setVector(
                shader, "SunDirection", CelestialLighting.sunDirection(bodyPosition, sun));
        CelestialShaderUniforms.setVector(shader, "SunColor", CelestialLighting.starColor(sun));
        CelestialShaderUniforms.setFloat(
                shader,
                "SunIrradiance",
                (float) (sun == null ? 0.0f : (float) CelestialLighting.irradianceAt(bodyPosition, sun)));
        CelestialShaderUniforms.setVector(
                shader,
                "BodyRenderPosition",
                (float) relative.x(),
                (float) relative.y(),
                (float) relative.z());
        CelestialShaderUniforms.setVector(
                shader,
                "RingRotation",
                (float) ringOrientation.x,
                (float) ringOrientation.y,
                (float) ringOrientation.z,
                (float) ringOrientation.w);
        CelestialShaderUniforms.setFloat(shader, "RingScale", (float) renderScale);
        CelestialShaderUniforms.setFloat(shader, "SimulationTimeSeconds",
                (float) (timeDays * SIMULATION_SECONDS_PER_DAY));
        double referenceAngularSpeed = ring.rotationPeriod() > 0.0
                ? Math.PI * 2.0 / (ring.rotationPeriod() * SIMULATION_SECONDS_PER_DAY)
                : 0.0;
        CelestialShaderUniforms.setFloat(shader, "ReferenceAngularSpeed", (float) referenceAngularSpeed);
        CelestialShaderUniforms.setFloat(shader, "CubeSize", (float) (0.125f * patch.lodScale()));
        CelestialShaderUniforms.setVector(
                shader, "PatchCenterLocal", (float) patchCenterX, 0.0f, (float) patchCenterZ);
        CelestialShaderUniforms.setFloat(shader, "PatchRadius", (float) PARTICLE_PATCH_RADIUS);
        if (!compute) {
            CelestialShaderUniforms.setFloat(
                    shader, "RingDensity", 1.0f / (patch.lodScale() * patch.lodScale()));
        }
        CelestialShaderUniforms.setFloat(shader, "BodyRadius", (float) bodyRadius);
        CelestialShaderUniforms.setFloat(shader, "RingAmbient", (float) visual.lighting().ambient());
        CelestialShaderUniforms.setFloat(shader, "RingDiffuse", (float) visual.lighting().diffuse());
        CelestialShaderUniforms.setFloat(shader, "RingOpacity", (float) ring.opacity());
        CelestialShaderUniforms.setFloat(shader, "RingFade", (float) patch.fade());
        patchMesh.vertexArray.bind();
        if (compute) {
            int previousStorageBuffer = GL11C.glGetInteger(37075);
            int previousStorage0 = GL30C.glGetIntegeri(37075, 0);
            int previousStorage1 = GL30C.glGetIntegeri(37075, 1);
            int previousIndirectBuffer = GL11C.glGetInteger(36675);
            try {
                GL43C.glBindBufferBase(37074, 0, patchMesh.instanceBuffer);
                GL43C.glBindBufferBase(37074, 1, patchMesh.visibleBuffer);
                GL15C.glBindBuffer(36671, patchMesh.commandBuffer);
                patchMesh.vertexArray.drawIndirectWithRenderType(renderType, 0L, 1, 0);
            } finally {
                GL43C.glBindBufferBase(37074, 0, previousStorage0);
                GL43C.glBindBufferBase(37074, 1, previousStorage1);
                GL15C.glBindBuffer(37074, previousStorageBuffer);
                GL15C.glBindBuffer(36671, previousIndirectBuffer);
            }
        } else {
            patchMesh.vertexArray.drawInstancedWithRenderType(renderType, patchMesh.instanceCount);
        }
        VertexArray.unbind();
    }

    private static boolean useComputeCulling() {
        return VeilRenderSystem.computeSupported()
                && VeilRenderSystem.shaderStorageBufferSupported()
                && VeilRenderSystem.multiDrawIndirectSupported();
    }

    private static boolean dispatchCull(GpuPatch patch, ParticlePatch particlePatch) {
        float density = 1.0f / (particlePatch.lodScale() * particlePatch.lodScale());
        if (Float.floatToIntBits(patch.culledDensity) == Float.floatToIntBits(density)) {
            return true;
        }
        ShaderProgram shader = VeilRenderSystem.setShader(CULL_SHADER);
        if (shader == null || !shader.isCompute()) {
            return false;
        }
        int previousStorageBuffer = GL11C.glGetInteger(37075);
        int previousStorage0 = GL30C.glGetIntegeri(37075, 0);
        int previousStorage1 = GL30C.glGetIntegeri(37075, 1);
        int previousStorage2 = GL30C.glGetIntegeri(37075, 2);
        int previousIndirectBuffer = GL11C.glGetInteger(36675);
        try (MemoryStack stack = MemoryStack.stackPush(); ) {
            GL15C.glBindBuffer(36671, patch.commandBuffer);
            GL15C.glBufferSubData(36671, 4L, stack.callocInt(1));
            GL15C.glBindBuffer(36671, previousIndirectBuffer);
        }
        GL43C.glBindBufferBase(37074, 0, patch.instanceBuffer);
        GL43C.glBindBufferBase(37074, 1, patch.visibleBuffer);
        GL43C.glBindBufferBase(37074, 2, patch.commandBuffer);
        CelestialShaderUniforms.setFloat(shader, "RingDensity", density);
        shader.bind();
        GL43C.glDispatchCompute(
                (patch.instanceCount + COMPUTE_GROUP_SIZE - 1) / COMPUTE_GROUP_SIZE, 1, 1);
        GL42C.glMemoryBarrier(8257);
        patch.culledDensity = density;
        GL43C.glBindBufferBase(37074, 0, previousStorage0);
        GL43C.glBindBufferBase(37074, 1, previousStorage1);
        GL43C.glBindBufferBase(37074, 2, previousStorage2);
        GL15C.glBindBuffer(37074, previousStorageBuffer);
        return true;
    }

    private static GpuPatch getGpuPatch(RingKey key) {
        RenderSystem.assertOnRenderThread();
        GpuPatch patch = GPU_PATCHES.get(key);
        if (patch != null) {
            return patch;
        }
        patch = createGpuPatch();
        GPU_PATCHES.put(key, patch);
        if (GPU_PATCHES.size() > MAX_CACHED_PATCHES) {
            RingKey eldestKey = GPU_PATCHES.keySet().iterator().next();
            GPU_PATCHES.remove((Object) eldestKey).vertexArray.free();
        }
        return patch;
    }

    private static GpuPatch createGpuPatch() {
        RenderSystem.assertOnRenderThread();
        VertexArray vertexArray = VertexArray.create();
        MeshData cube = createCubeMesh();
        vertexArray.upload(cube, VertexArray.DrawUsage.STATIC);
        int instanceBuffer = vertexArray.getOrCreateBuffer(2);
        int visibleBuffer = vertexArray.getOrCreateBuffer(3);
        int commandBuffer = vertexArray.getOrCreateBuffer(4);
        int previousStorageBuffer = GL11C.glGetInteger(37075);
        int previousIndirectBuffer = GL11C.glGetInteger(36675);
        GL15C.glBindBuffer(37074, visibleBuffer);
        GL15C.glBufferData(37074, (long) MAX_INSTANCE_COUNT * Integer.BYTES, 35048);
        ByteBuffer commandData = MemoryUtil.memAlloc(5 * Integer.BYTES);
        try {
            commandData
                    .putInt(vertexArray.getIndexCount())
                    .putInt(0)
                    .putInt(0)
                    .putInt(0)
                    .putInt(0)
                    .flip();
            GL15C.glBindBuffer(36671, commandBuffer);
            GL15C.glBufferData(36671, commandData, 35048);
            GL15C.glBindBuffer(36671, 0);
        } finally {
            MemoryUtil.memFree(commandData);
        }
        GL15C.glBindBuffer(37074, previousStorageBuffer);
        GL15C.glBindBuffer(36671, previousIndirectBuffer);
        VertexArrayBuilder builder = vertexArray.editFormat();
        builder
                .defineVertexBuffer(2, instanceBuffer, 0, INSTANCE_STRIDE, 1)
                .setVertexAttribute(4, 2, 3, VertexArrayBuilder.DataType.FLOAT, false, 0)
                .setVertexAttribute(5, 2, 4, VertexArrayBuilder.DataType.FLOAT, false, 12)
                .setVertexAttribute(6, 2, 1, VertexArrayBuilder.DataType.FLOAT, false, 28)
                .setVertexAttribute(7, 2, 2, VertexArrayBuilder.DataType.FLOAT, false, 32)
                .setVertexAttribute(8, 2, 1, VertexArrayBuilder.DataType.FLOAT, false, 40)
                .setVertexAttribute(9, 2, 1, VertexArrayBuilder.DataType.FLOAT, false, 44)
                .setVertexAttribute(10, 2, 1, VertexArrayBuilder.DataType.FLOAT, false, 48)
                .setVertexAttribute(11, 2, 1, VertexArrayBuilder.DataType.FLOAT, false, 52);
        VertexArray.unbind();
        return new GpuPatch(vertexArray, instanceBuffer, visibleBuffer, commandBuffer);
    }

    private static void uploadPatch(
            GpuPatch patch,
            RingKey key,
            int centerTileX,
            int centerTileZ,
            double patchCenterX,
            double patchCenterZ) {
        instanceData.clear();
        int instanceCount = 0;
        int tileRange = MAX_TILE_RANGE;
        double inclusionRadius = PARTICLE_PATCH_RADIUS + PATCH_SAMPLE_MARGIN;
        double inclusionRadiusSquared = inclusionRadius * inclusionRadius;
        double halfThickness = Math.min((double) key.thickness, 20.0) * 0.5;
        double outerMinusInner = Math.max(key.outerRadius - key.innerRadius, 1.0E-5);
        AlphaTexture alphaTexture = alphaTexture(key.texture);
        double gravitationalParameter = BlackHolePhysics.GRAVITATIONAL_CONSTANT * key.mass;
        double metresPerModelUnit = metresPerModelUnit(key);
        for (int tileZ = centerTileZ - tileRange; tileZ <= centerTileZ + tileRange; ++tileZ) {
            for (int tileX = centerTileX - tileRange; tileX <= centerTileX + tileRange; ++tileX) {
                float[] samples = tileSamples(key.texture, tileX, tileZ);
                for (int particle = 0; particle < PARTICLES_PER_TILE; ++particle) {
                    double radius;
                    int sampleOffset = particle * TILE_SAMPLE_STRIDE;
                    float localX = (float) ((tileX + samples[sampleOffset]) * TILE_SIZE);
                    double deltaX = (double) localX - patchCenterX;
                    float localZ = (float) ((tileZ + samples[sampleOffset + 2]) * TILE_SIZE);
                    double deltaZ = (double) localZ - patchCenterZ;
                    if (deltaX * deltaX + deltaZ * deltaZ > inclusionRadiusSquared
                            || (radius = Math.sqrt(localX * localX + localZ * localZ)) < key.innerRadius
                            || radius > key.outerRadius) continue;
                    float localY = (float) ((double) samples[sampleOffset + 1] * halfThickness);
                    float radialUv = (float) ((radius - key.innerRadius) / outerMinusInner);
                    float angleUv = (float) (Math.atan2(localZ, localX) / (Math.PI * 2) + 0.5);
                    float densityThreshold = samples[sampleOffset + 8];
                    if (alphaTexture != null) {
                        if (densityThreshold >= alphaTexture.sample(radialUv, angleUv)) continue;
                        densityThreshold = 0.0f;
                    }
                    double angularSpeed = orbitalAngularSpeed(radius, metresPerModelUnit, gravitationalParameter);
                    instanceData.putFloat(localX);
                    instanceData.putFloat(localY);
                    instanceData.putFloat(localZ);
                    instanceData.putFloat(samples[sampleOffset + 3]);
                    instanceData.putFloat(samples[sampleOffset + 4]);
                    instanceData.putFloat(samples[sampleOffset + 5]);
                    instanceData.putFloat(samples[sampleOffset + 6]);
                    instanceData.putFloat(samples[sampleOffset + 7]);
                    instanceData.putFloat(radialUv);
                    instanceData.putFloat(angleUv);
                    instanceData.putFloat(densityThreshold);
                    instanceData.putFloat(samples[sampleOffset + 9]);
                    instanceData.putFloat(samples[sampleOffset + 10]);
                    instanceData.putFloat((float) angularSpeed);
                    ++instanceCount;
                }
            }
        }
        instanceData.flip();
        VertexArray.upload(patch.instanceBuffer, instanceData, VertexArray.DrawUsage.STREAM);
        patch.centerTileX = centerTileX;
        patch.centerTileZ = centerTileZ;
        patch.instanceCount = instanceCount;
        patch.culledDensity = Float.NaN;
    }

    private static MeshData createCubeMesh() {
        BufferBuilder builder =
                Tesselator.getInstance()
                        .begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.POSITION_TEX_COLOR_NORMAL);
        cubeFace(
                builder,
                0.0f,
                0.0f,
                1.0f,
                new float[][] {
                    {-1.0f, -1.0f, 1.0f}, {1.0f, -1.0f, 1.0f}, {1.0f, 1.0f, 1.0f}, {-1.0f, 1.0f, 1.0f}
                });
        cubeFace(
                builder,
                0.0f,
                0.0f,
                -1.0f,
                new float[][] {
                    {1.0f, -1.0f, -1.0f}, {-1.0f, -1.0f, -1.0f}, {-1.0f, 1.0f, -1.0f}, {1.0f, 1.0f, -1.0f}
                });
        cubeFace(
                builder,
                1.0f,
                0.0f,
                0.0f,
                new float[][] {
                    {1.0f, -1.0f, 1.0f}, {1.0f, -1.0f, -1.0f}, {1.0f, 1.0f, -1.0f}, {1.0f, 1.0f, 1.0f}
                });
        cubeFace(
                builder,
                -1.0f,
                0.0f,
                0.0f,
                new float[][] {
                    {-1.0f, -1.0f, -1.0f}, {-1.0f, -1.0f, 1.0f}, {-1.0f, 1.0f, 1.0f}, {-1.0f, 1.0f, -1.0f}
                });
        cubeFace(
                builder,
                0.0f,
                1.0f,
                0.0f,
                new float[][] {
                    {-1.0f, 1.0f, 1.0f}, {1.0f, 1.0f, 1.0f}, {1.0f, 1.0f, -1.0f}, {-1.0f, 1.0f, -1.0f}
                });
        cubeFace(
                builder,
                0.0f,
                -1.0f,
                0.0f,
                new float[][] {
                    {-1.0f, -1.0f, -1.0f}, {1.0f, -1.0f, -1.0f}, {1.0f, -1.0f, 1.0f}, {-1.0f, -1.0f, 1.0f}
                });
        return builder.buildOrThrow();
    }

    private static void cubeFace(
            VertexConsumer builder, float nx, float ny, float nz, float[][] vertices) {
        for (int index = 0; index < vertices.length; ++index) {
            float[] vertex = vertices[index];
            builder
                    .addVertex(vertex[0] * 0.5f, vertex[1] * 0.5f, vertex[2] * 0.5f)
                    .setUv(index == 1 || index == 2 ? 1.0f : 0.0f, index >= 2 ? 1.0f : 0.0f)
                    .setColor(255, 255, 255, 255)
                    .setNormal(nx, ny, nz);
        }
    }

    private static long tileSeed(int textureHash, int tileX, int tileZ) {
        long value =
                Integer.toUnsignedLong(textureHash)
                        ^ (long) tileX * -7046029254386353131L
                        ^ (long) tileZ * -4417276706812531889L;
        value ^= value >>> 30;
        value *= -4658895280553007687L;
        value ^= value >>> 27;
        return (value *= -7723592293110705685L) ^ value >>> 31;
    }

    private static double metresPerModelUnit(RingKey key) {
        double gravitationalParameter = BlackHolePhysics.GRAVITATIONAL_CONSTANT * key.mass;
        if (gravitationalParameter <= 0.0 || key.surfaceGravity <= 0.0 || key.modelBodyRadius <= 0.0) {
            return 0.0;
        }
        double physicalBodyRadius = Math.sqrt(gravitationalParameter / key.surfaceGravity);
        return physicalBodyRadius / key.modelBodyRadius;
    }

    private static double orbitalAngularSpeed(
            double radiusModelUnits, double metresPerModelUnit, double gravitationalParameter) {
        double radiusMetres = radiusModelUnits * metresPerModelUnit;
        return radiusMetres > 0.0 && gravitationalParameter > 0.0
                ? Math.sqrt(gravitationalParameter / (radiusMetres * radiusMetres * radiusMetres))
                : 0.0;
    }

    private static float[] tileSamples(ResourceLocation texture, int tileX, int tileZ) {
        TileKey key = new TileKey(texture, tileX, tileZ);
        return TILE_SAMPLES.computeIfAbsent(
                key,
                ignored -> {
                    float[] samples = new float[PARTICLES_PER_TILE * TILE_SAMPLE_STRIDE];
                    RANDOM.setSeed(tileSeed(texture.hashCode(), tileX, tileZ));
                    for (int particle = 0; particle < PARTICLES_PER_TILE; ++particle) {
                        int offset = particle * TILE_SAMPLE_STRIDE;
                        samples[offset] = RANDOM.nextFloat();
                        double verticalSample;
                        do {
                            verticalSample = RANDOM.nextGaussian() / 3.0;
                        } while (Math.abs(verticalSample) > 1.0);
                        samples[offset + 1] = (float) verticalSample;
                        samples[offset + 2] = RANDOM.nextFloat();
                        RANDOM_ROTATION.rotationXYZ(
                                RANDOM.nextFloat() * ((float) Math.PI * 2),
                                RANDOM.nextFloat() * ((float) Math.PI * 2),
                                RANDOM.nextFloat() * ((float) Math.PI * 2));
                        samples[offset + 3] = RANDOM_ROTATION.x;
                        samples[offset + 4] = RANDOM_ROTATION.y;
                        samples[offset + 5] = RANDOM_ROTATION.z;
                        samples[offset + 6] = RANDOM_ROTATION.w;
                        samples[offset + 7] = 0.55f + RANDOM.nextFloat() * 0.9f;
                        samples[offset + 8] = RANDOM.nextFloat();
                        samples[offset + 9] = RANDOM.nextFloat();
                        samples[offset + 10] = RANDOM.nextFloat();
                    }
                    return samples;
                });
    }

    private static AlphaTexture alphaTexture(ResourceLocation texture) {
        AlphaTexture cached = ALPHA_TEXTURES.get(texture);
        if (cached != null) return cached == MISSING_ALPHA_TEXTURE ? null : cached;
        var resource = Minecraft.getInstance().getResourceManager().getResource(texture).orElse(null);
        if (resource == null) {
            Astronautics.LOGGER.warn("could not read ring texture alpha {}", texture);
            ALPHA_TEXTURES.put(texture, MISSING_ALPHA_TEXTURE);
            return null;
        }
        try (InputStream input = resource.open(); NativeImage image = NativeImage.read(input)) {
            int width = Math.min(image.getWidth(), 2048);
            int height = Math.min(image.getHeight(), 2048);
            byte[] alpha = new byte[width * height];
            for (int y = 0; y < height; ++y) {
                for (int x = 0; x < width; ++x) {
                    int sourceX = x * image.getWidth() / width;
                    int sourceY = y * image.getHeight() / height;
                    alpha[y * width + x] = (byte) (image.getPixelRGBA(sourceX, sourceY) >>> 24);
                }
            }
            AlphaTexture loaded = new AlphaTexture(width, height, alpha);
            ALPHA_TEXTURES.put(texture, loaded);
            return loaded;
        } catch (IOException exception) {
            Astronautics.LOGGER.warn("could not read ring texture alpha {}", texture, exception);
            ALPHA_TEXTURES.put(texture, MISSING_ALPHA_TEXTURE);
            return null;
        }
    }

    static void clearAlphaTextures() {
        ALPHA_TEXTURES.clear();
        for (GpuPatch patch : GPU_PATCHES.values()) {
            patch.centerTileX = Integer.MIN_VALUE;
            patch.centerTileZ = Integer.MIN_VALUE;
        }
    }

    static ParticlePatch particlePatch(
            Quaternionf orientation, SpaceVec3 relative, double inner, double outer, double renderScale) {
        Vector3f observerLocal =
                new Vector3f((float) (-relative.x()), (float) (-relative.y()), (float) (-relative.z()));
        new Quaternionf(orientation).conjugate().transform(observerLocal);
        float radial =
                (float) Math.sqrt(observerLocal.x * observerLocal.x + observerLocal.z * observerLocal.z);
        float nearestRadius =
                Math.clamp(radial, (float) (inner * renderScale), (float) (outer * renderScale));
        float radialDistance = Math.abs(radial - nearestRadius);
        float altitude = Math.abs(observerLocal.y);
        double distance = Math.hypot(radialDistance, altitude) / renderScale;
        if (distance >= MAX_DISTANCE) {
            return null;
        }
        if (radial > 1.0E-5f && nearestRadius != radial) {
            observerLocal.x *= nearestRadius / radial;
            observerLocal.z *= nearestRadius / radial;
        }
        float fade =
                1.0f - smoothstep((float) (MAX_DISTANCE * 0.9), (float) MAX_DISTANCE, (float) distance);
        float lodProgress =
                smoothstep((float) MAX_DETAIL_DISTANCE, (float) MAX_DISTANCE, (float) distance);
        float lodScale = 1.0f + (float) (MAX_LOD_SCALE - 1.0) * lodProgress;
        return new ParticlePatch(new Vector3f(observerLocal.x, 0.0f, observerLocal.z), fade, lodScale);
    }

    private static float smoothstep(float edge0, float edge1, float value) {
        float t = Math.clamp((value - edge0) / (edge1 - edge0), 0.0f, 1.0f);
        return t * t * (3.0f - 2.0f * t);
    }

    static {
        CULL_SHADER =
                ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "celestial_ring_particles_cull");
    }

    record ParticlePatch(Vector3f center, float fade, float lodScale) {}

    private record RingKey(
            ResourceLocation texture,
            double innerRadius,
            double outerRadius,
            float thickness,
            double mass,
            double modelBodyRadius,
            double surfaceGravity) {}

    private record AlphaTexture(int width, int height, byte[] alpha) {
        private float sample(float u, float v) {
            float imageX = Math.clamp(u * this.width - 0.5f, 0.0f, this.width - 1.0f);
            float imageY = v * this.height - 0.5f;
            int x0 = (int) Math.floor(imageX);
            int y0 = (int) Math.floor(imageY);
            float xFraction = imageX - x0;
            float yFraction = imageY - y0;
            int y1 = (y0 + 1) % this.height;
            y0 = Math.floorMod(y0, this.height);
            int x1 = Math.min(x0 + 1, this.width - 1);
            float lower = alphaAt(x0, y0) + (alphaAt(x1, y0) - alphaAt(x0, y0)) * xFraction;
            float upper = alphaAt(x0, y1) + (alphaAt(x1, y1) - alphaAt(x0, y1)) * xFraction;
            return lower + (upper - lower) * yFraction;
        }

        private float alphaAt(int x, int y) {
            return Byte.toUnsignedInt(this.alpha[y * this.width + x]) / 255.0f;
        }
    }

    private static final class GpuPatch {
        private final VertexArray vertexArray;
        private final int instanceBuffer;
        private final int visibleBuffer;
        private final int commandBuffer;
        private int centerTileX = Integer.MIN_VALUE;
        private int centerTileZ = Integer.MIN_VALUE;
        private int instanceCount;
        private float culledDensity = Float.NaN;

        private GpuPatch(
                VertexArray vertexArray, int instanceBuffer, int visibleBuffer, int commandBuffer) {
            this.vertexArray = vertexArray;
            this.instanceBuffer = instanceBuffer;
            this.visibleBuffer = visibleBuffer;
            this.commandBuffer = commandBuffer;
        }
    }

    private record TileKey(ResourceLocation texture, int x, int z) {}
}
