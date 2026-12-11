package com.encdata.astronautics.api.astra;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

public record AstraComputerCommandContext(ServerLevel level, BlockPos computerPosition, int computerId,
                                          ServerPlayer player, AstraComputerStorageService storage,
                                          String commandName, List<String> arguments,
                                          String workingDirectory) {
    public AstraComputerCommandContext {
        computerPosition = computerPosition.immutable();
        arguments = List.copyOf(arguments);
    }
}
