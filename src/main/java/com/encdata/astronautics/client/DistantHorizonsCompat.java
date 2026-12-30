package com.encdata.astronautics.client;

import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceFlightPhysics;
import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

public final class DistantHorizonsCompat {
    private DistantHorizonsCompat() {}

    public static boolean shouldDisableForCamera() {
        Minecraft minecraft = Minecraft.getInstance();
        Entity camera = minecraft.getCameraEntity();
        if (camera == null || minecraft.level == null) return false;

        Level level = camera.level();
        if (SpaceConstants.isSpace(level) || SpaceCatalog.usesCustomSkybox(level.dimension())) return true;
        return SpaceFlightPhysics.logicalAltitude(camera)
                >= AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks();
    }
}
