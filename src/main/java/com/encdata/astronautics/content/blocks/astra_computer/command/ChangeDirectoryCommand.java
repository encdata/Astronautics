package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;

import java.io.IOException;
import java.util.List;

public final class ChangeDirectoryCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "cd [path]";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException {
        List<String> arguments = context.arguments();
        if (arguments.size() > 1) {
            return AstraComputerCommandResult.error(context.workingDirectory(), "cd: expected at most one path");
        }
        String requested = arguments.isEmpty() ? context.storage().homeDirectory() : arguments.getFirst();
        String directory = context.storage().normalizePath(requested, context.workingDirectory());
        if (!context.storage().isDirectory(directory, "/")) {
            return AstraComputerCommandResult.error(context.workingDirectory(), "cd: not a directory: " + requested);
        }
        return AstraComputerCommandResult.success(directory, List.of());
    }
}
