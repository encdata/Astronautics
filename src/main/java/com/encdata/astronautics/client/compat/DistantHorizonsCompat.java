package com.encdata.astronautics.client.compat;

import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceFlightPhysics;
import com.encdata.astronautics.Astronautics;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

import com.seibel.distanthorizons.api.DhApi;
import com.seibel.distanthorizons.api.interfaces.config.client.IDhApiGraphicsConfig;
import com.seibel.distanthorizons.api.methods.events.abstractEvents.DhApiBeforeRenderEvent;
import com.seibel.distanthorizons.api.methods.events.DhApiEventRegister;

public final class DistantHorizonsCompat {
    private DistantHorizonsCompat() {}

    public static boolean shouldDisableForLevel(Level level) {
        return SpaceConstants.isSpace(level) || SpaceCatalog.usesCustomSkybox(level.dimension());
    }

    public static boolean shouldDisableForCamera(Entity camera) {
        return SpaceFlightPhysics.logicalAltitude(camera) >= AstronauticsServerConfig.INSTANCE.celestialVisibilityStartBlocks();
    }

    public static boolean shouldDisable(Entity camera) {
        return shouldDisableForLevel(camera.level()) || shouldDisableForCamera(camera);
    }

    public static void disableDH()
    {
        IDhApiGraphicsConfig graphicsConfig = DhApi.Delayed.configs.graphics();
        Entity camera = Minecraft.getInstance().getCameraEntity();
        if (shouldDisable(camera))
        {
            graphicsConfig.renderingEnabled().setValue(false, Astronautics.MOD_ID);
            graphicsConfig.genericRendering().cloudRenderingEnabled().setValue(false, Astronautics.MOD_ID);
        }
        else
        {
            graphicsConfig.renderingEnabled().clearValue();
            graphicsConfig.genericRendering().cloudRenderingEnabled().clearValue();
        }
    }

    @SubscribeEvent
    public static void onClientTick(ClientTickEvent.Post event) {
        if (Minecraft.getInstance().level == null) {
            return;
        }

        disableDH();
    }
}