package com.encdata.astronautics.world;

import com.mojang.serialization.Codec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.CarvingMask;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.carver.CarverConfiguration;
import net.minecraft.world.level.levelgen.carver.CarvingContext;
import net.minecraft.world.level.levelgen.carver.WorldCarver;
import org.apache.commons.lang3.mutable.MutableBoolean;

import java.util.function.Function;

public final class CraterWorldCarver extends WorldCarver<CarverConfiguration> {
    private static final double[] CRATER_DIAMETERS = {75.0, 100.0, 150.0};
    private static final double CRATER_DEPTH_RATIO = 0.28;
    private static final double FLOOR_RADIUS_RATIO = 0.25;

    public CraterWorldCarver(Codec<CarverConfiguration> codec) {
        super(codec);
    }

    @Override
    public boolean carve(CarvingContext context, CarverConfiguration configuration, ChunkAccess chunk,
                         Function<BlockPos, Holder<Biome>> biomeAccessor, RandomSource random,
                         Aquifer aquifer, ChunkPos chunkPos, CarvingMask carvingMask) {
        double radius = CRATER_DIAMETERS[random.nextInt(CRATER_DIAMETERS.length)] * 0.5;
        double depth = radius * CRATER_DEPTH_RATIO;
        double centerX = chunkPos.getMiddleBlockX() + 0.5;
        double centerZ = chunkPos.getMiddleBlockZ() + 0.5;
        ChunkPos target = chunk.getPos();
        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        BlockPos.MutableBlockPos below = new BlockPos.MutableBlockPos();
        boolean carved = false;

        for (int localX = 0; localX < 16; localX++) {
            int x = target.getBlockX(localX);
            double dx = x + 0.5 - centerX;
            for (int localZ = 0; localZ < 16; localZ++) {
                int z = target.getBlockZ(localZ);
                double dz = z + 0.5 - centerZ;
                double distance = Math.sqrt(dx * dx + dz * dz) / radius;
                if (distance >= 1.0) continue;

                int surfaceY = chunk.getHeight(Heightmap.Types.WORLD_SURFACE_WG, x, z);
                double floor = 1.0 - smoothStep(FLOOR_RADIUS_RATIO, 1.0, distance);
                int craterFloor = surfaceY - (int) Math.ceil(depth * floor);
                MutableBoolean reachedSurface = new MutableBoolean(false);
                for (int y = surfaceY; y > craterFloor; y--) {
                    if (carvingMask.get(localX, y, localZ)) continue;
                    carvingMask.set(localX, y, localZ);
                    position.set(x, y, z);
                    carved |= carveBlock(context, configuration, chunk, biomeAccessor, carvingMask,
                            position, below, aquifer, reachedSurface);
                }
            }
        }

        return carved;
    }

    @Override
    public boolean isStartChunk(CarverConfiguration configuration, RandomSource random) {
        return random.nextFloat() <= configuration.probability;
    }

    private static double smoothStep(double edge0, double edge1, double value) {
        double t = Math.clamp((value - edge0) / (edge1 - edge0), 0.0, 1.0);
        return t * t * (3.0 - 2.0 * t);
    }
}
