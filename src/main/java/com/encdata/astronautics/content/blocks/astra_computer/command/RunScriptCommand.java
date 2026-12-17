package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerAsyncCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;
import com.encdata.astronautics.content.blocks.astra_computer.script.AstraScriptEngine;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

public final class RunScriptCommand implements AstraComputerAsyncCommand {
    @Override
    public String usage() {
        return "lua <file.lua> [arguments]";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException {
        ScriptSource script = readScript(context);
        return AstraScriptEngine.execute(context, script.source(), script.arguments());
    }

    @Override
    public void executeAsync(AstraComputerCommandContext context,
                             Consumer<AstraComputerCommandResult> completion) throws IOException {
        executeAsync(context, ignored -> {}, completion);
    }

    @Override
    public void executeAsync(AstraComputerCommandContext context, Consumer<String> output,
                             Consumer<AstraComputerCommandResult> completion) throws IOException {
        ScriptSource script = readScript(context);
        AstraScriptEngine.executeAsync(context, script.source(), script.arguments(), output, completion);
    }

    private ScriptSource readScript(AstraComputerCommandContext context) throws IOException {
        if (context.arguments().isEmpty()) {
            throw new IOException("lua expects a script path");
        }
        String scriptPath = context.storage().normalizePath(context.arguments().getFirst(),
                context.workingDirectory());
        if (!scriptPath.endsWith(".lua")) {
            throw new IOException("script files must end with .lua");
        }
        if (!context.storage().isRegularFile(scriptPath, "/")) {
            throw new IOException("not a script file " + scriptPath);
        }
        String source = context.storage().readText(scriptPath, "/");
        List<String> arguments = context.arguments().subList(1, context.arguments().size());
        return new ScriptSource(source, arguments);
    }

    private record ScriptSource(String source, List<String> arguments) {
    }
}
