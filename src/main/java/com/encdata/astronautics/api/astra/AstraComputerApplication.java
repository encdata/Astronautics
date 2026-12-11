package com.encdata.astronautics.api.astra;

import net.minecraft.nbt.CompoundTag;

import java.io.IOException;

public interface AstraComputerApplication {
    String usage();

    AstraComputerApplicationResult open(AstraComputerApplicationContext context) throws IOException;

    default AstraComputerApplicationResult handleInput(AstraComputerApplicationContext context,
                                                        CompoundTag state, String action,
                                                        CompoundTag input) throws IOException {
        if (action.equals("close")) return AstraComputerApplicationResult.close(state);
        return AstraComputerApplicationResult.update(state);
    }
}
