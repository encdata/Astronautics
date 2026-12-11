package com.encdata.astronautics.registry;

import com.encdata.astronautics.Astronautics;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.codec.ByteBufCodecs;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

public final class AstronauticsDataComponents {
    public static final DeferredRegister.DataComponents DATA_COMPONENTS =
            DeferredRegister.createDataComponents(Registries.DATA_COMPONENT_TYPE, Astronautics.MOD_ID);

    public static final Supplier<DataComponentType<Integer>> ASTRA_COMPUTER_ID = DATA_COMPONENTS.registerComponentType(
            "astra_computer_id", builder -> builder
                    .persistent(com.mojang.serialization.Codec.INT)
                    .networkSynchronized(ByteBufCodecs.VAR_INT));

    private AstronauticsDataComponents() {}
}
