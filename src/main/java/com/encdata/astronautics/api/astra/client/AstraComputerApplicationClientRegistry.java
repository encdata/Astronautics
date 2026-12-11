package com.encdata.astronautics.api.astra.client;

import com.encdata.astronautics.client.screens.AstraComputerScreen;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;

public final class AstraComputerApplicationClientRegistry {
    private static final Map<ResourceLocation, AstraComputerApplicationClientFactory> FACTORIES = new HashMap<>();

    private AstraComputerApplicationClientRegistry() {}

    public static void register(ResourceLocation id, AstraComputerApplicationClientFactory factory) {
        if (FACTORIES.putIfAbsent(id, factory) != null) {
            throw new IllegalStateException("duplicate A.S.T.R.A. application client " + id);
        }
    }

    public static AstraComputerApplicationClient create(ResourceLocation id, AstraComputerScreen screen,
                                                        CompoundTag state) {
        AstraComputerApplicationClientFactory factory = FACTORIES.get(id);
        return factory == null ? null : factory.create(screen, state.copy());
    }
}
