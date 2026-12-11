package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;

import java.io.IOException;
import java.util.List;

public final class RemoveFileCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "rm <file or empty directory...>";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException {
        if (context.arguments().isEmpty()) {
            return AstraComputerCommandResult.error(context.workingDirectory(), "rm: expected a path");
        }
        for (String path : context.arguments()) context.storage().remove(path, context.workingDirectory());
        return AstraComputerCommandResult.success(context.workingDirectory(), List.of());
    }
}
