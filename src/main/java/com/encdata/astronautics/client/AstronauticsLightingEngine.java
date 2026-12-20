package com.encdata.astronautics.client;

import com.encdata.astronautics.api.stellar.AstronauticsStellarApi;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.PlanetTransitions;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceVec3;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.light.data.PointLightData;
import foundry.veil.api.client.render.light.renderer.LightRenderHandle;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import org.joml.Quaternionf;
import org.joml.Vector3d;
import org.joml.Vector3f;

public final class AstronauticsLightingEngine {
    private static final double LIGHT_DISTANCE = 1_000_000.0;
    private static final float LIGHT_RADIUS = 100_000_000.0F;
    private static final AstronauticsLightingEngine INSTANCE = new AstronauticsLightingEngine();
    private LightRenderHandle<PointLightData> primaryHandle;
    private LightRenderHandle<PointLightData> secondaryHandle;
    private int lastPrimaryHash;
    private int lastSecondaryHash;

    private AstronauticsLightingEngine() {}

    public static AstronauticsLightingEngine instance() { return INSTANCE; }

    public void tick(Level currentLevel) {
        if (currentLevel == null) {
            clear();
            return;
        }
        Entity observer = Minecraft.getInstance().getCameraEntity();
        if (observer == null) return;
        float strength = 1.0f;
        if (!SpaceConstants.isSpace(currentLevel) && !SpaceCatalog.usesCustomSkybox(currentLevel.dimension())) {
            strength = SpaceCatalog.isPlanetDimension(currentLevel.dimension())
                    ? (float) PlanetTransitions.skyFade(observer.getY()) : 0.0f;
            if (strength <= 0.0f) {
                clear();
                return;
            }
        }
        double timeDays = CelestialObserver.timeDays(currentLevel);
        SpaceVec3 receiver = CelestialObserver.universePosition(observer);
        Quaternionf celestialOrientation = CelestialObserver.skyOrientation(observer);
        Candidate primary = null;
        Candidate secondary = null;
        for (CelestialGalaxyCache.ResolvedGalaxy resolved : CelestialGalaxyCache.resolve(timeDays)) {
            GalaxyData galaxy = resolved.galaxy();
            var positions = resolved.positions();
            for (GalaxyData.StarData star : galaxy.stars()) {
                if (!AstronauticsStellarApi.emitsLight(star)) continue;
                SpaceVec3 position = positions.get(star.id());
                if (position == null) continue;
                double dx = position.x() - receiver.x();
                double dy = position.y() - receiver.y();
                double dz = position.z() - receiver.z();
                double distanceSquared = dx * dx + dy * dy + dz * dz;
                if (distanceSquared < 1.0e-8) continue;
                float scale = (float) (1.0 / Math.sqrt(distanceSquared));
                Vector3f direction = new Vector3f((float) (dx * scale),
                        (float) (dy * scale), (float) (dz * scale));
                celestialOrientation.transform(direction).normalize();
                Vector3f color = StarColor.fromTemperature(star.temperature())
                        .mul(AtmosphericLightTransmission.transmittance(observer, direction));
                Candidate candidate = new Candidate(direction,
                        color,
                        strength * (float) Math.clamp(star.luminosity() / Math.max(1.0, distanceSquared) * 100_000.0, 0.05, 8.0));
                if (primary == null || candidate.brightness > primary.brightness) {
                    secondary = primary;
                    primary = candidate;
                } else if (secondary == null || candidate.brightness > secondary.brightness) {
                    secondary = candidate;
                }
            }
        }
        if (primary == null) {
            clear();
            return;
        }
        apply(primary, secondary == null ? new Candidate(new Vector3f(primary.direction).negate(),
                new Vector3f(primary.color).mul(0.15f), 0.0f) : secondary, observer);
    }

    private void apply(Candidate primary, Candidate secondary, Entity observer) {
        Vector3d primaryPosition = lightPosition(observer, primary.direction);
        Vector3d secondaryPosition = lightPosition(observer, secondary.direction);
        int primaryHash = hash(primary, primaryPosition);
        int secondaryHash = hash(secondary, secondaryPosition);
        if (primaryHandle == null) {
            PointLightData data = new PointLightData();
            setLight(data, primary, primaryPosition);
            primaryHandle = VeilRenderSystem.renderer().getLightRenderer().addLight(data);
        } else if (primaryHash != lastPrimaryHash) {
            setLight(primaryHandle.getLightData(), primary, primaryPosition);
            primaryHandle.markDirty();
        }
        if (secondaryHandle == null && secondary.brightness > 0.0f) {
            PointLightData data = new PointLightData();
            setLight(data, secondary, secondaryPosition);
            secondaryHandle = VeilRenderSystem.renderer().getLightRenderer().addLight(data);
        } else if (secondaryHandle != null && secondary.brightness <= 0.0f) {
            secondaryHandle.free();
            secondaryHandle = null;
        } else if (secondaryHandle != null && secondaryHash != lastSecondaryHash) {
            setLight(secondaryHandle.getLightData(), secondary, secondaryPosition);
            secondaryHandle.markDirty();
        }
        lastPrimaryHash = primaryHash;
        lastSecondaryHash = secondaryHash;
    }

    private static void setLight(PointLightData data, Candidate candidate, Vector3d position) {
        data.setPosition(position)
                .setRadius(LIGHT_RADIUS)
                .setOcclusionEnabled(false)
                .setColor(candidate.color.x, candidate.color.y, candidate.color.z)
                .setBrightness(candidate.brightness);
    }

    private static Vector3d lightPosition(Entity observer, Vector3f direction) {
        return new Vector3d(
                observer.getX() + direction.x * LIGHT_DISTANCE,
                observer.getY() + direction.y * LIGHT_DISTANCE,
                observer.getZ() + direction.z * LIGHT_DISTANCE);
    }

    public void clear() {
        if (primaryHandle != null) primaryHandle.free();
        if (secondaryHandle != null) secondaryHandle.free();
        primaryHandle = null;
        secondaryHandle = null;
        lastPrimaryHash = 0;
        lastSecondaryHash = 0;
    }

    private static int hash(Candidate candidate, Vector3d position) {
        int result = 17;
        result = 31 * result + Float.floatToIntBits(candidate.direction.x);
        result = 31 * result + Float.floatToIntBits(candidate.direction.y);
        result = 31 * result + Float.floatToIntBits(candidate.direction.z);
        result = 31 * result + Float.floatToIntBits(candidate.color.x);
        result = 31 * result + Float.floatToIntBits(candidate.color.y);
        result = 31 * result + Float.floatToIntBits(candidate.color.z);
        result = 31 * result + Float.floatToIntBits(candidate.brightness);
        result = 31 * result + Double.hashCode(position.x);
        result = 31 * result + Double.hashCode(position.y);
        return 31 * result + Double.hashCode(position.z);
    }

    private record Candidate(Vector3f direction, Vector3f color, float brightness) {}
}
