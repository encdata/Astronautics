package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;
import com.encdata.astronautics.api.astra.AstraComputerStorageService;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

public final class ListDirectoryCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "ls [-a|-A] [path...]";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException {
        boolean showHidden = false;
        boolean showDotEntries = false;
        List<String> paths = new ArrayList<>();
        for (String argument : context.arguments()) {
            if (argument.startsWith("-") && argument.length() > 1) {
                for (int index = 1; index < argument.length(); index++) {
                    char flag = argument.charAt(index);
                    if (flag == 'a') {
                        showHidden = true;
                        showDotEntries = true;
                    } else if (flag == 'A') {
                        showHidden = true;
                        showDotEntries = false;
                    } else {
                        return AstraComputerCommandResult.error(context.workingDirectory(),
                                "ls: unsupported option: -" + flag);
                    }
                }
            } else {
                paths.add(argument);
            }
        }
        if (paths.isEmpty()) paths.add(".");

        List<String> output = new ArrayList<>();
        for (String pathText : paths) {
            String path = context.storage().normalizePath(pathText, context.workingDirectory());
            if (context.storage().isDirectory(path, "/")) {
                if (paths.size() > 1) output.add(pathText + ":");
                List<String> names = new ArrayList<>();
                if (showDotEntries) {
                    names.add(".");
                    names.add("..");
                }
                for (AstraComputerStorageService.Entry entry : context.storage().list(path, "/")) {
                    if (showHidden || !entry.hidden()) names.add(entry.name());
                }
                names.sort(Comparator.comparing(name -> name.toLowerCase(Locale.ROOT)));
                output.addAll(names);
            } else if (context.storage().exists(path, "/")) {
                output.add(pathText);
            } else {
                return AstraComputerCommandResult.error(context.workingDirectory(),
                        "ls: no such file or directory: " + pathText);
            }
        }
        return AstraComputerCommandResult.success(context.workingDirectory(), output);
    }
}
