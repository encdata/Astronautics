package com.encdata.astronautics.content.blocks.astra_computer;

import com.encdata.astronautics.api.astra.AstraComputerApplication;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class AstraComputerBuiltinApplications {
    private static final DeferredRegister<AstraComputerApplication> APPLICATIONS =
            AstronauticsAstraApi.createApplications("astronautics");

    static {
        APPLICATIONS.register("nano", NanoApplication::new);
    }

    private AstraComputerBuiltinApplications() {}

    public static void register(IEventBus modEventBus) {
        APPLICATIONS.register(modEventBus);
    }
}
