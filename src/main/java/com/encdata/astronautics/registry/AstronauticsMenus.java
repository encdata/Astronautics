package com.encdata.astronautics.registry;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerMenu;
import com.encdata.astronautics.content.blocks.co2_scrubber.CarbonDioxideScrubberMenu;
import com.encdata.astronautics.content.blocks.oxygen_compressor.OxygenCompressorMenu;
import com.encdata.astronautics.content.misc.OxygenDistributorMenu;
import com.encdata.astronautics.content.blocks.ship_computation_module.ShipComputationModuleMenu;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

public final class AstronauticsMenus {
    public static final DeferredRegister<MenuType<?>> MENUS =
            DeferredRegister.create(Registries.MENU, Astronautics.MOD_ID);

    public static final Supplier<MenuType<OxygenDistributorMenu>> OXYGEN_DISTRIBUTOR = MENUS.register(
            "oxygen_distributor", () -> IMenuTypeExtension.create(OxygenDistributorMenu::new));
    public static final Supplier<MenuType<OxygenCompressorMenu>> OXYGEN_COMPRESSOR = MENUS.register(
            "oxygen_compressor", () -> IMenuTypeExtension.create(OxygenCompressorMenu::new));
    public static final Supplier<MenuType<CarbonDioxideScrubberMenu>> CO2_SCRUBBER = MENUS.register(
            "co2_scrubber", () -> IMenuTypeExtension.create(CarbonDioxideScrubberMenu::new));
    public static final Supplier<MenuType<ShipComputationModuleMenu>> SHIP_COMPUTATION_MODULE = MENUS.register(
            "ship_computation_module", () -> IMenuTypeExtension.create(ShipComputationModuleMenu::new));
    public static final Supplier<MenuType<AstraComputerMenu>> ASTRA_COMPUTER = MENUS.register(
            "astra_computer", () -> IMenuTypeExtension.create(AstraComputerMenu::new));

    private AstronauticsMenus() {}
}
