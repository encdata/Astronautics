package com.encdata.astronautics.content.blocks.astra_computer;

import com.encdata.astronautics.api.astra.AstraScriptModule;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import com.encdata.astronautics.content.blocks.astra_computer.script.OsScriptModule;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class AstraComputerBuiltinScriptModules {
    private static final DeferredRegister<AstraScriptModule> MODULES =
            AstronauticsAstraApi.createScriptModules("astronautics");

    static {
        MODULES.register("os", OsScriptModule::new);
        MODULES.register("input", InputScriptModule::new);
        MODULES.register("shipmodule", ShipModuleScriptModule::new);
    }

    private AstraComputerBuiltinScriptModules() {}

    public static void register(IEventBus modEventBus) {
        MODULES.register(modEventBus);
    }
}
