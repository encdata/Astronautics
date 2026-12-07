package com.encdata.astronautics.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.space.CelestialBodyData;
import com.encdata.astronautics.space.CelestialVisualData;
import com.encdata.astronautics.space.GalaxyData;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceShipIntegration;
import foundry.veil.api.client.render.VeilRenderSystem;
import foundry.veil.api.client.render.dynamicbuffer.DynamicBufferType;
import net.minecraft.Util;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

public final class SpaceTransitionWarmup {
    private static final ResourceLocation BUFFER_SOURCE =
            ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "space_lighting");
    private static final double FLIGHT_ALTITUDE = 300.0;
    private static final int IDLE_TICKS_BEFORE_RELEASE = 1200;
    private static final Set<ResourceLocation> REQUESTED = new HashSet<>();
    private static Map<ResourceLocation, GalaxyData> preloadedCatalog;
    private static final int QUIET_SEAT_TICKS = 60;
    private static boolean buffersEnabled;
    private static int idleTicks;
    private static ResourceLocation lastDimension;
    private static int ticksSinceTransfer = Integer.MAX_VALUE;
    private static float seatYaw;
    private static float seatPitch;
    private static boolean seatedBeforeTransfer;
    private static ResourceLocation seatViewRestoredIn;

    private SpaceTransitionWarmup() {}

    static void tick(Minecraft minecraft) {
        LocalPlayer player = minecraft.player;
        if (minecraft.level == null || player == null) {
            setBuffers(false);
            idleTicks = 0;
            lastDimension = null;
            seatViewRestoredIn = null;
            return;
        }
        trackTransfers(minecraft.level);
        if (justTransferred()) {
            if (player.isPassenger()) restoreSeatView(player);
        } else {
            seatYaw = player.getYRot();
            seatPitch = player.getXRot();
            seatedBeforeTransfer = player.isPassenger();
        }
        preloadTextures(minecraft);
        if (wantsBuffers(minecraft.level, player)) {
            idleTicks = 0;
            setBuffers(true);
        } else if (buffersEnabled && ++idleTicks >= IDLE_TICKS_BEFORE_RELEASE) {
            setBuffers(false);
        }
    }

    public static boolean justTransferred() {
        Level level = Minecraft.getInstance().level;
        if (level != null && lastDimension != null && !lastDimension.equals(level.dimension().location())
                && (SpaceConstants.isSpace(level) || SpaceConstants.SPACE_LEVEL.location().equals(lastDimension))) {
            return true;
        }
        return ticksSinceTransfer <= QUIET_SEAT_TICKS;
    }

    public static void restoreSeatView(LocalPlayer player) {
        Level level = Minecraft.getInstance().level;
        if (level == null || !seatedBeforeTransfer || !justTransferred()) return;
        ResourceLocation dimension = level.dimension().location();
        if (dimension.equals(seatViewRestoredIn)) return;
        seatViewRestoredIn = dimension;
        player.setYRot(seatYaw);
        player.setXRot(seatPitch);
        player.yRotO = seatYaw;
        player.xRotO = seatPitch;
        player.setYHeadRot(seatYaw);
    }

    private static void trackTransfers(Level level) {
        ResourceLocation dimension = level.dimension().location();
        if (lastDimension != null && !lastDimension.equals(dimension)
                && (SpaceConstants.isSpace(level) || SpaceConstants.SPACE_LEVEL.location().equals(lastDimension))) {
            ticksSinceTransfer = 0;
        } else if (ticksSinceTransfer < Integer.MAX_VALUE) {
            ticksSinceTransfer++;
        }
        lastDimension = dimension;
    }

    private static boolean wantsBuffers(Level level, LocalPlayer player) {
        if (SpaceConstants.isSpace(level)) return true;
        if (!SpaceCatalog.isPlanetDimension(level.dimension())) return false;
        if (SpaceCatalog.usesCustomSkybox(level.dimension())) return true;
        return player.getY() >= FLIGHT_ALTITUDE || SpaceShipIntegration.containing(player) != null;
    }

    private static void setBuffers(boolean enabled) {
        if (buffersEnabled == enabled) return;
        buffersEnabled = enabled;
        if (enabled) {
            VeilRenderSystem.renderer().enableBuffers(BUFFER_SOURCE, DynamicBufferType.ALBEDO, DynamicBufferType.NORMAL);
        } else {
            VeilRenderSystem.renderer().disableBuffers(BUFFER_SOURCE);
        }
    }

    private static void preloadTextures(Minecraft minecraft) {
        Map<ResourceLocation, GalaxyData> galaxies = SpaceCatalog.galaxies();
        if (galaxies == preloadedCatalog || galaxies.isEmpty()) return;
        preloadedCatalog = galaxies;
        Set<ResourceLocation> textures = new HashSet<>();
        for (GalaxyData galaxy : galaxies.values()) {
            for (GalaxyData.StarData star : galaxy.stars()) {
                collect(star.visual(), textures);
                for (CelestialBodyData body : star.bodies()) collect(body, textures);
            }
        }
        for (ResourceLocation texture : textures) {
            if (REQUESTED.add(texture)) {
                minecraft.getTextureManager().preload(texture, Util.backgroundExecutor());
            }
        }
    }

    private static void collect(CelestialBodyData body, Set<ResourceLocation> textures) {
        collect(body.visual(), textures);
        for (CelestialBodyData child : body.bodies()) collect(child, textures);
    }

    private static void collect(CelestialVisualData visual, Set<ResourceLocation> textures) {
        visual.texture().ifPresent(textures::add);
        visual.emissiveTexture().ifPresent(textures::add);
        visual.normalTexture().ifPresent(textures::add);
        visual.specularTexture().ifPresent(textures::add);
        for (var layer : visual.layers()) textures.add(layer.texture());
        for (var ring : visual.geometry().rings()) textures.add(ring.texture());
    }
}
