package com.encdata.astronautics.space;

import com.encdata.astronautics.Astronautics;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.HoldingSubLevel;
import dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunk;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelStorage;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import org.joml.Vector3d;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class OrbitingShips {
    private static final double KEEP_ALIVE_DISTANCE = SpaceConstants.SHIP_TRACKING_RANGE;
    private static final List<PlanetObserver> OBSERVERS = new ArrayList<>();
    private static final Set<UUID> MISSING_HOLDING_POINTERS = new HashSet<>();
    private static ServerLevel spaceLevel;

    private OrbitingShips() {}

    public static void tick(ServerLevel level) {
        spaceLevel = level;
        OBSERVERS.clear();

        double timeDays = level.getDayTime() / 24000.0;
        for (ServerLevel observerLevel : level.getServer().getAllLevels()) {
            if (SpaceConstants.isSpace(observerLevel) || observerLevel.players().isEmpty()) continue;

            CelestialBodyData body = SpaceCatalog.bodyForDimension(observerLevel.dimension()).orElse(null);
            if (body == null) continue;

            SpacePosition position = PlanetTransitions.bodyPosition(body, timeDays);
            if (position != null) {
                double maxDistance = body.radius() + KEEP_ALIVE_DISTANCE;
                BigInteger maxGridDelta = BigDecimal.valueOf(maxDistance)
                        .divideToIntegralValue(BigDecimal.valueOf(SpacePosition.GRID_SIZE))
                        .toBigInteger().add(BigInteger.ONE);
                OBSERVERS.add(new PlanetObserver(position, maxDistance, maxGridDelta));
            }
        }

        if (OBSERVERS.isEmpty()) return;

        if (!(SubLevelContainer.getContainer(level) instanceof ServerSubLevelContainer container)) return;
        SpaceGridDirectory directory = SpaceGridDirectory.get(level);
        Set<UUID> activeShips = new HashSet<>();
        for (ServerLevel serverLevel : level.getServer().getAllLevels()) {
            if (SpaceConstants.isGridLevel(serverLevel.dimension())) continue;
            SubLevelContainer levelContainer = SubLevelContainer.getContainer(serverLevel);
            if (levelContainer == null) continue;
            for (SubLevel subLevel : levelContainer.getAllSubLevels()) {
                activeShips.add(subLevel.getUniqueId());
            }
        }

        Map<SpaceGridAddress, SpaceGridShipData> gridData = new HashMap<>();
        directory.forEachShipAddress((shipId, address) -> {
            if (activeShips.contains(shipId) || AsteroidFields.isRock(shipId) || !couldBeNearPlanet(address)) return;

            SpaceGridShipData data = gridData.computeIfAbsent(address, grid ->
                    SpaceGridShipData.get(SpaceGridLevelFactory.getOrCreate(level.getServer(), grid)));
            SpaceGridShipState state = data.get(shipId);
            if (state == null) return;

            SpacePosition position = new SpacePosition(address, state.x(), state.y(), state.z());
            if (!nearAnyPlanet(position)) return;

            GlobalSavedSubLevelPointer pointer = holdingPointer(level, container, directory, data, shipId,
                    address, state);
            if (pointer == null) return;

            data.setHoldingChunk(shipId, pointer.chunkPos());
            container.getHoldingChunkMap().snatchAndLoad(pointer, shipId);
        });
    }

    public static boolean shouldKeepLoaded(ServerSubLevel ship) {
        if (ship.getLevel() != spaceLevel || OBSERVERS.isEmpty()) return false;
        return nearAnyPlanet(SpaceProjection.shipPosition(ship));
    }

    public static void recordHoldingChunk(ServerSubLevel ship, ChunkPos chunkPos) {
        ServerLevel level = ship.getLevel();
        if (!SpaceConstants.SPACE_LEVEL.equals(level.dimension()) || AsteroidFields.isRock(ship)) return;

        SpaceGridDirectory directory = SpaceGridDirectory.get(level);
        SpaceGridAddress address = directory.shipAddress(ship.getUniqueId());
        if (address == null) return;

        SpaceGridShipData.get(SpaceGridLevelFactory.getOrCreate(level.getServer(), address))
                .setHoldingChunk(ship.getUniqueId(), chunkPos);
        MISSING_HOLDING_POINTERS.remove(ship.getUniqueId());
    }

    public static void recordHoldingPointer(ServerLevel level, UUID shipId, ChunkPos chunkPos) {
        if (!SpaceConstants.SPACE_LEVEL.equals(level.dimension()) || AsteroidFields.isRock(shipId)) return;

        SpaceGridDirectory directory = SpaceGridDirectory.get(level);
        SpaceGridAddress address = directory.shipAddress(shipId);
        if (address == null) return;

        SpaceGridShipData.get(SpaceGridLevelFactory.getOrCreate(level.getServer(), address))
                .setHoldingChunk(shipId, chunkPos);
        MISSING_HOLDING_POINTERS.remove(shipId);
    }

    public static void clear(ServerLevel level) {
        if (spaceLevel != level) return;
        clear();
    }

    public static void clear() {
        spaceLevel = null;
        OBSERVERS.clear();
        MISSING_HOLDING_POINTERS.clear();
    }

    private static boolean nearAnyPlanet(SpacePosition position) {
        for (PlanetObserver observer : OBSERVERS) {
            if (observer.position().deltaWithin(position, observer.maxDistance()).isPresent()) return true;
        }
        return false;
    }

    private static boolean couldBeNearPlanet(SpaceGridAddress address) {
        for (PlanetObserver observer : OBSERVERS) {
            BigInteger maxGridDelta = observer.maxGridDelta();
            if (address.x().subtract(observer.position().grid().x()).abs().compareTo(maxGridDelta) <= 0
                    && address.y().subtract(observer.position().grid().y()).abs().compareTo(maxGridDelta) <= 0
                    && address.z().subtract(observer.position().grid().z()).abs().compareTo(maxGridDelta) <= 0) {
                return true;
            }
        }
        return false;
    }

    private static GlobalSavedSubLevelPointer holdingPointer(ServerLevel level,
                                                             ServerSubLevelContainer container,
                                                             SpaceGridDirectory directory, SpaceGridShipData data,
                                                             UUID shipId, SpaceGridAddress address,
                                                             SpaceGridShipState state) {
        if (MISSING_HOLDING_POINTERS.contains(shipId)) return null;
        ChunkPos indexedChunk = data.holdingChunk(shipId);
        if (indexedChunk != null) return new GlobalSavedSubLevelPointer(indexedChunk, (short) 0, (short) 0);

        HoldingSubLevel holdingSubLevel = container.getHoldingChunkMap().getHoldingSubLevel(shipId);
        if (holdingSubLevel != null && holdingSubLevel.pointer() != null) return holdingSubLevel.pointer();

        GlobalSavedSubLevelPointer migrated = findHoldingPointer(level, container, directory,
                shipId, address, state);
        if (migrated != null) {
            data.setHoldingChunk(shipId, migrated.chunkPos());
        } else {
            MISSING_HOLDING_POINTERS.add(shipId);
        }
        return migrated;
    }

    private static GlobalSavedSubLevelPointer findHoldingPointer(ServerLevel level,
                                                                 ServerSubLevelContainer container,
                                                                 SpaceGridDirectory directory, UUID shipId,
                                                                 SpaceGridAddress address, SpaceGridShipState state) {
        SubLevelStorage storage = container.getHoldingChunkMap().getStorage();
        Set<Long> checkedChunks = new HashSet<>();
        SpaceGridAddress frameAddress = directory.frameOwnerAddress(shipId);
        if (frameAddress != null) {
            ServerLevel frameLevel = SpaceGridLevelFactory.getOrCreate(level.getServer(), frameAddress);
            SpaceGridFrameData.get(frameLevel).frameForShip(shipId).ifPresent(frame -> {
                BigInteger gridX = address.x().subtract(frame.projectionGrid().x());
                BigInteger gridY = address.y().subtract(frame.projectionGrid().y());
                BigInteger gridZ = address.z().subtract(frame.projectionGrid().z());
                if (gridX.bitLength() > 52 || gridY.bitLength() > 52 || gridZ.bitLength() > 52) return;

                Vector3d projected = SpaceGridFrameCoordinates.toProjectionPosition(frame,
                        new SpacePosition(address, state.x(), state.y(), state.z()));
                addNearbyChunks(checkedChunks, projected.x, projected.z);
            });
        }
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                double x = state.x() - dx * SpacePosition.GRID_SIZE;
                double z = state.z() - dz * SpacePosition.GRID_SIZE;
                addNearbyChunks(checkedChunks, x, z);
            }
        }
        for (long chunk : checkedChunks) {
            ChunkPos chunkPos = new ChunkPos(chunk);
            SubLevelHoldingChunk holdingChunk = storage.attemptLoadHoldingChunk(chunkPos);
            if (holdingChunk == null) continue;
            for (var pointer : holdingChunk.getSubLevelPointers()) {
                SubLevelData data = storage.attemptLoadSubLevel(chunkPos, pointer);
                if (data != null && data.uuid().equals(shipId)) {
                    return new GlobalSavedSubLevelPointer(chunkPos, pointer.storageIndex(), pointer.subLevelIndex());
                }
            }
        }
        Astronautics.LOGGER.warn("No Sable holding chunk found for nearby space ship {} in grid {}", shipId, address);
        return null;
    }

    private static void addNearbyChunks(Set<Long> chunks, double x, double z) {
        double chunkX = Math.floor(x / 16.0);
        double chunkZ = Math.floor(z / 16.0);
        if (chunkX < Integer.MIN_VALUE + 1.0 || chunkX > Integer.MAX_VALUE - 1.0
                || chunkZ < Integer.MIN_VALUE + 1.0 || chunkZ > Integer.MAX_VALUE - 1.0) {
            return;
        }

        int centerX = (int) chunkX;
        int centerZ = (int) chunkZ;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                chunks.add(ChunkPos.asLong(centerX + dx, centerZ + dz));
            }
        }
    }

    private record PlanetObserver(SpacePosition position, double maxDistance, BigInteger maxGridDelta) {}
}
