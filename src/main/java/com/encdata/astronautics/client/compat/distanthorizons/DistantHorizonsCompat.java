package com.encdata.astronautics.client.compat.distanthorizons;

import com.encdata.astronautics.config.AstronauticsServerConfig;
import com.encdata.astronautics.space.SpaceCatalog;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceFlightPhysics;
import com.encdata.astronautics.Astronautics;

import net.minecraft.client.Minecraft;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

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

    public static void init()
    {
        // ref : https://gitlab.com/distant-horizons-team/distant-horizons-api-example/
        //========================//
		// Check if DH is present // 
		//========================//
		
		try
		{
			// alternatively you could check if DH is loaded via your mod loader's API
			Class<?> dhApiClass = Class.forName("com.seibel.distanthorizons.api.DhApi");

			Astronautics.LOGGER.info("Found Distant Horizons");

            // The DhApi and its immediate methods are always available to use...
			Class<?> alwaysAvailable = DhApi.class;
			// ...however anything in DhApi.Delayed needs DH to fully load before it can be used.
			// in order to access anything in the Delayed subclass register a DhApiAfterDhInitEvent
			Class<?> requiresDhToFullyLoad = DhApi.Delayed.class;

            Astronautics.LOGGER.info("Registering Distant Horizons API events...");
            DhApiEventRegister.on(DhApiBeforeRenderEvent.class, new BeforeDhRenderEventHandler());
		}
		catch (ClassNotFoundException e)
		{
		}
    }
}