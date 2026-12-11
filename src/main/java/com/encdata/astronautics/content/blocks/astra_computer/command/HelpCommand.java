package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;

import java.util.List;
import java.util.ArrayList;
import java.util.stream.Collectors;

final class HelpCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "help";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) {
        List<AstronauticsAstraApi.RegisteredCommand> commands = AstronauticsAstraApi.commands();
        List<String> output = commands.stream().map(registered -> {
            List<String> aliases = registered.command().aliases();
            return aliases.isEmpty() ? registered.command().usage()
                    : registered.command().usage() + " aliases " + String.join(" ", aliases);
        }).collect(Collectors.toCollection(ArrayList::new));
        AstronauticsAstraApi.applications().stream()
                .map(application -> application.application().usage())
                .forEach(output::add);
        return AstraComputerCommandResult.success(context.workingDirectory(), output);
    }
}
