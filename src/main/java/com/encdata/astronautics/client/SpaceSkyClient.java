package com.encdata.astronautics.client;

import com.encdata.astronautics.api.celestial.AstronauticsCelestialApi;
import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.PlanetTransitions;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceFlightPhysics;
import com.encdata.astronautics.space.SpaceVec3;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

import java.util.Map;

public final class SpaceSkyClient {
    private static final double PRECIPITATION_FADE_START = 8.0;
    private static final double PRECIPITATION_FADE_RANGE = 56.0;
    private static final double MOON_MOTION_STEP_DAYS = 0.01;
    private static final Matrix4f SAVED_MOON_POSE = new Matrix4f();
    private static final Quaternionf PLANET_FRAME = new Quaternionf();
    private static ResourceLocation planetFrameDimension;
    private static boolean moonPoseReplaced;

    private SpaceSkyClient() {}

    public static boolean shouldSuppressVanillaSky(Camera camera) {
        Entity entity = camera.getEntity();
        if (entity == null) return false;
        if (SpaceConstants.isSpace(entity.level())) return true;

        var dimension = entity.level().dimension();
        boolean customSky = SpaceCatalog.usesCustomSkybox(dimension);
        boolean planet = SpaceCatalog.isPlanetDimension(dimension);
        if (!customSky && !planet) return false;

        double altitude = SpaceFlightPhysics.logicalAltitude(entity);
        if (customSky) return altitude < AstronauticsServerConfig.INSTANCE.spaceAltitudeBlocks();
        return altitude >= AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks()
                && vanillaSkyStrength(entity) <= 0.0f;
    }

    public static void setPlanetFrame(ResourceLocation dimension, Quaternionf orientation) {
        planetFrameDimension = dimension;
        PLANET_FRAME.set(orientation).normalize();
    }

    public static Quaternionf planetFrame(Level level) {
        if (planetFrameDimension == null || level == null
                || !planetFrameDimension.equals(level.dimension().location())) {
            return null;
        }
        return new Quaternionf(PLANET_FRAME);
    }

    public static float vanillaSkyStrength(Entity observer) {
        if (observer == null) return 1.0f;
        CelestialBodyData body = SpaceCatalog.bodyForDimension(observer.level().dimension()).orElse(null);
        if (body == null || AstronauticsCelestialApi.environment(body).customSkybox()) return 1.0f;
        float partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        return (float) PlanetTransitions.groundHaze(body, observer.getPosition(partialTick).y);
    }

    public static float vanillaSkyStrength() {
        return vanillaSkyStrength(Minecraft.getInstance().gameRenderer.getMainCamera().getEntity());
    }

    public static Vec3 skyColor(Vec3 original) {
        float strength = vanillaSkyStrength();
        if (strength >= 1.0f) return original;
        float[] fog = RenderSystem.getShaderFogColor();
        return new Vec3(fog[0], fog[1], fog[2]).lerp(original, strength);
    }

    public static float[] sunriseColor(float[] original) {
        float strength = vanillaSkyStrength();
        if (original == null || strength >= 1.0f) return original;
        if (strength <= 0.0f) return null;
        return new float[]{original[0], original[1], original[2], original[3] * strength};
    }

    public static float rainLevel(float original) {
        float strength = vanillaSkyStrength();
        if (strength >= 1.0f) return original;
        return 1.0f - (1.0f - original) * strength;
    }

    public static float precipitation(ClientLevel level, float original, double cameraY) {
        if (original <= 0.0f) return original;
        float cloudHeight = level.effects().getCloudHeight();
        double top = Float.isNaN(cloudHeight)
                ? AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks() : cloudHeight;
        double fraction = Math.clamp((cameraY - top - PRECIPITATION_FADE_START) / PRECIPITATION_FADE_RANGE, 0.0, 1.0);
        return (float) (original * (1.0 - fraction * fraction * (3.0 - 2.0 * fraction)));
    }

    public static int placeMoon(ClientLevel level, int vanillaPhase, Matrix4f pose, Matrix4f modelView,
                                float partialTick) {
        moonPoseReplaced = false;
        Entity observer = Minecraft.getInstance().gameRenderer.getMainCamera().getEntity();
        if (observer == null || observer.level() != level) return vanillaPhase;
        CelestialBodyData body = SpaceCatalog.bodyForDimension(level.dimension()).orElse(null);
        if (body == null || AstronauticsCelestialApi.environment(body).customSkybox() || body.bodies().isEmpty()) return vanillaPhase;

        double timeDays = CelestialObserver.timeDays(level);
        for (CelestialGalaxyCache.ResolvedGalaxy resolved : CelestialGalaxyCache.resolve(timeDays)) {
            Map<ResourceLocation, SpaceVec3> positions = resolved.positions();
            SpaceVec3 planet = positions.get(body.id());
            if (planet == null) continue;
            SpaceVec3 sun = null;
            for (GalaxyData.StarData star : resolved.galaxy().stars()) {
                sun = positions.get(star.id());
                if (sun != null) break;
            }
            CelestialBodyData moon = mainMoon(body, positions, planet);
            if (sun == null || moon == null) return vanillaPhase;

            Quaternionf sky = CelestialObserver.skyOrientation(observer);
            Vector3f surface = sky.transformInverse(new Vector3f(0.0f, (float) body.radius(), 0.0f));
            SpaceVec3 moonPosition = positions.get(moon.id());
            Vector3d toMoon = new Vector3d(moonPosition.x() - planet.x() - surface.x,
                    moonPosition.y() - planet.y() - surface.y, moonPosition.z() - planet.z() - surface.z);
            if (toMoon.lengthSquared() < 1.0e-8) return vanillaPhase;
            toMoon.normalize();
            Vector3f moonDirection = sky.transform(new Vector3f((float) toMoon.x, (float) toMoon.y, (float) toMoon.z))
                    .normalize();
            Vector3d sunVector = PlanetTransitions.vanillaSunDirection(level.getTimeOfDay(partialTick));
            Vector3f sunDirection = new Vector3f((float) sunVector.x, (float) sunVector.y, (float) sunVector.z);

            double elongation = Math.acos(Math.clamp(moonDirection.dot(sunDirection), -1.0f, 1.0f));
            int steps = (int) Math.clamp(Math.round((Math.PI - elongation) / (Math.PI / 4.0)), 0L, 4L);
            boolean waxing = waxing(moon, resolved.galaxy(), timeDays, planet, moonPosition, sun);
            boolean crescentOrGibbous = steps != 0 && steps != 4;
            int phase = crescentOrGibbous && waxing ? 8 - steps : steps;

            Vector3f towardSun = new Vector3f(sunDirection).fma(-sunDirection.dot(moonDirection), moonDirection);
            if (towardSun.lengthSquared() < 1.0e-6f) {
                towardSun.set(0.0f, 0.0f, 1.0f).fma(-moonDirection.z, moonDirection);
                if (towardSun.lengthSquared() < 1.0e-6f) towardSun.set(1.0f, 0.0f, 0.0f).fma(-moonDirection.x, moonDirection);
            }
            towardSun.normalize();
            Vector3f side = crescentOrGibbous && waxing ? towardSun.negate() : towardSun;
            Vector3f down = new Vector3f(moonDirection).negate();
            Vector3f depth = new Vector3f(moonDirection).cross(side);
            Matrix4f orientation = new Matrix4f(new Matrix3f(side, down, depth));

            SAVED_MOON_POSE.set(pose);
            pose.set(modelView).mul(orientation);
            moonPoseReplaced = true;
            return phase;
        }
        return vanillaPhase;
    }

    public static void restoreMoonPose(Matrix4f pose) {
        if (!moonPoseReplaced) return;
        pose.set(SAVED_MOON_POSE);
        moonPoseReplaced = false;
    }

    private static CelestialBodyData mainMoon(CelestialBodyData body, Map<ResourceLocation, SpaceVec3> positions,
                                              SpaceVec3 planet) {
        CelestialBodyData best = null;
        double bestSize = 0.0;
        for (CelestialBodyData child : body.bodies()) {
            SpaceVec3 position = positions.get(child.id());
            if (position == null) continue;
            SpaceVec3 offset = position.subtract(planet);
            double distance = Math.sqrt(offset.x() * offset.x() + offset.y() * offset.y() + offset.z() * offset.z());
            if (distance <= body.radius()) continue;
            double size = child.radius() / distance;
            if (size > bestSize) {
                bestSize = size;
                best = child;
            }
        }
        return best;
    }

    private static boolean waxing(CelestialBodyData moon, GalaxyData galaxy, double timeDays, SpaceVec3 planet,
                                  SpaceVec3 moonPosition, SpaceVec3 sun) {
        double scaled = timeDays * galaxy.timeScale();
        SpaceVec3 now = moon.positionAt(scaled);
        SpaceVec3 later = moon.positionAt(scaled + MOON_MOTION_STEP_DAYS * galaxy.timeScale());
        Vector3d current = new Vector3d(moonPosition.x() - planet.x(), moonPosition.y() - planet.y(),
                moonPosition.z() - planet.z());
        Vector3d next = new Vector3d(current).add(later.x() - now.x(), later.y() - now.y(), later.z() - now.z());
        Vector3d sunDirection = new Vector3d(sun.x() - planet.x(), sun.y() - planet.y(), sun.z() - planet.z());
        if (current.lengthSquared() < 1.0e-8 || next.lengthSquared() < 1.0e-8
                || sunDirection.lengthSquared() < 1.0e-8) {
            return false;
        }
        sunDirection.normalize();
        return next.normalize().dot(sunDirection) < current.normalize().dot(sunDirection);
    }
}
