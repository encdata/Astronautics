package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;

import java.util.List;

public final class ClearTerminalCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "clear";
    }

    @Override
    public List<String> aliases() {
        return List.of("clr");
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) {
        if (!context.arguments().isEmpty()) {
            return AstraComputerCommandResult.error(context.workingDirectory(), "unexpected arguments");
        }
        return AstraComputerCommandResult.clear(context.workingDirectory());
    }
}
