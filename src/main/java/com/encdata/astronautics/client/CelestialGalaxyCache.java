package com.encdata.astronautics.client;

import com.encdata.astronautics.space.CelestialPositionResolver;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceVec3;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.encdata.astronautics.space.SpacePosition;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

final class CelestialGalaxyCache {
    private static double cachedTimeDays = Double.NaN;
    private static long cachedCatalogRevision = Long.MIN_VALUE;
    private static long cachedCometRevision = Long.MIN_VALUE;
    private static List<ResolvedGalaxy> cachedGalaxies = List.of();
    private static List<SpaceVec3> cachedSunPositions = List.of();
    private static List<ResolvedGalaxy> normalizedSourceGalaxies;
    private static Map<SpaceVec3, SpacePosition> normalizedPositions = Map.of();
    private static List<ResolvedGalaxy> projectedSourceGalaxies;
    private static SpaceGridAddress projectedGrid;
    private static SpaceVec3 projectedObserverLocal;
    private static SpaceVec3 projectedObserverRenderPosition;
    private static List<ResolvedGalaxy> projectedGalaxies;
    private static final List<SpaceVec3> projectedSunPositions = new ArrayList<>();
    private static final List<SpaceVec3> projectedSunPositionsView = Collections.unmodifiableList(projectedSunPositions);
    private static long projectedRevision;

    private CelestialGalaxyCache() {}

    static List<ResolvedGalaxy> resolve(double timeDays) {
        long catalogRevision = SpaceCatalog.revision();
        long cometRevision = com.encdata.astronautics.space.CometManager.revision();
        if (timeDays == cachedTimeDays && catalogRevision == cachedCatalogRevision
                && cometRevision == cachedCometRevision) return cachedGalaxies;

        List<ResolvedGalaxy> resolved = new ArrayList<>();
        List<SpaceVec3> suns = new ArrayList<>();
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            Map<ResourceLocation, SpaceVec3> positions = new HashMap<>(CelestialPositionResolver.resolve(galaxy, timeDays));
            for (GalaxyData.StarData star : galaxy.stars()) {
                SpaceVec3 starPosition = positions.get(star.id());
                if (starPosition == null) continue;
                for (var visitor : com.encdata.astronautics.space.CometManager.visitorsOf(star.id())) {
                    positions.put(visitor.id(), starPosition.add(visitor.positionAt(timeDays * galaxy.timeScale())));
                }
            }
            resolved.add(new ResolvedGalaxy(galaxy, positions, Map.of(), positions));
            for (GalaxyData.StarData star : galaxy.stars()) {
                SpaceVec3 position = positions.get(star.id());
                if (position != null) suns.add(position);
            }
        }

        cachedTimeDays = timeDays;
        cachedCatalogRevision = catalogRevision;
        cachedCometRevision = cometRevision;
        cachedGalaxies = List.copyOf(resolved);
        cachedSunPositions = List.copyOf(suns);
        return cachedGalaxies;
    }

    static List<SpaceVec3> sunPositions() {
        return cachedSunPositions;
    }

    static List<SpaceVec3> sunPositions(List<ResolvedGalaxy> galaxies) {
        if (galaxies == cachedGalaxies) return cachedSunPositions;
        if (galaxies == projectedGalaxies) return projectedSunPositionsView;
        List<SpaceVec3> suns = new ArrayList<>();
        for (ResolvedGalaxy resolved : galaxies) {
            for (GalaxyData.StarData star : resolved.galaxy().stars()) {
                SpaceVec3 position = resolved.positions().get(star.id());
                if (position != null) suns.add(position);
            }
        }
        return List.copyOf(suns);
    }

    static List<ResolvedGalaxy> projectForObserver(List<ResolvedGalaxy> galaxies,
                                                    SpaceGridAddress grid,
                                                    SpaceVec3 observerLocal,
                                                    SpaceVec3 observerRenderPosition) {
        if (projectedGalaxies != null && galaxies == projectedSourceGalaxies && grid.equals(projectedGrid)
                && observerLocal.equals(projectedObserverLocal)
                && observerRenderPosition.equals(projectedObserverRenderPosition)) {
            return projectedGalaxies;
        }
        if (galaxies != normalizedSourceGalaxies) {
            Map<SpaceVec3, SpacePosition> positions = new HashMap<>();
            for (ResolvedGalaxy galaxy : galaxies) {
                for (SpaceVec3 absolute : galaxy.positions().values()) {
                    positions.computeIfAbsent(absolute, position -> SpacePosition.normalize(
                            SpaceGridAddress.ORIGIN, position.x(), position.y(), position.z()));
                }
            }
            normalizedSourceGalaxies = galaxies;
            normalizedPositions = positions;
        }
        SpacePosition observer = SpacePosition.normalize(grid,
                observerLocal.x(), observerLocal.y(), observerLocal.z());
        boolean rebuildProjection = projectedGalaxies == null || galaxies != projectedSourceGalaxies
                || !grid.equals(projectedGrid);
        List<ResolvedGalaxy> projected = rebuildProjection ? new ArrayList<>(galaxies.size()) : projectedGalaxies;
        projectedSunPositions.clear();
        for (int galaxyIndex = 0; galaxyIndex < galaxies.size(); galaxyIndex++) {
            ResolvedGalaxy galaxy = galaxies.get(galaxyIndex);
            ResolvedGalaxy projectedGalaxy = rebuildProjection ? null : projected.get(galaxyIndex);
            Map<ResourceLocation, SpaceVec3> positions = rebuildProjection
                    ? new HashMap<>() : projectedGalaxy.positions();
            Map<ResourceLocation, Double> scales = rebuildProjection
                    ? new HashMap<>() : projectedGalaxy.renderScales();
            for (Map.Entry<ResourceLocation, SpaceVec3> entry : galaxy.positions().entrySet()) {
                SpaceVec3 absolute = entry.getValue();
                SpacePosition target = normalizedPositions.get(absolute);
                SpacePosition.RenderOffset offset = target.renderOffsetFrom(observer, 8192.0);
                SpaceVec3 relative = offset.vector();
                positions.put(entry.getKey(), observerRenderPosition.add(relative));
                scales.put(entry.getKey(), offset.scale());
            }
            for (GalaxyData.StarData star : galaxy.galaxy().stars()) {
                SpaceVec3 position = positions.get(star.id());
                if (position != null) projectedSunPositions.add(position);
            }
            if (rebuildProjection) {
                projected.add(new ResolvedGalaxy(galaxy.galaxy(), positions, scales, galaxy.positions()));
            }
        }
        projectedSourceGalaxies = galaxies;
        projectedGrid = grid;
        projectedObserverLocal = observerLocal;
        projectedObserverRenderPosition = observerRenderPosition;
        if (rebuildProjection) projectedGalaxies = List.copyOf(projected);
        projectedRevision++;
        return projectedGalaxies;
    }

    static long projectedRevision() {
        return projectedRevision;
    }

    static SpaceVec3 bodyPosition(ResourceLocation bodyId, double timeDays) {
        for (ResolvedGalaxy galaxy : resolve(timeDays)) {
            SpaceVec3 position = galaxy.positions().get(bodyId);
            if (position != null) return position;
        }
        return null;
    }

    record ResolvedGalaxy(GalaxyData galaxy, Map<ResourceLocation, SpaceVec3> positions,
                          Map<ResourceLocation, Double> renderScales,
                          Map<ResourceLocation, SpaceVec3> sourcePositions) {
        double renderScale(ResourceLocation id) {
            return renderScales.getOrDefault(id, 1.0);
        }
    }
}
