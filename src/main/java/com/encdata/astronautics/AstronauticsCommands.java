package com.encdata.astronautics;

import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.server.AstronauticsPlayerTickHandler;
import com.encdata.astronautics.space.AsteroidFields;
import com.encdata.astronautics.space.AstronauticsDimensionTransfer;
import com.encdata.astronautics.api.ship.AstronauticsShipApi;
import com.encdata.astronautics.space.CelestialPositionResolver;
import com.encdata.astronautics.space.CometManager;
import com.encdata.astronautics.space.PlanetTransitionService;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.encdata.astronautics.space.SpacePosition;
import com.encdata.astronautics.space.SpaceShipIntegration;
import com.encdata.astronautics.space.SpaceVec3;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

final class AstronauticsCommands {

    private AstronauticsCommands() {}

    static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("astronautics")
                .requires(source -> source.hasPermission(2))
                .then(Commands.literal("enter").executes(context -> enterSpace(context.getSource())))
                .then(Commands.literal("return").executes(context -> returnToEarth(context.getSource())))
                .then(Commands.literal("tp")
                        .then(Commands.argument("planet", ResourceLocationArgument.id())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggestResource(
                                        java.util.stream.Stream.of(SpaceCatalog.bodyIds().stream(),
                                                        CometManager.comets().stream().map(body -> body.id()),
                                                        AsteroidFields.fields().stream().map(AsteroidFields.Field::id))
                                                .flatMap(ids -> ids).distinct(),
                                        builder))
                                .executes(context -> teleportToPlanet(context.getSource(),
                                        ResourceLocationArgument.getId(context, "planet"), true))
                                .then(Commands.literal("exterior")
                                        .executes(context -> teleportToPlanet(context.getSource(),
                                                ResourceLocationArgument.getId(context, "planet"), false)))
                                .then(Commands.literal("inside")
                                        .executes(context -> teleportToPlanet(context.getSource(),
                                                ResourceLocationArgument.getId(context, "planet"), true))))));
    }

    private static int teleportToComet(CommandSourceStack source, ResourceLocation cometId) {
        if (!(source.getEntity() instanceof ServerPlayer player)) return 0;
        ServerLevel space = player.server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (space == null) return 0;
        var comet = CometManager.comets().stream()
                .filter(body -> body.id().equals(cometId)).findFirst().orElse(null);
        if (comet == null) return 0;
        double timeDays = space.getDayTime() / 24000.0;
        SpacePosition nucleus = CometManager.position(comet, timeDays);
        if (nucleus == null) return 0;
        org.joml.Vector3d motion = CometManager.orbitalDirection(comet, timeDays);
        SpaceVec3 offset = nucleus.originFrame();
        org.joml.Vector3d antiSun = new org.joml.Vector3d(offset.x(), offset.y(), offset.z()).normalize();
        org.joml.Vector3d side = new org.joml.Vector3d(antiSun).cross(motion);
        if (side.lengthSquared() < 1.0e-9) side.set(1.0, 0.0, 0.0);
        side.normalize();
        double distance = CometManager.nucleus(comet).extent() + 80.0;
        org.joml.Vector3d away = new org.joml.Vector3d(side).mul(distance).add(0.0, distance * 0.25, 0.0);
        SpacePosition target = nucleus.add(new SpaceVec3(away.x, away.y, away.z));
        double horizontal = Math.hypot(away.x, away.z);
        float yaw = (float) Math.toDegrees(Math.atan2(away.x, -away.z));
        float pitch = (float) Math.toDegrees(Math.atan2(away.y, horizontal));
        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                player, space, new Vec3(target.x(), target.y(), target.z()));
        if (moved == null) return 0;
        moved.connection.teleport(target.x(), target.y(), target.z(), yaw, pitch);
        moved.setNoGravity(true);
        CometManager.matchVelocity(moved, comet);
        var state = Astronautics.SPACE_RUNTIME.addPlayer(moved.getUUID());
        state.detachFromShip();
        state.setSpacePosition(target);
        state.saveToPlayer(moved);
        return 1;
    }

    private static int teleportToBelt(ServerPlayer player, AsteroidFields.Field belt) {
        ServerLevel space = player.server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (space == null) return 0;
        SpacePosition center = AsteroidFields.center(belt).orElse(null);
        if (center == null) return 0;
        double angle = 0.0;
        if (SpaceConstants.isSpace(player.level())) {
            SpaceVec3 sun = center.originFrame();
            SpaceVec3 here = com.encdata.astronautics.space.SpaceProjection.observerPosition(player).originFrame();
            double dx = here.x() - sun.x();
            double dz = here.z() - sun.z();
            if (Math.hypot(dx, dz) > 1.0) angle = Math.atan2(dz, dx);
        }
        double middle = (belt.settings().innerRadius() + belt.settings().outerRadius()) * 0.5;
        double x = Math.cos(angle) * middle;
        double z = Math.sin(angle) * middle;
        org.joml.Vector3d rockAt = new org.joml.Vector3d(x, 0.0, z);
        double stand = 60.0;
        AsteroidFields.Rock rock = com.encdata.astronautics.space.AsteroidManager.beltRock(space, belt, x, z);
        if (rock != null) {
            org.joml.Vector3d drift = AsteroidFields.drift(rock, space.getGameTime(), new org.joml.Vector3d());
            rockAt.set(rock.x() + drift.x, rock.y() + drift.y, rock.z() + drift.z);
            stand = rock.extent() + 30.0;
        }
        org.joml.Vector3d away = new org.joml.Vector3d(-rockAt.x, 0.0, -rockAt.z).normalize()
                .mul(stand).add(0.0, stand * 0.3, 0.0);
        SpacePosition target = center.add(new SpaceVec3(rockAt.x + away.x, rockAt.y + away.y, rockAt.z + away.z));
        float yaw = (float) Math.toDegrees(Math.atan2(away.x, -away.z));
        float pitch = (float) Math.toDegrees(Math.atan2(away.y, Math.hypot(away.x, away.z)));
        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                player, space, new Vec3(target.x(), target.y(), target.z()));
        if (moved == null) return 0;
        moved.connection.teleport(target.x(), target.y(), target.z(), yaw, pitch);
        moved.setDeltaMovement(Vec3.ZERO);
        moved.setNoGravity(true);
        var state = Astronautics.SPACE_RUNTIME.addPlayer(moved.getUUID());
        state.detachFromShip();
        state.setSpacePosition(target);
        state.saveToPlayer(moved);
        return 1;
    }

    private static int teleportToPlanet(CommandSourceStack source, ResourceLocation planetId, boolean inside) {
        if (!(source.getEntity() instanceof ServerPlayer player)) return 0;

        var belt = AsteroidFields.fields().stream().filter(field -> field.id().equals(planetId)).findFirst();
        if (belt.isPresent()) return teleportToBelt(player, belt.get());
        if (CometManager.comets().stream().anyMatch(body -> body.id().equals(planetId))) {
            return teleportToComet(source, planetId);
        }

        var planetData = SpaceCatalog.body(planetId).orElse(null);
        if (planetData == null) {
            source.sendFailure(Component.literal("Unknown Astronautics planet: " + planetId));
            return 0;
        }

        if (inside) {
            var dimensionId = planetData.dimension().orElse(null);
            if (dimensionId == null) {
                source.sendFailure(Component.literal("This body has no interior dimension."));
                return 0;
            }
            var dimension = ResourceKey.create(Registries.DIMENSION, dimensionId);
            ServerLevel destination = player.server.getLevel(dimension);
            if (destination == null) {
                source.sendFailure(Component.literal("Planet dimension is not available."));
                return 0;
            }
            return teleport(player, destination, 0.5,
                    AstronauticsServerConfig.INSTANCE.commandPlanetArrivalYBlocks(), 0.5, false) ? 1 : 0;
        }

        ServerLevel space = player.server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (space == null) return 0;
        double timeDays = space.getDayTime() / 24000.0;
        SpaceVec3 position = CelestialPositionResolver.resolveBody(
                planetData.id(), SpaceCatalog.galaxies().values(), timeDays);
        if (position != null) {
            SpacePosition logicalPosition = SpacePosition.normalize(SpaceGridAddress.ORIGIN,
                    position.x(),
                    position.y() + planetData.radius() + AstronauticsServerConfig.INSTANCE.planetExitClearance.get(),
                    position.z());
            ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                    player, space, new Vec3(logicalPosition.x(), logicalPosition.y(), logicalPosition.z()));
            if (moved == null) return 0;
            moved.setDeltaMovement(Vec3.ZERO);
            moved.setNoGravity(true);
            var state = Astronautics.SPACE_RUNTIME.addPlayer(moved.getUUID());
            state.detachFromShip();
            state.setSpacePosition(logicalPosition);
            state.saveToPlayer(moved);
            return 1;
        }
        source.sendFailure(Component.literal("Could not resolve the planet position."));
        return 0;
    }

    private static boolean teleport(ServerPlayer player, ServerLevel destination,
                                    double x, double y, double z, boolean noGravity) {
        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                player, destination, new Vec3(x, y, z));
        if (moved == null) return false;
        moved.setDeltaMovement(Vec3.ZERO);
        moved.setNoGravity(noGravity);
        return true;
    }

    private static int returnToEarth(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)
                || !SpaceConstants.isSpace(player.level())
                || AstronauticsDimensionTransfer.isPlayerTransferPending(player.getUUID())) {
            return 0;
        }

        var state = Astronautics.SPACE_RUNTIME.addPlayer(player.getUUID());
        ServerLevel overworld = player.server.getLevel(Level.OVERWORLD);
        if (overworld == null) return 0;

        var nearbyShip = SpaceShipIntegration.findLiveShip(player, SpaceConstants.SHIP_SEARCH_DISTANCE);
        SpaceVec3 destinationRoot = AstronauticsDimensionTransfer.planetReturnPosition();
        if (nearbyShip != null) {
            return AstronauticsShipApi.transferShip(player, overworld, destinationRoot, nearbyShip) ? 1 : 0;
        }

        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                player, overworld, destinationRoot.toVec3());
        if (moved == null) return 0;
        state.detachFromShip();
        moved.setNoGravity(false);
        state.saveToPlayer(moved);
        return 1;
    }

    private static int enterSpace(CommandSourceStack source) {
        if (!(source.getEntity() instanceof ServerPlayer player)
                || SpaceConstants.isSpace(player.level())) return 0;

        ServerLevel space = player.server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (space == null) return 0;
        var state = Astronautics.SPACE_RUNTIME.addPlayer(player.getUUID());
        if (SpaceCatalog.bodyForDimension(player.level().dimension()).isPresent()) {
            ServerSubLevel ship = SpaceShipIntegration.findLiveShip(player, SpaceConstants.SHIP_SEARCH_DISTANCE);
            return PlanetTransitionService.ascend(player, space, ship) ? 1 : 0;
        }
        SpacePosition logicalDeparture = AstronauticsPlayerTickHandler.logicalSpaceExitPosition(player);
        SpaceVec3 departure = new SpaceVec3(
                logicalDeparture.x(), logicalDeparture.y(), logicalDeparture.z());
        ServerSubLevel nearbyShip = SpaceShipIntegration.findLiveShip(player, SpaceConstants.SHIP_SEARCH_DISTANCE);
        if (nearbyShip != null) {
            if (!AstronauticsShipApi.transferShip(
                    player, space, departure, nearbyShip, logicalDeparture)) return 0;
            state.saveToPlayer(player);
            return 1;
        }

        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                player, space, new Vec3(departure.x(), departure.y(), departure.z()));
        if (moved == null) return 0;
        state.setSpacePosition(logicalDeparture);
        moved.setDeltaMovement(Vec3.ZERO);
        moved.setNoGravity(true);
        state.saveToPlayer(moved);
        return 1;
    }

}
