package com.encdata.astronautics.space;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import dev.ryanhcode.sable.api.SubLevelHelper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.Level;
import org.joml.Vector3d;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class SpaceShipPlanetEntry {
    private SpaceShipPlanetEntry() {}

    private static void launchUnmanned(ServerLevel space) {
        double altitude = AstronauticsServerConfig.INSTANCE.spaceAltitudeBlocks();
        for (CelestialBodyData body : SpaceCatalog.dimensionedBodies()) {
            ServerLevel planet = space.getServer().getLevel(ResourceKey.create(
                    Registries.DIMENSION, body.dimension().orElseThrow()));
            var container = planet == null ? null : SubLevelContainer.getContainer(planet);
            if (container == null) continue;
            for (ServerSubLevel ship : List.copyOf(container.getAllSubLevels())) {
                if (ship.isRemoved() || ship.logicalPose().position().y() < altitude
                        || !PlanetTransitionService.crew(planet, ship).isEmpty()) continue;
                PlanetTransitionService.ascendUnmanned(planet, space, ship, body);
            }
        }
    }

    public static void tick(ServerLevel space) {
        launchUnmanned(space);
        var container = SubLevelContainer.getContainer(space);
        if (container == null) return;
        List<ServerSubLevel> ships = List.copyOf(container.getAllSubLevels());
        if (ships.isEmpty()) return;

        double timeDays = space.getDayTime() / 24000.0;
        Map<CelestialBodyData, SpacePosition> bodies = new LinkedHashMap<>();
        for (CelestialBodyData body : SpaceCatalog.dimensionedBodies()) {
            SpacePosition position = PlanetTransitions.bodyPosition(body, timeDays);
            if (position != null) bodies.put(body, position);
        }
        if (bodies.isEmpty()) return;

        Set<UUID> attempted = null;
        for (ServerSubLevel ship : ships) {
            if (ship.isRemoved() || AsteroidFields.isRock(ship)
                    || (attempted != null && attempted.contains(ship.getUniqueId()))) continue;
            var bounds = ship.getPlot().getBoundingBox();
            double x = bounds.maxX() - bounds.minX();
            double y = bounds.maxY() - bounds.minY();
            double z = bounds.maxZ() - bounds.minZ();
            double reach = Math.sqrt(x * x + y * y + z * z) * 0.5 + 8.0;
            SpacePosition shipPosition = SpaceProjection.shipPosition(ship);
            for (var entry : bodies.entrySet()) {
                CelestialBodyData body = entry.getKey();
                SpacePosition bodyPosition = entry.getValue();
                double entryDistance = PlanetTransitions.entryDistance(body);
                if (PlanetTransitions.distance(bodyPosition, shipPosition) > entryDistance + reach) continue;
                SpacePosition reference = PlanetTransitionService.reference(space, ship);
                if (PlanetTransitions.distance(bodyPosition, reference) > entryDistance) continue;

                ResourceKey<Level> destinationKey = ResourceKey.create(
                        Registries.DIMENSION, body.dimension().orElseThrow());
                ServerLevel destination = space.getServer().getLevel(destinationKey);
                if (destination == null) break;
                if (attempted == null) attempted = new HashSet<>();
                attempted.add(ship.getUniqueId());
                for (var connected : SubLevelHelper.getConnectedChain(ship)) {
                    attempted.add(connected.getUniqueId());
                }
                for (var dependency : SubLevelHelper.getLoadingDependencyChain(ship)) {
                    attempted.add(dependency.getUniqueId());
                }
                Vector3d position = new Vector3d(ship.logicalPose().position());
                if (PlanetTransitionService.descendShip(null, ship, body, destination, bodyPosition, reference)) {
                    Astronautics.LOGGER.info("Ship {} entered {} from {}", ship.getUniqueId(),
                            destination.dimension().location(), position);
                }
                break;
            }
        }
    }
}
