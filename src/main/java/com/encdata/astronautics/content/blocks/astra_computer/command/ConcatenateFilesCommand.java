package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

public final class ConcatenateFilesCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "cat <file...>";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException {
        if (context.arguments().isEmpty()) {
            return AstraComputerCommandResult.error(context.workingDirectory(), "cat: expected a file path");
        }
        List<String> output = new ArrayList<>();
        for (String path : context.arguments()) {
            String text = context.storage().readText(path, context.workingDirectory());
            output.addAll(List.of(text.split("\\R", -1)));
            if (output.size() > AstraComputerCommandResult.MAX_OUTPUT_LINES) {
                output.subList(AstraComputerCommandResult.MAX_OUTPUT_LINES - 1, output.size()).clear();
                output.add("... output truncated");
                break;
            }
        }
        return AstraComputerCommandResult.success(context.workingDirectory(), output);
    }
}
