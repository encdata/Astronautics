package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class MakeDirectoryCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "mkdir [-p] <directory...>";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException {
        List<String> paths = new ArrayList<>(context.arguments());
        boolean parents = paths.remove("-p");
        if (paths.isEmpty()) {
            return AstraComputerCommandResult.error(context.workingDirectory(), "mkdir: expected a directory path");
        }
        for (String path : paths) context.storage().makeDirectory(path, context.workingDirectory(), parents);
        return AstraComputerCommandResult.success(context.workingDirectory(), List.of());
    }
}
