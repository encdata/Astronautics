package com.encdata.astronautics.events.client;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.api.client.AstronauticsClientApi;
import com.encdata.astronautics.client.CelestialBlackHoleRenderer;
import com.encdata.astronautics.client.SpaceSuitArmorModel;
import com.encdata.astronautics.client.CelestialRenderEvents;
import com.encdata.astronautics.client.compat.PlayerTiltCompat;
import com.encdata.astronautics.client.particles.ExhaustPlumeParticle;
import com.encdata.astronautics.client.particles.LeakCloudParticle;
import com.encdata.astronautics.client.particles.ThrusterFlameParticle;
import com.encdata.astronautics.client.particles.ThrusterSmokeParticle;
import com.encdata.astronautics.client.ponder.AstronauticsPonderPlugin;
import com.encdata.astronautics.client.screens.OxygenDistributorScreen;
import com.encdata.astronautics.client.screens.AstraComputerScreen;
import com.encdata.astronautics.client.screens.NanoApplicationClient;
import com.encdata.astronautics.api.astra.client.AstraComputerApplicationClientRegistry;
import com.encdata.astronautics.content.blocks.center_of_mass_core.client.CenterOfMassCoreRenderer;
import com.encdata.astronautics.content.blocks.co2_scrubber.client.CarbonDioxideScrubberScreen;
import com.encdata.astronautics.content.blocks.oxygen_compressor.client.OxygenCompressorScreen;
import com.encdata.astronautics.client.screens.ShipComputationModuleScreen;
import com.encdata.astronautics.registry.AstronauticsBlockEntities;
import com.encdata.astronautics.registry.AstronauticsBlocks;
import com.encdata.astronautics.registry.AstronauticsMenus;
import com.encdata.astronautics.registry.client.AstronauticsParticles;
import net.createmod.ponder.foundation.PonderIndex;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterMenuScreensEvent;
import net.neoforged.neoforge.client.event.RegisterParticleProvidersEvent;

@EventBusSubscriber(modid = Astronautics.MOD_ID, value = Dist.CLIENT, bus = EventBusSubscriber.Bus.MOD)
public final class AstronauticsClientModEvents {
    private AstronauticsClientModEvents() {}

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        CelestialRenderEvents.registerVeilHooks();
        com.encdata.astronautics.api.client.AstronauticsClientApi.registerCelestialBodyRenderer(
                com.encdata.astronautics.space.CometManager.TYPE_ID,
                new com.encdata.astronautics.client.AsteroidClient.CometRenderer());
        PlayerTiltCompat.registerIfPresent();
        event.enqueueWork(() -> {
            AstronauticsClientApi.registerStellarObjectRenderer(
                    ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "black_hole"),
                    CelestialBlackHoleRenderer.INSTANCE);
            ItemBlockRenderTypes.setRenderLayer(AstronauticsBlocks.NAVIGATION_TABLE.get(), RenderType.cutout());
            ItemBlockRenderTypes.setRenderLayer(AstronauticsBlocks.THRUSTER.get(), RenderType.cutout());
            ItemBlockRenderTypes.setRenderLayer(AstronauticsBlocks.STABILIZING_THRUSTER.get(), RenderType.cutout());
            ItemBlockRenderTypes.setRenderLayer(AstronauticsBlocks.OXYGEN_DISTRIBUTOR.get(), RenderType.cutout());
            ItemBlockRenderTypes.setRenderLayer(AstronauticsBlocks.OXYGEN_COMPRESSOR.get(), RenderType.cutout());
            ItemBlockRenderTypes.setRenderLayer(AstronauticsBlocks.CO2_SCRUBBER.get(), RenderType.cutout());
            PonderIndex.addPlugin(new AstronauticsPonderPlugin());
        });
    }

    @SubscribeEvent
    public static void registerBlockEntityRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(AstronauticsBlockEntities.CENTER_OF_MASS_CORE.get(),
                CenterOfMassCoreRenderer::new);
    }

    @SubscribeEvent
    public static void registerModelLayers(EntityRenderersEvent.RegisterLayerDefinitions event) {
        event.registerLayerDefinition(SpaceSuitArmorModel.LAYER, SpaceSuitArmorModel::createLayer);
    }

    @SubscribeEvent
    public static void registerScreens(RegisterMenuScreensEvent event) {
        AstraComputerApplicationClientRegistry.register(
                ResourceLocation.fromNamespaceAndPath(Astronautics.MOD_ID, "nano"), NanoApplicationClient::new);
        event.register(AstronauticsMenus.OXYGEN_DISTRIBUTOR.get(), OxygenDistributorScreen::new);
        event.register(AstronauticsMenus.OXYGEN_COMPRESSOR.get(), OxygenCompressorScreen::new);
        event.register(AstronauticsMenus.CO2_SCRUBBER.get(), CarbonDioxideScrubberScreen::new);
        event.register(AstronauticsMenus.SHIP_COMPUTATION_MODULE.get(), ShipComputationModuleScreen::new);
        event.register(AstronauticsMenus.ASTRA_COMPUTER.get(), AstraComputerScreen::new);
    }

    @SubscribeEvent
    public static void registerParticleProviders(RegisterParticleProvidersEvent event) {
        event.registerSpriteSet(AstronauticsParticles.THRUSTER_SMOKE.get(), ThrusterSmokeParticle.Provider::new);
        event.registerSpriteSet(AstronauticsParticles.THRUSTER_FLAME.get(), ThrusterFlameParticle.Provider::new);
        event.registerSpriteSet(AstronauticsParticles.LEAK_CLOUD.get(), LeakCloudParticle.Provider::new);
        event.registerSpriteSet(AstronauticsParticles.EXHAUST_PLUME.get(), ExhaustPlumeParticle.Provider::new);
        event.registerSpriteSet(AstronauticsParticles.EXHAUST_CLOUD.get(),
                com.encdata.astronautics.client.particles.ExhaustCloudParticle.Provider::new);
    }
}
