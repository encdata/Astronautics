package com.encdata.astronautics.server;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.AstronauticsNetworkSync;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.advancement.AstronauticsAdvancementService;
import com.encdata.astronautics.content.misc.ShipAtmosphereSystem;
import com.encdata.astronautics.space.AstronauticsDimensionTransfer;
import com.encdata.astronautics.api.ship.AstronauticsShipApi;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.CelestialPositionResolver;
import com.encdata.astronautics.space.PlanetTransitionService;
import com.encdata.astronautics.space.PlanetTransitions;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceFlightPhysics;
import com.encdata.astronautics.space.SpaceGridAddress;
import com.encdata.astronautics.space.SpaceGridDirectory;
import com.encdata.astronautics.space.SpaceGridLevelFactory;
import com.encdata.astronautics.space.SpaceGridShipData;
import com.encdata.astronautics.space.SpaceGridShipState;
import com.encdata.astronautics.space.SpaceGrids;
import com.encdata.astronautics.space.SpaceEntityState;
import com.encdata.astronautics.space.SpacePlayerState;
import com.encdata.astronautics.space.SpaceShipIntegration;
import com.encdata.astronautics.space.SpaceShipActivation;
import com.encdata.astronautics.space.SpacePosition;
import com.encdata.astronautics.space.SpaceProjection;
import com.encdata.astronautics.space.SpaceVec3;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.companion.math.JOMLConversion;
import dev.ryanhcode.sable.mixinterface.player_freezing.PlayerFreezeExtension;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3d;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

public final class AstronauticsPlayerTickHandler {
    private static final int SHIP_FRAME_JOIN_TICKS = 1;

    private enum PlotRecovery {
        NONE,
        WAITING,
        RECOVERED
    }

    private AstronauticsPlayerTickHandler() {}

    public static void tick(ServerPlayer player, Consumer<ServerPlayer> syncBreathability) {
        Level level = player.level();
        ShipAtmosphereSystem.tickPlayer(player);
        syncBreathability.accept(player);
        AstronauticsAdvancementService.tick(player);

        var state = Astronautics.SPACE_RUNTIME.addPlayer(player.getUUID());
        if (!state.nbtLoaded()) {
            state.loadFromTag(player.getPersistentData().getCompound(SpacePlayerState.PERSISTENT_DATA_KEY));
        }
        PlotRecovery plotRecovery = recoverFromSablePlot(player, state);
        if (plotRecovery != PlotRecovery.NONE) return;
        if (followDepartedShip(player, state)) return;
        AstronauticsDimensionTransfer.restorePlayerSeat(player);
        if (SpaceConstants.isSpace(level)) {
            var containing = SpaceShipIntegration.containing(player);
            if (!(containing instanceof ServerSubLevel ship)
                    || !SpaceShipIntegration.isWithinRange(
                    player, ship, SpaceConstants.GRID_MERGE_RANGE)) {
                containing = null;
            }
            boolean attachedInMainSpace = containing instanceof ServerSubLevel
                    && SpaceGrids.isMainSpace(level);
            boolean detachedFromShip = false;
            if (!(containing instanceof ServerSubLevel)) state.countOffShipFrame(false);
            if (containing instanceof ServerSubLevel ship) {
                SpaceGridAddress shipGrid = SpaceGrids.isMainSpace(level)
                        ? SpaceGrids.shipGrid((ServerLevel) level, ship) : null;
                boolean offShipFrame = shipGrid != null && !player.isPassenger()
                        && !shipGrid.equals(SpaceGrids.frameOf(player));
                if (state.countOffShipFrame(offShipFrame) >= SHIP_FRAME_JOIN_TICKS) {
                    SpaceGrids.joinShipFrame(player, ship);
                    state.countOffShipFrame(false);
                }
                if (shipGrid != null) {
                    SpaceGridAddress simulationGrid = SpaceGrids.simulationGrid((ServerLevel) level, ship);
                    if (!simulationGrid.equals(SpaceGrids.of(player))) SpaceGrids.set(player, simulationGrid);
                }
                state.setShipId(ship.getUniqueId());
                Vector3d local = ship.logicalPose().transformPositionInverse(
                        JOMLConversion.toJOML(player.position()));
                state.setLocalPosition(new SpaceVec3(local.x, local.y, local.z));
                state.setSpacePosition(playerSpacePosition(player, ship, state));
            } else if (state.shipId() != null && SpaceGrids.isMainSpace(level)) {
                var container = SubLevelContainer.getContainer(level);
                var remembered = container == null ? null : container.getSubLevel(state.shipId());
                if (remembered instanceof ServerSubLevel ship && !ship.isRemoved()
                        && ship.getLevel() == level) {
                    state.setSpacePosition(playerSpacePosition(player, ship, state));
                }
                state.detachFromShip();
                detachedFromShip = true;
            }
            SpaceGridAddress playerGrid = attachedInMainSpace
                    ? SpaceGrids.shipGrid((ServerLevel) level, (ServerSubLevel) containing)
                    : detachedFromShip ? state.spacePosition().grid()
                    : SpaceGrids.isMainSpace(level) ? player.isPassenger()
                    ? SpaceProjection.frameGrid(player) : SpaceGrids.playerAnchorGrid(player)
                    : SpaceGridLevelFactory.addressOf(player.server, level.dimension());
            if (playerGrid == null) {
                playerGrid = SpaceProjection.frameGrid(state.spacePosition(),
                        player.getX(), player.getY(), player.getZ());
            }
            if (SpaceGrids.isMainSpace(level) && !detachedFromShip
                    && !SpaceGrids.alignPlayerFrame(player, playerGrid)) {
                playerGrid = SpaceProjection.frameGrid(player);
            }
            SpacePosition position = detachedFromShip
                    ? state.spacePosition()
                    : SpacePosition.normalize(playerGrid, player.getX(), player.getY(), player.getZ());
            boolean wrap = !attachedInMainSpace
                    && (!SpaceGrids.isMainSpace(level) || detachedFromShip)
                    && (position.x() != player.getX() || position.y() != player.getY()
                    || position.z() != player.getZ());
            if (wrap) {
                boolean rebased = !SpaceGrids.isMainSpace(level)
                        || SpaceGrids.rebasePlayer(player, position.grid());
                if (!rebased) {
                    position = SpaceProjection.observerPosition(player);
                    playerGrid = position.grid();
                } else if (SpaceGrids.isMainSpace(level) && !player.isPassenger()) {
                    SpaceGrids.moveToFrame(player, position.x(), position.y(), position.z());
                } else {
                    Vec3 velocity = player.getDeltaMovement();
                    player.teleportTo(player.serverLevel(), position.x(), position.y(), position.z(),
                            player.getYRot(), player.getXRot());
                    player.setDeltaMovement(velocity);
                }
            }
            if (SpaceGrids.isMainSpace(level)) {
                SpaceGridAddress ownerGrid = attachedInMainSpace
                        ? SpaceGrids.simulationGrid((ServerLevel) level, (ServerSubLevel) containing)
                        : playerGrid;
                SpaceGrids.set(player, ownerGrid);
            }
            if (!attachedInMainSpace) state.setSpacePosition(position);
        }
        if (SpaceCatalog.isPlanetDimension(level.dimension())
                && SpaceFlightPhysics.logicalAltitude(player)
                >= AstronauticsServerConfig.INSTANCE.spaceAltitudeBlocks()) {
            if (AstronauticsDimensionTransfer.isPlayerTransferPending(player.getUUID())) {
                return;
            }
            ServerLevel spaceLevel = player.server.getLevel(SpaceConstants.SPACE_LEVEL);
            if (spaceLevel == null) return;

            var nearbyShip = SpaceShipIntegration.findLiveShip(player, SpaceConstants.SHIP_SEARCH_DISTANCE);
            if (!PlanetTransitionService.ascend(player, spaceLevel, nearbyShip) && nearbyShip != null) {
                Astronautics.LOGGER.warn("Automatic ship transfer failed for player {}", player.getGameProfile().getName());
            }
            return;
        }

        if (SpaceConstants.isSpace(level) && enterNearbyPlanetSlice(player, state)) {
            return;
        }
        state.saveToPlayer(player);
    }

    private static SpacePosition playerSpacePosition(ServerPlayer player, ServerSubLevel ship,
                                                     SpacePlayerState playerState) {
        return playerSpacePosition(player, ship, playerState, player.position());
    }

    private static SpacePosition playerSpacePosition(ServerPlayer player, ServerSubLevel ship,
                                                     SpacePlayerState playerState, Vec3 worldPosition) {
        return playerSpacePosition(player, ship, playerState.spacePosition(), worldPosition);
    }

    private static SpacePosition playerSpacePosition(ServerPlayer player, ServerSubLevel ship,
                                                     SpacePosition reference, Vec3 worldPosition) {
        ServerLevel spaceLevel = player.server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (spaceLevel == null) return reference;
        SpaceGridDirectory directory = SpaceGridDirectory.get(spaceLevel);
        SpaceGridAddress address = directory.shipAddress(ship.getUniqueId());
        if (address == null) address = reference.grid();

        SpaceGridShipState shipState = null;
        ServerLevel stateLevel = SpaceGridLevelFactory.getOrCreate(player.server, address);
        shipState = SpaceGridShipData.get(stateLevel).get(ship.getUniqueId());
        var pose = ship.logicalPose().position();
        if (shipState == null) {
            return SpacePosition.normalize(address,
                    worldPosition.x, worldPosition.y, worldPosition.z);
        }

        SpaceGridAddress playerFrame = SpaceProjection.frameGrid(reference,
                worldPosition.x, worldPosition.y, worldPosition.z);
        SpaceGridAddress shipFrame = SpaceProjection.frameGrid(
                new SpacePosition(address, shipState.x(), shipState.y(), shipState.z()), pose.x, pose.y, pose.z);
        return SpacePosition.normalize(address,
                shipState.x() + worldPosition.x - pose.x
                        + playerFrame.x().subtract(shipFrame.x()).doubleValue() * SpacePosition.GRID_SIZE,
                shipState.y() + worldPosition.y - pose.y
                        + playerFrame.y().subtract(shipFrame.y()).doubleValue() * SpacePosition.GRID_SIZE,
                shipState.z() + worldPosition.z - pose.z
                        + playerFrame.z().subtract(shipFrame.z()).doubleValue() * SpacePosition.GRID_SIZE);
    }

    private static PlotRecovery recoverFromSablePlot(ServerPlayer player, SpacePlayerState state) {
        if (!SpaceConstants.isSpace(player.level())) return PlotRecovery.NONE;
        PlayerFreezeExtension freezeState = (PlayerFreezeExtension) player;
        boolean frozenToSubLevel = freezeState.sable$getFrozenToSubLevel() != null;
        boolean outsideLocalGrid = outsideGridBounds(player.getX())
                || outsideGridBounds(player.getY()) || outsideGridBounds(player.getZ());
        ServerSubLevel plotShip = SpaceShipIntegration.containing(player) instanceof ServerSubLevel ship
                && !ship.isRemoved() ? ship : null;
        boolean detachedFromTrackedShip = plotShip != null
                && !SpaceShipIntegration.isWithinRange(player, plotShip, SpaceConstants.GRID_MERGE_RANGE);
        boolean strandedCoordinates = outsideLocalGrid && (plotShip == null || detachedFromTrackedShip);
        if (!frozenToSubLevel && !strandedCoordinates && !SpaceGrids.inPlot(player) && !detachedFromTrackedShip) {
            return PlotRecovery.NONE;
        }
        if (frozenToSubLevel) freezeState.sable$freezeTo(null, null);

        ServerLevel spaceLevel = player.server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (spaceLevel == null) spaceLevel = player.serverLevel();
        var reconnectShipId = AstronauticsDimensionTransfer.reconnectSeatShipId(player);
        var shipId = reconnectShipId == null ? state.shipId() : reconnectShipId;

        if (shipId != null) {
            ServerSubLevel ship = SpaceShipActivation.findOrLoadShip(spaceLevel, shipId);
            if (ship != null) {
                Vector3d local = new Vector3d(state.localPosition().x(),
                        state.localPosition().y(), state.localPosition().z());
                Vector3d target = ship.logicalPose().transformPosition(local);
                ServerPlayer shipPlayer = AstronauticsDimensionTransfer.changePlayerDimension(
                        player, ship.getLevel(), new Vec3(target.x, target.y, target.z));
                if (shipPlayer == null) return PlotRecovery.WAITING;
                shipPlayer.stopRiding();
                shipPlayer.setDeltaMovement(Vec3.ZERO);
                shipPlayer.setNoGravity(true);

                SpacePosition position = playerSpacePosition(shipPlayer, ship, state,
                        new Vec3(target.x, target.y, target.z));
                state.setShipId(shipId);
                state.setSpacePosition(position);
                state.saveToPlayer(shipPlayer);
                SpaceGrids.set(shipPlayer, SpaceGrids.simulationGrid(ship.getLevel(), ship));
                if (reconnectShipId != null) AstronauticsDimensionTransfer.reseatPlayer(shipPlayer, ship);
                return PlotRecovery.RECOVERED;
            }
            if (plotShip == null && recoverOntoLandedShip(player, state, shipId)) return PlotRecovery.RECOVERED;
        }

        if (plotShip == null) {
            SpacePosition position = outsideLocalGrid ? state.spacePosition()
                    : SpacePosition.normalize(SpaceGridAddress.ORIGIN, player.getX(), player.getY(), player.getZ());
            boolean rebased = SpaceGrids.isMainSpace(player.level())
                    && SpaceGrids.rebasePlayer(player, position.grid());
            ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                    player, player.serverLevel(), new Vec3(position.x(), position.y(), position.z()));
            if (moved == null) return PlotRecovery.WAITING;
            moved.stopRiding();
            moved.setDeltaMovement(Vec3.ZERO);
            moved.setNoGravity(true);
            state.detachFromShip();
            SpaceEntityState.set(moved, position);
            if (SpaceGrids.isMainSpace(moved.level()) && !rebased) {
                AstronauticsNetworkSync.resetSpaceGrid(moved);
            }
            AstronauticsDimensionTransfer.clearReconnectSeat(moved);
            return PlotRecovery.RECOVERED;
        }

        SpacePosition fallbackPosition = playerSpacePosition(player, plotShip,
                SpaceProjection.shipPosition(plotShip), player.position());
        state.setSpacePosition(fallbackPosition);
        state.saveToPlayer(player);
        if (player.serverLevel() == spaceLevel && SpaceGrids.isMainSpace(spaceLevel)) {
            SpaceGrids.rebasePlayer(player, fallbackPosition.grid());
        }
        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                player, spaceLevel, new Vec3(fallbackPosition.x(), fallbackPosition.y(), fallbackPosition.z()));
        if (moved == null) return PlotRecovery.WAITING;
        moved.stopRiding();
        moved.setDeltaMovement(Vec3.ZERO);
        moved.setNoGravity(true);

        state.detachFromShip();
        SpaceEntityState.set(moved, fallbackPosition);
        AstronauticsDimensionTransfer.clearReconnectSeat(moved);
        return PlotRecovery.RECOVERED;
    }

    private static boolean followDepartedShip(ServerPlayer player, SpacePlayerState state) {
        CompoundTag data = player.getPersistentData();
        if (!data.contains(AstronauticsDimensionTransfer.CREW_SHIP_KEY)) return false;
        CompoundTag saved = data.getCompound(AstronauticsDimensionTransfer.CREW_SHIP_KEY);
        ServerLevel space = player.server.getLevel(SpaceConstants.SPACE_LEVEL);
        if (space == null || !saved.hasUUID("ship_id")
                || !SpaceCatalog.isPlanetDimension(player.level().dimension())
                || SpaceShipActivation.holdsShip(player.serverLevel(), saved.getUUID("ship_id"))) {
            data.remove(AstronauticsDimensionTransfer.CREW_SHIP_KEY);
            return false;
        }
        if (!SpaceShipActivation.storageIndexReady()) return true;

        data.remove(AstronauticsDimensionTransfer.CREW_SHIP_KEY);
        UUID shipId = saved.getUUID("ship_id");
        SpaceVec3 local = new SpaceVec3(saved.getDouble("x"), saved.getDouble("y"), saved.getDouble("z"));
        state.setLocalPosition(local);
        ServerSubLevel ship = SpaceShipActivation.findOrLoadShip(space, shipId);
        if (ship == null) return recoverOntoLandedShip(player, state, shipId);

        Vector3d target = ship.logicalPose().transformPosition(new Vector3d(local.x(), local.y(), local.z()));
        Vec3 position = new Vec3(target.x, target.y, target.z);
        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(player, space, position);
        if (moved == null) return false;
        moved.setNoGravity(true);
        SpacePosition logical = playerSpacePosition(moved, ship, SpaceProjection.shipPosition(ship), position);
        SpaceEntityState.set(moved, logical);
        state.setSpacePosition(logical);
        state.setShipId(shipId);
        state.setLocalPosition(local);
        SpaceGrids.set(moved, SpaceGrids.simulationGrid(space, ship));
        AstronauticsDimensionTransfer.reseatPlayer(moved, ship);
        state.saveToPlayer(moved);
        return true;
    }

    private static boolean recoverOntoLandedShip(ServerPlayer player, SpacePlayerState state, UUID shipId) {
        for (CelestialBodyData body : SpaceCatalog.dimensionedBodies()) {
            ServerLevel planet = player.server.getLevel(
                    ResourceKey.create(Registries.DIMENSION, body.dimension().orElseThrow()));
            ServerSubLevel ship = planet == null ? null : SpaceShipActivation.findOrLoadShip(planet, shipId);
            if (ship == null) continue;
            Vector3d target = ship.logicalPose().transformPosition(new Vector3d(state.localPosition().x(),
                    state.localPosition().y(), state.localPosition().z()));
            ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                    player, planet, new Vec3(target.x, target.y, target.z));
            if (moved == null) return false;
            moved.setNoGravity(false);
            AstronauticsDimensionTransfer.reseatPlayer(moved, ship);
            state.setShipId(shipId);
            state.saveToPlayer(moved);
            return true;
        }
        return false;
    }

    private static boolean outsideGridBounds(double coordinate) {
        return coordinate < -SpacePosition.GRID_HALF_SIZE || coordinate >= SpacePosition.GRID_HALF_SIZE;
    }

    private static boolean enterNearbyPlanetSlice(ServerPlayer player,
                                                  SpacePlayerState state) {
        if (AstronauticsDimensionTransfer.isPlayerTransferPending(player.getUUID())) {
            return false;
        }

        double timeDays = player.serverLevel().getDayTime() / 24000.0;
        SpacePosition reference = state.spacePosition();
        for (CelestialBodyData body : SpaceCatalog.dimensionedBodies()) {
            SpacePosition bodyPosition = PlanetTransitions.bodyPosition(body, timeDays);
            if (bodyPosition == null) continue;
            if (PlanetTransitions.distance(bodyPosition, reference) > PlanetTransitions.entryDistance(body)) continue;

            var destinationKey = ResourceKey.create(Registries.DIMENSION, body.dimension().orElseThrow());
            ServerLevel destination = player.server.getLevel(destinationKey);
            if (destination == null) return false;

            var ship = SpaceShipIntegration.findLiveShip(player, SpaceConstants.SHIP_SEARCH_DISTANCE);
            if (ship != null) {
                return PlanetTransitionService.descendShip(player, ship, body, destination, bodyPosition, reference);
            }
            return PlanetTransitionService.descendPlayer(player, body, destination, bodyPosition, reference);
        }
        return false;
    }

    private static double shipBoundingRadius(Player player) {
        var subLevel = SpaceShipIntegration.containing(player);
        if (!(subLevel instanceof ServerSubLevel serverSubLevel)) return 0.0;
        var bounds = serverSubLevel.getPlot().getBoundingBox();
        double x = bounds.maxX() - bounds.minX();
        double y = bounds.maxY() - bounds.minY();
        double z = bounds.maxZ() - bounds.minZ();
        return Math.sqrt(x * x + y * y + z * z) * 0.5;
    }

    public static SpaceVec3 spaceExitPosition(Player player) {
        SpaceVec3 fallback = new SpaceVec3(player.getX(), player.getY() + 100.0, player.getZ());
        var bodyResult = SpaceCatalog.bodyForDimension(player.level().dimension());
        if (bodyResult.isEmpty()) return fallback;
        var body = bodyResult.get();

        double timeDays = player.level().getDayTime() / 24000.0;
        SpaceVec3 position = CelestialPositionResolver.resolveBody(
                body.id(), SpaceCatalog.galaxies().values(), timeDays);
        if (position == null) return fallback;
        return position.add(new SpaceVec3(0.0,
                body.radius() + AstronauticsServerConfig.INSTANCE.planetExitClearance.get()
                        + shipBoundingRadius(player), 0.0));
    }

    public static SpacePosition logicalSpaceExitPosition(Player player) {
        SpaceVec3 position = spaceExitPosition(player);
        return SpacePosition.normalize(SpaceGridAddress.ORIGIN,
                position.x(), position.y(), position.z());
    }

}
