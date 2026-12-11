package com.encdata.astronautics.api.astra;

import net.minecraft.nbt.CompoundTag;

public record AstraComputerApplicationResult(CompoundTag state, CompoundTag clientUpdate,
                                            boolean close, boolean snapshot) {
    public AstraComputerApplicationResult {
        state = state.copy();
        clientUpdate = clientUpdate.copy();
    }

    public static AstraComputerApplicationResult open(CompoundTag state) {
        return new AstraComputerApplicationResult(state, state, false, true);
    }

    public static AstraComputerApplicationResult update(CompoundTag state) {
        return new AstraComputerApplicationResult(state, state, false, true);
    }

    public static AstraComputerApplicationResult update(CompoundTag state, CompoundTag clientUpdate) {
        return new AstraComputerApplicationResult(state, clientUpdate, false, false);
    }

    public static AstraComputerApplicationResult close(CompoundTag state) {
        return new AstraComputerApplicationResult(state, new CompoundTag(), true, false);
    }
}
