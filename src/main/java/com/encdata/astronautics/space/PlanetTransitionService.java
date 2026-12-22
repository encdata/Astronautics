package com.encdata.astronautics.space;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.network.PlanetFrameSyncPayload;
import dev.egg.dimensionalsable.SubLevelWarper;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3dc;

import java.util.ArrayList;
import java.util.List;

@EventBusSubscriber(modid = Astronautics.MOD_ID)
public final class PlanetTransitionService {
    private static final String FRAME_KEY = "astronautics_planet_frame";
    private static final String DIMENSION_KEY = "dimension";
    private static final double CLEARANCE_RANGE = 4096.0;
    private static final double CLEARANCE_MARGIN = 8.0;
    private static final int CLEARANCE_RINGS = 8;

    private record Obstacle(Vector3d delta, double radius) {}

    private PlanetTransitionService() {}

    public static boolean ascend(ServerPlayer player, ServerLevel spaceLevel, ServerSubLevel ship) {
        CelestialBodyData body = SpaceCatalog.bodyForDimension(player.level().dimension()).orElse(null);
        if (body == null) return false;
        double timeDays = player.level().getDayTime() / 24000.0;
        SpacePosition bodyPosition = PlanetTransitions.bodyPosition(body, timeDays);
        if (bodyPosition == null) return false;

        Quaterniondc toSpace = toSpace(player.serverLevel(), player.getY(), storedFrame(player), body);
        SpacePosition reference = PlanetTransitions.exitReference(bodyPosition, body,
                AstronauticsServerConfig.INSTANCE.spaceAltitudeBlocks(), toSpace);
        Vector3d bodyVelocity = PlanetTransitions.bodyVelocity(body, player.level());
        if (ship != null) {
            List<ServerPlayer> crew = crew(player.serverLevel(), ship);
            crew.add(player);
            boolean transferred = ascendShip(player, spaceLevel, ship, reference, player.position(),
                    toSpace, bodyVelocity);
            if (transferred) clearFrames(crew);
            return transferred;
        }

        AstronauticsDimensionTransfer.rotateView(player, toSpace);
        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(
                player, spaceLevel, new Vec3(reference.x(), reference.y(), reference.z()));
        if (moved == null) return false;
        moved.setNoGravity(true);
        SpacePlayerState state = Astronautics.SPACE_RUNTIME.addPlayer(moved.getUUID());
        state.detachFromShip();
        state.setSpacePosition(reference);
        SpaceEntityState.set(moved, reference);
        state.saveToPlayer(moved);
        clearFrame(moved);
        moved.setDeltaMovement(new Vec3(bodyVelocity.x, bodyVelocity.y, bodyVelocity.z)
                .scale(1.0 / AstronauticsDimensionTransfer.TICKS_PER_SECOND));
        moved.connection.send(new ClientboundSetEntityMotionPacket(moved));
        return true;
    }

    public static boolean ascendUnmanned(ServerLevel planet, ServerLevel spaceLevel, ServerSubLevel ship,
                                         CelestialBodyData body) {
        SpacePosition bodyPosition = PlanetTransitions.bodyPosition(body, planet.getDayTime() / 24000.0);
        if (bodyPosition == null) return false;
        Vector3dc root = ship.logicalPose().position();
        Quaterniondc toSpace = toSpace(planet, root.y(), null, body);
        SpacePosition reference = PlanetTransitions.exitReference(bodyPosition, body,
                AstronauticsServerConfig.INSTANCE.spaceAltitudeBlocks(), toSpace);
        return ascendShip(null, spaceLevel, ship, reference, new Vec3(root.x(), root.y(), root.z()),
                toSpace, PlanetTransitions.bodyVelocity(body, planet));
    }

    private static boolean ascendShip(ServerPlayer trigger, ServerLevel spaceLevel, ServerSubLevel ship,
                                      SpacePosition reference, Vec3 planetReference, Quaterniondc toSpace,
                                      Vector3dc bodyVelocity) {
        Vector3dc root = ship.logicalPose().position();
        SpacePosition exit = PlanetTransitions.exitRoot(reference, planetReference,
                new Vec3(root.x(), root.y(), root.z()), toSpace);
        List<Obstacle> obstacles = new ArrayList<>();
        for (ServerSubLevel other : ships(spaceLevel)) {
            Vector3d delta = new Vector3d();
            if (exit.deltaWithin(SpaceProjection.shipPosition(other), CLEARANCE_RANGE, delta)) {
                obstacles.add(new Obstacle(delta, radius(other)));
            }
        }
        Vector3d shift = clearance(ship, obstacles, toSpace);
        SpacePosition logicalRoot = exit.add(new SpaceVec3(shift.x, shift.y, shift.z));
        return AstronauticsDimensionTransfer.transferShip(trigger, spaceLevel,
                new SpaceVec3(logicalRoot.x(), logicalRoot.y(), logicalRoot.z()), ship, logicalRoot,
                toSpace, bodyVelocity);
    }

    private static List<ServerSubLevel> ships(ServerLevel level) {
        var container = SubLevelContainer.getContainer(level);
        List<ServerSubLevel> ships = new ArrayList<>();
        if (container == null) return ships;
        for (var candidate : container.getAllSubLevels()) {
            if (candidate instanceof ServerSubLevel ship && !ship.isRemoved() && !AsteroidFields.isRock(ship)) {
                ships.add(ship);
            }
        }
        return ships;
    }

    private static double radius(ServerSubLevel ship) {
        var bounds = ship.getPlot().getBoundingBox();
        Vector3dc center = ship.logicalPose().rotationPoint();
        double x = Math.max(center.x() - bounds.minX(), bounds.maxX() + 1.0 - center.x());
        double y = Math.max(center.y() - bounds.minY(), bounds.maxY() + 1.0 - center.y());
        double z = Math.max(center.z() - bounds.minZ(), bounds.maxZ() + 1.0 - center.z());
        return Math.sqrt(x * x + y * y + z * z);
    }

    private static Vector3d clearance(ServerSubLevel ship, List<Obstacle> obstacles, Quaterniondc orientation) {
        if (obstacles.isEmpty()) return new Vector3d();
        double own = 0.0;
        Vector3dc root = ship.logicalPose().position();
        for (ServerSubLevel member : SubLevelWarper.getSubLevelGroup(ship)) {
            own = Math.max(own, root.distance(member.logicalPose().position()) + radius(member));
        }
        double widest = 0.0;
        for (Obstacle obstacle : obstacles) widest = Math.max(widest, obstacle.radius());
        double step = own + widest + CLEARANCE_MARGIN;
        for (int ring = 0; ring <= CLEARANCE_RINGS; ring++) {
            int slots = Math.max(1, ring * 6);
            for (int slot = 0; slot < slots; slot++) {
                double angle = Math.PI * 2.0 * slot / slots;
                Vector3d shift = orientation.transform(
                        new Vector3d(Math.cos(angle) * ring * step, 0.0, Math.sin(angle) * ring * step));
                boolean free = true;
                for (Obstacle obstacle : obstacles) {
                    if (shift.distance(obstacle.delta()) < own + obstacle.radius() + CLEARANCE_MARGIN) {
                        free = false;
                        break;
                    }
                }
                if (free) return shift;
            }
        }
        return new Vector3d();
    }

    public static SpacePosition reference(ServerLevel space, ServerSubLevel ship) {
        List<ServerSubLevel> group = SubLevelWarper.getSubLevelGroup(ship);
        for (ServerPlayer player : space.players()) {
            if (SpaceShipIntegration.containing(player) instanceof ServerSubLevel containing
                    && group.contains(containing)) {
                return SpaceProjection.observerPosition(player);
            }
        }
        return SpaceProjection.shipPosition(ship);
    }

    public static boolean descendShip(ServerPlayer trigger, ServerSubLevel ship, CelestialBodyData body,
                                      ServerLevel destination, SpacePosition bodyPosition,
                                      SpacePosition reference) {
        double distance = PlanetTransitions.distance(bodyPosition, reference);
        Quaterniond toPlanet = arrivalRotation(bodyPosition, reference);
        Vec3 arrival = PlanetTransitions.arrivalReference(body, distance);
        Vec3 root = PlanetTransitions.arrivalRoot(arrival, reference, SpaceProjection.shipPosition(ship), toPlanet);
        ServerLevel space = ship.getLevel();
        List<Obstacle> obstacles = new ArrayList<>();
        for (ServerSubLevel other : ships(destination)) {
            Vector3dc position = other.logicalPose().position();
            Vector3d delta = new Vector3d(position.x() - root.x, position.y() - root.y, position.z() - root.z);
            if (delta.length() <= CLEARANCE_RANGE) obstacles.add(new Obstacle(delta, radius(other)));
        }
        Vector3d shift = clearance(ship, obstacles, new Quaterniond());
        Vector3d addedVelocity = toPlanet.transform(PlanetTransitions.bodyVelocity(body, space)).negate();
        List<ServerPlayer> crew = crew(space, ship);
        boolean transferred = AstronauticsDimensionTransfer.transferShip(trigger, destination,
                new SpaceVec3(root.x + shift.x, root.y, root.z + shift.z), ship, null, toPlanet, addedVelocity);
        if (transferred) assignFrames(destination, crew, body, toPlanet);
        return transferred;
    }

    public static boolean descendPlayer(ServerPlayer player, CelestialBodyData body, ServerLevel destination,
                                        SpacePosition bodyPosition, SpacePosition reference) {
        double distance = PlanetTransitions.distance(bodyPosition, reference);
        Quaterniond toPlanet = arrivalRotation(bodyPosition, reference);
        Vec3 arrival = PlanetTransitions.arrivalReference(body, distance);
        AstronauticsDimensionTransfer.rotateView(player, toPlanet);
        ServerPlayer moved = AstronauticsDimensionTransfer.changePlayerDimension(player, destination, arrival);
        if (moved == null) return false;
        moved.setNoGravity(false);
        SpacePlayerState state = Astronautics.SPACE_RUNTIME.addPlayer(moved.getUUID());
        state.detachFromShip();
        state.saveToPlayer(moved);
        assignFrames(destination, List.of(moved), body, toPlanet);
        return true;
    }

    public static Quaterniond arrivalRotation(SpacePosition bodyPosition, SpacePosition reference) {
        Vector3d radial = new Vector3d();
        if (!bodyPosition.deltaWithin(reference, Double.MAX_VALUE, radial) || radial.lengthSquared() < 1.0e-12) {
            return new Quaterniond();
        }
        return new Quaterniond().rotationTo(radial.normalize(), new Vector3d(0.0, 1.0, 0.0));
    }

    private static Quaterniond toSpace(ServerLevel level, double altitude, Quaterniond stored,
                                       CelestialBodyData body) {
        double weight = PlanetTransitions.frameWeight(body, Math.max(0.0, altitude));
        Quaterniond base = PlanetTransitions.skyBase(body, level);
        Quaterniond top = stored != null ? stored : PlanetTransitions.poleFrame(base);
        Quaterniond sky = new Quaterniond().slerp(top, weight).mul(base);
        return sky.conjugate();
    }

    public static List<ServerPlayer> crew(ServerLevel level, ServerSubLevel ship) {
        List<ServerSubLevel> group = SubLevelWarper.getSubLevelGroup(ship);
        List<ServerPlayer> crew = new ArrayList<>();
        for (ServerPlayer player : level.players()) {
            if (SpaceShipIntegration.containing(player) instanceof ServerSubLevel containing
                    && group.contains(containing)) {
                crew.add(player);
            }
        }
        return crew;
    }

    public static void assignFrames(ServerLevel destination, List<ServerPlayer> players, CelestialBodyData body,
                                    Quaterniondc toPlanet) {
        Quaterniond frame = new Quaterniond(toPlanet)
                .mul(PlanetTransitions.skyBase(body, destination).conjugate()).normalize();
        for (ServerPlayer player : players) {
            ServerPlayer current = destination.getServer().getPlayerList().getPlayer(player.getUUID());
            if (current == null || current.level() != destination) continue;
            CompoundTag tag = new CompoundTag();
            tag.putString(DIMENSION_KEY, destination.dimension().location().toString());
            tag.putDouble("x", frame.x);
            tag.putDouble("y", frame.y);
            tag.putDouble("z", frame.z);
            tag.putDouble("w", frame.w);
            current.getPersistentData().put(FRAME_KEY, tag);
            syncFrame(current);
        }
    }

    public static void clearFrames(List<ServerPlayer> players) {
        for (ServerPlayer player : players) {
            ServerPlayer current = player.server.getPlayerList().getPlayer(player.getUUID());
            if (current != null) clearFrame(current);
        }
    }

    public static void clearFrame(ServerPlayer player) {
        if (!player.getPersistentData().contains(FRAME_KEY)) return;
        player.getPersistentData().remove(FRAME_KEY);
        syncFrame(player);
    }

    private static Quaterniond storedFrame(ServerPlayer player) {
        CompoundTag tag = player.getPersistentData().getCompound(FRAME_KEY);
        if (tag.isEmpty() || !player.level().dimension().location().toString().equals(tag.getString(DIMENSION_KEY))) {
            return null;
        }
        return new Quaterniond(tag.getDouble("x"), tag.getDouble("y"), tag.getDouble("z"), tag.getDouble("w"))
                .normalize();
    }

    public static void syncFrame(ServerPlayer player) {
        CompoundTag tag = player.getPersistentData().getCompound(FRAME_KEY);
        ResourceLocation dimension = tag.isEmpty() ? null : ResourceLocation.tryParse(tag.getString(DIMENSION_KEY));
        Quaternionf orientation = dimension == null ? new Quaternionf() : new Quaternionf(
                (float) tag.getDouble("x"), (float) tag.getDouble("y"),
                (float) tag.getDouble("z"), (float) tag.getDouble("w"));
        PacketDistributor.sendToPlayer(player, new PlanetFrameSyncPayload(dimension, orientation));
    }

    @SubscribeEvent
    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer player) syncFrame(player);
    }

    @SubscribeEvent
    public static void onChangedDimension(PlayerEvent.PlayerChangedDimensionEvent event) {
        if (!(event.getEntity() instanceof ServerPlayer player)) return;
        CompoundTag tag = player.getPersistentData().getCompound(FRAME_KEY);
        if (!tag.isEmpty() && !event.getTo().location().toString().equals(tag.getString(DIMENSION_KEY))) {
            clearFrame(player);
        }
    }

    @SubscribeEvent
    public static void onPlayerTick(PlayerTickEvent.Post event) {
        if (!(event.getEntity() instanceof ServerPlayer player) || player.tickCount % 20 != 0) return;
        if (!player.getPersistentData().contains(FRAME_KEY)) return;
        if (player.getY() < AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks()) clearFrame(player);
    }

    @SubscribeEvent
    public static void onRespawn(PlayerEvent.PlayerRespawnEvent event) {
        if (event.getEntity() instanceof ServerPlayer player && !event.isEndConquered()) clearFrame(player);
    }
}
