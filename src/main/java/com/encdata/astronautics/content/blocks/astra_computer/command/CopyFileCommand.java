package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;

import java.io.IOException;
import java.util.List;

public final class CopyFileCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "cp <source> <destination>";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException {
        if (context.arguments().size() != 2) {
            return AstraComputerCommandResult.error(context.workingDirectory(),
                    "cp: expected a source and destination");
        }
        context.storage().copyFile(context.arguments().getFirst(), context.arguments().get(1),
                context.workingDirectory());
        return AstraComputerCommandResult.success(context.workingDirectory(), List.of());
    }
}
