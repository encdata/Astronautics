package com.encdata.astronautics.space;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import net.minecraft.world.level.GameRules;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3d;
import org.joml.Quaterniond;
import org.joml.Quaterniondc;
import org.joml.Vector3d;

import java.util.Locale;
import java.util.Map;

public final class PlanetTransitions {
    private static final double ARRIVAL_X = 0.5;
    private static final double ARRIVAL_Z = 0.5;
    private static final double EXIT_MARGIN = 50.0;
    private static final double SKY_FADE_RANGE = 2000.0;
    private static final double GROUND_HAZE_RANGE = 600.0;

    private PlanetTransitions() {}

    public static double progress(double altitude) {
        AstronauticsServerConfig config = AstronauticsServerConfig.INSTANCE;
        double start = config.celestialVisibilityStartBlocks();
        double end = config.spaceAltitudeBlocks();
        if (end <= start) return altitude >= end ? 1.0 : 0.0;
        return Math.clamp((altitude - start) / (end - start), 0.0, 1.0);
    }

    public static double distanceFromCenter(CelestialBodyData body, double altitude) {
        return body.radius() + AstronauticsServerConfig.INSTANCE.planetExitClearance.get() * progress(altitude);
    }

    public static double altitudeAt(CelestialBodyData body, double distance) {
        AstronauticsServerConfig config = AstronauticsServerConfig.INSTANCE;
        double start = config.celestialVisibilityStartBlocks();
        double end = config.spaceAltitudeBlocks();
        double clearance = config.planetExitClearance.get();
        double fraction = clearance <= 0.0 ? 1.0
                : Math.clamp((distance - body.radius()) / clearance, 0.0, 1.0);
        return start + (end - start) * fraction;
    }

    public static double skyFade(double altitude) {
        AstronauticsServerConfig config = AstronauticsServerConfig.INSTANCE;
        double visibilityStart = config.celestialVisibilityStartBlocks();
        double end = Math.clamp(config.planetArrivalYBlocks(), visibilityStart, config.spaceAltitudeBlocks());
        double start = Math.max(visibilityStart, end - SKY_FADE_RANGE);
        if (end <= start) return altitude >= end ? 1.0 : 0.0;
        double fraction = Math.clamp((altitude - start) / (end - start), 0.0, 1.0);
        return fraction * fraction * (3.0 - 2.0 * fraction);
    }

    public static double groundHaze(CelestialBodyData body, double altitude) {
        if (body == null) return 0.0;
        double start = AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks();
        double fraction = Math.clamp((altitude - start) / GROUND_HAZE_RANGE, 0.0, 1.0);
        return 1.0 - fraction * fraction * (3.0 - 2.0 * fraction);
    }

    public static double frameWeight(CelestialBodyData body, double altitude) {
        double start = AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks();
        double end = arrivalAltitude(body, entryDistance(body));
        if (end <= start) return altitude >= end ? 1.0 : 0.0;
        double fraction = Math.clamp((altitude - start) / (end - start), 0.0, 1.0);
        return fraction * fraction * (3.0 - 2.0 * fraction);
    }

    public static double entryDistance(CelestialBodyData body) {
        AstronauticsServerConfig config = AstronauticsServerConfig.INSTANCE;
        double derived = distanceFromCenter(body, config.planetArrivalYBlocks());
        double minimum = body.radius() + config.planetEntryClearance.get();
        double exit = body.radius() + config.planetExitClearance.get();
        return Math.min(Math.max(derived, minimum), Math.max(body.radius(), exit - 1.0));
    }

    public static double arrivalAltitude(CelestialBodyData body, double distance) {
        double highest = Math.max(1.0, AstronauticsServerConfig.INSTANCE.spaceAltitudeBlocks() - EXIT_MARGIN);
        return Math.clamp(altitudeAt(body, distance), 0.0, highest);
    }

    public static SpacePosition bodyPosition(CelestialBodyData body, double timeDays) {
        return CelestialPositionResolver.resolvePosition(body.id(), SpaceCatalog.galaxies().values(), timeDays);
    }

    public static Vector3d bodyVelocity(CelestialBodyData body, Level level) {
        if (!level.getGameRules().getBoolean(GameRules.RULE_DAYLIGHT)) return new Vector3d();
        Vector3d velocity = CelestialPositionResolver.bodyVelocity(body.id(), level.getDayTime() / 24000.0);
        return velocity == null || !velocity.isFinite() ? new Vector3d() : velocity;
    }

    public static SpacePosition exitReference(SpacePosition bodyPosition, CelestialBodyData body,
                                              double altitude, Quaterniondc toSpace) {
        Vector3d up = toSpace.transform(new Vector3d(0.0, distanceFromCenter(body, altitude), 0.0));
        return bodyPosition.add(new SpaceVec3(up.x, up.y, up.z));
    }

    public static SpacePosition exitRoot(SpacePosition reference, Vec3 planetReference, Vec3 planetRoot,
                                         Quaterniondc toSpace) {
        Vector3d offset = toSpace.transform(new Vector3d(planetRoot.x - planetReference.x,
                planetRoot.y - planetReference.y, planetRoot.z - planetReference.z));
        return reference.add(new SpaceVec3(offset.x, offset.y, offset.z));
    }

    public static double distance(SpacePosition bodyPosition, SpacePosition point) {
        Vector3d delta = new Vector3d();
        if (!bodyPosition.deltaWithin(point, Double.MAX_VALUE, delta)) return Double.POSITIVE_INFINITY;
        return delta.length();
    }

    public static Vec3 arrivalReference(CelestialBodyData body, double distance) {
        return new Vec3(ARRIVAL_X, arrivalAltitude(body, distance), ARRIVAL_Z);
    }

    public static Vec3 arrivalRoot(Vec3 arrivalReference, SpacePosition spaceReference, SpacePosition spaceRoot,
                                   Quaterniondc toPlanet) {
        Vector3d offset = new Vector3d();
        if (!spaceReference.deltaWithin(spaceRoot, Double.MAX_VALUE, offset)) offset.zero();
        toPlanet.transform(offset);
        return arrivalReference.add(offset.x, offset.y, offset.z);
    }

    public static Quaterniond identity() {
        return new Quaterniond();
    }


    public static Quaterniond skyBase(CelestialBodyData body, SpaceVec3 bodyPosition, SpaceVec3 sunPosition,
                                   double timeDays, double timeOfDay) {
        if (body == null || bodyPosition == null || sunPosition == null) return new Quaterniond();
        if (!AstronauticsCelestialApi.environment(body).customSkybox()) return vanillaAligned(bodyPosition, sunPosition, timeOfDay);
        SpaceVec3 sunVector = sunPosition.subtract(bodyPosition);
        Vector3d source = new Vector3d(sunVector.x(), sunVector.y(), sunVector.z());
        if (source.lengthSquared() < 1.0e-8) return new Quaterniond();
        source.normalize();

        Vector3d axis = switch (AstronauticsCelestialApi.environment(body).skyRotationAxis().toLowerCase(Locale.ROOT)) {
            case "x" -> new Vector3d(1.0, 0.0, 0.0);
            case "y" -> new Vector3d(0.0, 1.0, 0.0);
            default -> new Vector3d(0.0, 0.0, 1.0);
        };
        Vector3d horizon = axis.z != 0.0 ? new Vector3d(1.0, 0.0, 0.0) : new Vector3d(0.0, 0.0, 1.0);
        double dayAngle = body.visual().rotationAt(timeDays);
        Quaterniond faceSunAtHorizon = new Quaterniond().rotationTo(source, horizon);
        Quaterniond rotateDay = new Quaterniond().rotateAxis(dayAngle, axis.x, axis.y, axis.z);
        return rotateDay.mul(faceSunAtHorizon);
    }

    public static Quaterniond poleFrame(Quaterniondc base) {
        Vector3d pole = base.transform(new Vector3d(0.0, 1.0, 0.0));
        if (pole.lengthSquared() < 1.0e-12) return new Quaterniond();
        return new Quaterniond().rotationTo(pole.normalize(), new Vector3d(0.0, 1.0, 0.0));
    }

    public static Vector3d vanillaSunDirection(double timeOfDay) {
        double angle = timeOfDay * Math.PI * 2.0;
        return new Vector3d(-Math.sin(angle), Math.cos(angle), 0.0);
    }

    private static Quaterniond vanillaAligned(SpaceVec3 bodyPosition, SpaceVec3 sunPosition, double timeOfDay) {
        SpaceVec3 sunVector = sunPosition.subtract(bodyPosition);
        Vector3d sun = new Vector3d(sunVector.x(), sunVector.y(), sunVector.z());
        if (sun.lengthSquared() < 1.0e-8) return new Quaterniond();
        sun.normalize();
        Vector3d north = new Vector3d(0.0, 1.0, 0.0).fma(-sun.y, sun);
        if (north.lengthSquared() < 1.0e-8) north.set(1.0, 0.0, 0.0).fma(-sun.x, sun);
        north.normalize();
        Vector3d sunTarget = vanillaSunDirection(timeOfDay);
        Vector3d northTarget = new Vector3d(0.0, 0.0, -1.0);
        Matrix3d source = new Matrix3d(sun, north, new Vector3d(sun).cross(north));
        Matrix3d target = new Matrix3d(sunTarget, northTarget, new Vector3d(sunTarget).cross(northTarget));
        Matrix3d rotation = target.mul(source.transpose());
        return new Quaterniond().setFromNormalized(rotation).normalize();
    }

    public static Quaterniond skyBase(CelestialBodyData body, Level level) {
        if (body == null) return new Quaterniond();
        double timeDays = level.getDayTime() / 24000.0;
        double timeOfDay = level.getTimeOfDay(1.0f);
        for (GalaxyData galaxy : SpaceCatalog.galaxies().values()) {
            Map<net.minecraft.resources.ResourceLocation, SpaceVec3> positions =
                    CelestialPositionResolver.resolve(galaxy, timeDays);
            SpaceVec3 bodyPosition = positions.get(body.id());
            if (bodyPosition == null) continue;
            SpaceVec3 sunPosition = null;
            for (GalaxyData.StarData star : galaxy.stars()) {
                sunPosition = positions.get(star.id());
                if (sunPosition != null) break;
            }
            return skyBase(body, bodyPosition, sunPosition, timeDays, timeOfDay);
        }
        return new Quaterniond();
    }
}
