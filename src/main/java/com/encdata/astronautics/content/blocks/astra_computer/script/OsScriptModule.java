package com.encdata.astronautics.content.blocks.astra_computer.script;

import com.encdata.astronautics.api.astra.AstraScriptExecutionContext;
import com.encdata.astronautics.api.astra.AstraScriptModule;
import com.encdata.astronautics.api.astra.AstraScriptModuleBuilder;
import com.encdata.astronautics.api.astra.AstraScriptType;

import java.io.IOException;
import java.util.List;

public final class OsScriptModule implements AstraScriptModule {
    @Override
    public void register(AstraScriptModuleBuilder builder) {
        builder.registerFunction("ReadFile", "ReadFile(path: string) -> string", this::readFile, AstraScriptType.STRING);
        builder.registerFunction("Readfile", "Readfile(path: string) -> string", this::readFile, AstraScriptType.STRING);
        builder.registerFunction("WriteFile", "WriteFile(path: string, text: string) -> boolean", this::writeFile, AstraScriptType.BOOLEAN);
        builder.registerFunction("ListFiles", "ListFiles([path: string]) -> table<file>", this::listFiles,
                AstraScriptType.tableOf(AstraScriptType.named("file")));
        builder.registerFunction("OpenFile", "OpenFile(path: string) -> file", this::openFile,
                AstraScriptType.named("file"));
        builder.registerFunction("Exists", "Exists(path: string) -> boolean", this::exists, AstraScriptType.BOOLEAN);
        builder.registerFunction("IsDirectory", "IsDirectory(path: string) -> boolean", this::isDirectory,
                AstraScriptType.BOOLEAN);
        builder.registerFunction("MakeDirectory", "MakeDirectory(path: string, [parents: boolean]) -> boolean",
                this::makeDirectory, AstraScriptType.BOOLEAN);
        builder.registerFunction("Remove", "Remove(path: string) -> boolean", this::remove, AstraScriptType.BOOLEAN);
        builder.registerFunction("CurrentDirectory", "CurrentDirectory() -> string", this::currentDirectory,
                AstraScriptType.STRING);
        builder.registerFunction("ChangeDirectory", "ChangeDirectory(path: string) -> string",
                this::changeDirectory, AstraScriptType.STRING);
        builder.registerFunction("UsedBytes", "UsedBytes() -> number", this::usedBytes, AstraScriptType.NUMBER);
        builder.registerFunction("FileCount", "FileCount() -> number", this::fileCount, AstraScriptType.NUMBER);
        builder.registerFunction("WhoAmI", "WhoAmI() -> string", (context, arguments) -> "Root",
                AstraScriptType.STRING);
    }

    private Object readFile(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        String path = context.stringArgument(arguments, 0, "os:ReadFile expects a path");
        return context.computer().storage().readText(path, context.workingDirectory());
    }

    private Object writeFile(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        String path = context.stringArgument(arguments, 0, "os:WriteFile expects a path and text");
        String contents = context.stringArgument(arguments, 1, "os:WriteFile expects a path and text");
        context.computer().storage().writeText(path, context.workingDirectory(), contents, false);
        return true;
    }

    private Object listFiles(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        String path = arguments.isEmpty() ? "."
                : context.stringArgument(arguments, 0, "os:ListFiles path must be a string");
        String directoryPath = context.computer().storage().normalizePath(path, context.workingDirectory());
        return AstraComputerFile.listFiles(context, directoryPath);
    }

    private Object openFile(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        String path = context.stringArgument(arguments, 0, "os:OpenFile expects a path");
        return AstraComputerFile.open(context, path);
    }

    private Object exists(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        String path = context.stringArgument(arguments, 0, "os:Exists expects a path");
        return context.computer().storage().exists(path, context.workingDirectory());
    }

    private Object isDirectory(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        String path = context.stringArgument(arguments, 0, "os:IsDirectory expects a path");
        return context.computer().storage().isDirectory(path, context.workingDirectory());
    }

    private Object makeDirectory(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        String path = context.stringArgument(arguments, 0, "os:MakeDirectory expects a path");
        boolean parents = context.booleanArgument(arguments, 1, false);
        context.computer().storage().makeDirectory(path, context.workingDirectory(), parents);
        return true;
    }

    private Object remove(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        String path = context.stringArgument(arguments, 0, "os:Remove expects a path");
        context.computer().storage().remove(path, context.workingDirectory());
        return true;
    }

    private Object currentDirectory(AstraScriptExecutionContext context, List<Object> arguments) {
        return context.workingDirectory();
    }

    private Object changeDirectory(AstraScriptExecutionContext context, List<Object> arguments)
            throws IOException {
        return context.changeDirectory(context.stringArgument(arguments, 0, "os:ChangeDirectory expects a path"));
    }

    private Object usedBytes(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        return (double) context.computer().storage().usedBytes();
    }

    private Object fileCount(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
        return (double) context.computer().storage().usage().fileCount();
    }
}
