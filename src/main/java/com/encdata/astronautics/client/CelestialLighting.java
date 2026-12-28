package com.encdata.astronautics.client;

import static com.encdata.astronautics.client.CelestialShaderUniforms.setFloat;
import static com.encdata.astronautics.client.CelestialShaderUniforms.setVector;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.CelestialVisualData;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.SpaceVec3;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.shader.program.ShaderProgram;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import org.joml.Quaternionf;
import org.joml.Vector3f;

final class CelestialLighting {
    private static final ResourceLocation CELESTIAL_SHADER = id("celestial");
    private static final ResourceLocation CELESTIAL_MATERIAL_SHADER = id("celestial_material");
    static final double REFERENCE_SOLAR_DISTANCE = 320_000.0;

    record SunSource(Vector3f direction, Vector3f color) {}

    private static final List<Occulter> ACTIVE_OCCULTERS = new ArrayList<>();
    private static final Map<SpaceVec3, StarRenderData> ACTIVE_STARS = new HashMap<>();
    private static final Map<SpaceVec3, SpaceVec3> SOURCE_POSITIONS = new HashMap<>();
    private static final Map<SpaceVec3, Double> RENDER_SCALES = new HashMap<>();
    private static final Map<SpaceVec3, SpaceVec3> DOMINANT_SUNS = new HashMap<>();
    private static final Map<SpaceVec3, Occulter> STRONGEST_BLOCKERS = new HashMap<>();
    private static final Quaternionf SKY_ORIENTATION = new Quaternionf();
    private static final Vector3f HAZE_COLOR = new Vector3f();
    private static final Vector3f HAZE_ORIGIN = new Vector3f();
    private static SpaceVec3 hazeBody;
    private static float hazeStrength;
    private static float hazeBreakup;
    private static Object activeScene;
    private static long activeSceneRevision = Long.MIN_VALUE;

    private CelestialLighting() {}

    static Vector3f sunDirection(SpaceVec3 body, SpaceVec3 sun) {
        if (body == null || sun == null) return new Vector3f(0.35f, 0.8f, 0.45f).normalize();
        SpaceVec3 from = SOURCE_POSITIONS.getOrDefault(body, body);
        SpaceVec3 to = SOURCE_POSITIONS.getOrDefault(sun, sun);
        Vector3f direction = new Vector3f((float) (to.x() - from.x()), (float) (to.y() - from.y()),
                (float) (to.z() - from.z()));
        if (direction.lengthSquared() < 1.0e-12f) return new Vector3f(0.35f, 0.8f, 0.45f).normalize();
        return direction.normalize();
    }

    static void setSkyOrientation(Quaternionf orientation) {
        SKY_ORIENTATION.set(orientation);
    }

    static void setSkyRotation(ShaderProgram shader) {
        setVector(shader, "SkyRotation", SKY_ORIENTATION.x, SKY_ORIENTATION.y, SKY_ORIENTATION.z, SKY_ORIENTATION.w);
    }

    static void setGroundHaze(SpaceVec3 body, SpaceVec3 observer, float strength, float breakup, Vector3f color) {
        hazeBody = body;
        hazeStrength = strength;
        hazeBreakup = breakup;
        HAZE_COLOR.set(color);
        HAZE_ORIGIN.set((float) (observer.x() - body.x()), (float) (observer.y() - body.y()),
                (float) (observer.z() - body.z()));
    }

    static float groundHaze() {
        return hazeStrength;
    }

    static void setHazeStrength(ShaderProgram shader, SpaceVec3 body) {
        boolean active = hazeBody != null && hazeBody.equals(body);
        setVector(shader, "HazeParams", active ? hazeStrength : 0.0f, hazeBreakup, 0.0f, 0.0f);
    }

    static void setHaze(ShaderProgram shader, SpaceVec3 body) {
        setHazeStrength(shader, body);
        setVector(shader, "HazeColor", HAZE_COLOR);
        setVector(shader, "HazeOrigin", HAZE_ORIGIN);
        setSkyRotation(shader);
    }

    static void clearFrame() {
        activeScene = null;
        activeSceneRevision = Long.MIN_VALUE;
        hazeBody = null;
        hazeStrength = 0.0f;
        ACTIVE_OCCULTERS.clear();
        ACTIVE_STARS.clear();
        SOURCE_POSITIONS.clear();
        RENDER_SCALES.clear();
        DOMINANT_SUNS.clear();
        STRONGEST_BLOCKERS.clear();
    }

    static boolean beginFrame(Object scene, long sceneRevision) {
        hazeBody = null;
        hazeStrength = 0.0f;
        if (activeScene == scene && activeSceneRevision == sceneRevision) return false;
        activeScene = scene;
        activeSceneRevision = sceneRevision;
        ACTIVE_OCCULTERS.clear();
        ACTIVE_STARS.clear();
        SOURCE_POSITIONS.clear();
        RENDER_SCALES.clear();
        DOMINANT_SUNS.clear();
        STRONGEST_BLOCKERS.clear();
        return true;
    }

    static void registerStar(SpaceVec3 renderPosition, SpaceVec3 sourcePosition,
                             GalaxyData.StarData star, double renderScale) {
        ACTIVE_STARS.put(renderPosition, new StarRenderData(star, sourcePosition, renderScale));
        SOURCE_POSITIONS.put(renderPosition, sourcePosition);
        RENDER_SCALES.put(renderPosition, renderScale);
    }

    static void registerOcculter(SpaceVec3 position, double radius) {
        if (position != null && radius > 0.0) ACTIVE_OCCULTERS.add(new Occulter(position, radius));
    }

    static void collectOcculters(Iterable<CelestialBodyData> bodies, Map<ResourceLocation, SpaceVec3> positions,
                                 Map<ResourceLocation, SpaceVec3> sourcePositions,
                                 Map<ResourceLocation, Double> renderScales,
                                 Predicate<CelestialBodyData> isObserverBody) {
        for (CelestialBodyData body : bodies) {
            SpaceVec3 position = positions.get(body.id());
            if (position != null && !isObserverBody.test(body)) {
                double scale = renderScales.getOrDefault(body.id(), 1.0);
                ACTIVE_OCCULTERS.add(new Occulter(position, body.radius() * scale));
                SOURCE_POSITIONS.put(position, sourcePositions.get(body.id()));
                RENDER_SCALES.put(position, scale);
            }
            collectOcculters(body.bodies(), positions, sourcePositions, renderScales, isObserverBody);
        }
    }

    static void configureCelestialLighting(SpaceVec3 body, double radius, CelestialVisualData visual,
                                           List<SpaceVec3> suns, boolean materialPass,
                                           boolean enabled, boolean nightOnly) {
        ResourceLocation shaderId = materialPass ? CELESTIAL_MATERIAL_SHADER : CELESTIAL_SHADER;
        ShaderProgram shader = VeilRenderSystem.setShader(shaderId);
        if (shader == null) throw new IllegalStateException("Missing celestial shader " + shaderId);

        SpaceVec3 sun = dominantSun(body, suns);
        Vector3f sunDirection = sunDirection(body, sun);
        var lighting = visual.lighting();
        float irradiance = sun == null ? 0.0f : (float) irradianceAt(body, sun);
        setVector(shader, "SunDirection", sunDirection);
        setVector(shader, "SunCenter", sun == null ? 0.0f : (float) (sun.x() - body.x()),
                sun == null ? 0.0f : (float) (sun.y() - body.y()),
                sun == null ? 0.0f : (float) (sun.z() - body.z()));
        setFloat(shader, "SunRadius", sun == null ? 0.0f : (float) starRadius(sun));
        setVector(shader, "LightingParams", (float) radius, lighting.ambient(), lighting.diffuse() * irradiance);
        if (!materialPass) setFloat(shader, "LightingEnabled", nightOnly ? 2.0f : enabled ? 1.0f : 0.0f);
        setHaze(shader, body);
        if (materialPass) {
            setFloat(shader, "MaterialSpecular", lighting.specular());
            setFloat(shader, "MaterialRoughness", lighting.materialRoughness());
        }

        Occulter blocker = strongestBlocker(body, sun);
        if (blocker == null) {
            setVector(shader, "BlockerCenter", 0.0f, 0.0f, 0.0f);
            setFloat(shader, "BlockerRadius", 0.0f);
        } else {
            setVector(shader, "BlockerCenter", (float) (blocker.position().x() - body.x()),
                    (float) (blocker.position().y() - body.y()), (float) (blocker.position().z() - body.z()));
            setFloat(shader, "BlockerRadius", (float) blocker.radius());
        }

        if (visual.geometry().rings().isEmpty()) {
            setVector(shader, "RingNormal", 0.0f, 1.0f, 0.0f);
            setVector(shader, "RingData", 0.0f, 0.0f, 0.0f, 0.0f);
        } else {
            var ring = visual.geometry().rings().getFirst();
            double scale = renderScale(body);
            Vector3f ringNormal = new Quaternionf()
                    .rotateY((float) Math.toRadians(visual.geometry().poleYaw()))
                    .rotateX((float) Math.toRadians(visual.geometry().polePitch()))
                    .rotateZ((float) Math.toRadians(ring.tilt() + visual.geometry().axialTilt()))
                    .transform(new Vector3f(0.0f, 1.0f, 0.0f));
            setVector(shader, "RingNormal", ringNormal);
            setVector(shader, "RingData", (float) (ring.innerRadius() * scale),
                    (float) (ring.outerRadius() * scale),
                    ring.shadowDensity(), ring.selfShadowStrength() * visual.lighting().ringShadowStrength());
        }
    }

    static Vector3f primarySunDirection(CelestialBodyData body, Level level) {
        SunSource source = primarySun(body, level);
        return source == null ? null : new Vector3f(source.direction());
    }

    static SunSource primarySun(CelestialBodyData body, Level level) {
        if (body == null) return null;
        double timeDays = CelestialObserver.timeDays(level);
        for (CelestialGalaxyCache.ResolvedGalaxy resolved : CelestialGalaxyCache.resolve(timeDays)) {
            GalaxyData galaxy = resolved.galaxy();
            var positions = resolved.positions();
            SpaceVec3 bodyPosition = positions.get(body.id());
            if (bodyPosition == null) continue;
            for (GalaxyData.StarData star : galaxy.stars()) {
                SpaceVec3 starPosition = positions.get(star.id());
                if (starPosition == null) continue;
                Vector3f direction = new Vector3f((float) (starPosition.x() - bodyPosition.x()),
                        (float) (starPosition.y() - bodyPosition.y()),
                        (float) (starPosition.z() - bodyPosition.z()));
                if (direction.lengthSquared() > 1.0e-8f) {
                    return new SunSource(direction.normalize(), StarColor.fromTemperature(star.temperature()));
                }
            }
        }
        return null;
    }

    static Vector3f starColor(SpaceVec3 position) {
        StarRenderData star = ACTIVE_STARS.get(position);
        return star == null ? new Vector3f(1.0f) : StarColor.fromTemperature(star.data().temperature());
    }

    static SpaceVec3 dominantSun(SpaceVec3 receiver, List<SpaceVec3> suns) {
        if (DOMINANT_SUNS.containsKey(receiver)) return DOMINANT_SUNS.get(receiver);
        SpaceVec3 best = null;
        double bestIrradiance = -1.0;
        for (SpaceVec3 sun : suns) {
            double irradiance = irradianceAt(receiver, sun);
            if (irradiance > bestIrradiance) {
                bestIrradiance = irradiance;
                best = sun;
            }
        }
        DOMINANT_SUNS.put(receiver, best);
        return best;
    }

    static double irradianceAt(SpaceVec3 receiver, SpaceVec3 star) {
        SpaceVec3 sourceReceiver = SOURCE_POSITIONS.getOrDefault(receiver, receiver);
        SpaceVec3 sourceStar = SOURCE_POSITIONS.getOrDefault(star, star);
        double distance = distance(sourceReceiver, sourceStar);
        return starLuminosity(star) * REFERENCE_SOLAR_DISTANCE * REFERENCE_SOLAR_DISTANCE
                / Math.max(distance * distance, 1.0);
    }

    static double distance(SpaceVec3 first, SpaceVec3 second) {
        double x = second.x() - first.x();
        double y = second.y() - first.y();
        double z = second.z() - first.z();
        return Math.sqrt(x * x + y * y + z * z);
    }

    static double starLuminosity(SpaceVec3 position) {
        StarRenderData star = ACTIVE_STARS.get(position);
        return star == null ? 1.0 : Math.max(0.0, star.data().luminosity());
    }

    private static double starRadius(SpaceVec3 position) {
        StarRenderData star = ACTIVE_STARS.get(position);
        return star == null ? 0.0 : Math.max(0.0, star.data().radius() * star.renderScale());
    }

    private static double renderScale(SpaceVec3 position) {
        return RENDER_SCALES.getOrDefault(position, 1.0);
    }

    private static Occulter strongestBlocker(SpaceVec3 receiver, SpaceVec3 sun) {
        if (STRONGEST_BLOCKERS.containsKey(receiver)) return STRONGEST_BLOCKERS.get(receiver);
        if (sun == null) {
            STRONGEST_BLOCKERS.put(receiver, null);
            return null;
        }
        double sunX = sun.x() - receiver.x();
        double sunY = sun.y() - receiver.y();
        double sunZ = sun.z() - receiver.z();
        double sunDistance = Math.sqrt(sunX * sunX + sunY * sunY + sunZ * sunZ);
        double inverseSunDistance = sunDistance < 1.0e-12 ? 0.0 : 1.0 / sunDistance;
        double lightX = sunX * inverseSunDistance;
        double lightY = sunY * inverseSunDistance;
        double lightZ = sunZ * inverseSunDistance;
        Occulter best = null;
        double bestScore = 0.0;
        for (Occulter candidate : ACTIVE_OCCULTERS) {
            double offsetX = candidate.position().x() - receiver.x();
            double offsetY = candidate.position().y() - receiver.y();
            double offsetZ = candidate.position().z() - receiver.z();
            double along = offsetX * lightX + offsetY * lightY + offsetZ * lightZ;
            if (along <= 1.0 || along >= sunDistance) continue;
            double missX = offsetX - lightX * along;
            double missY = offsetY - lightY * along;
            double missZ = offsetZ - lightZ * along;
            double miss = Math.sqrt(missX * missX + missY * missY + missZ * missZ);
            if (miss > candidate.radius() * 1.15) continue;
            double score = candidate.radius() / Math.max(1.0, miss);
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        STRONGEST_BLOCKERS.put(receiver, best);
        return best;
    }

    private record StarRenderData(GalaxyData.StarData data, SpaceVec3 sourcePosition, double renderScale) {}
    private record Occulter(SpaceVec3 position, double radius) {}

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, path);
    }
}
