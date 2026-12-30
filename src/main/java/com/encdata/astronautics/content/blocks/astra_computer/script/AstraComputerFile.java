package com.encdata.astronautics.content.blocks.astra_computer.script;

import com.encdata.astronautics.api.astra.AstraComputerStorageService;
import com.encdata.astronautics.api.astra.AstraScriptBase;
import com.encdata.astronautics.api.astra.AstraScriptExecutionContext;
import com.encdata.astronautics.api.astra.AstraScriptTable;
import com.encdata.astronautics.api.astra.AstraScriptType;

import java.io.IOException;
import java.util.List;

final class AstraComputerFile extends AstraScriptBase {
    private final AstraScriptExecutionContext context;
    private final String path;
    private final String name;
    private final boolean directory;

    AstraComputerFile(AstraScriptExecutionContext context, String path, String name, boolean directory) {
        this.context = context;
        this.path = path;
        this.name = name;
        this.directory = directory;
        registerMember("name", name, false);
        registerMember("path", path, false);
        registerMember("isDirectory", directory, false);
        registerProperty("size", this::size);
        registerFunction("read", List.of(), List.of(AstraScriptType.STRING), this::read);
        registerFunction("write", List.of(AstraScriptType.STRING), List.of(AstraScriptType.BOOLEAN), this::write);
        registerFunction("append", List.of(AstraScriptType.STRING), List.of(AstraScriptType.BOOLEAN), this::append);
        registerFunction("delete", List.of(), List.of(AstraScriptType.BOOLEAN), this::delete);
        registerFunction("exists", List.of(), List.of(AstraScriptType.BOOLEAN), this::exists);
        registerFunction("list", List.of(),
                List.of(AstraScriptType.tableOf(AstraScriptType.named("file"))), this::list);
    }

    @Override
    public String typeName() {
        return "file";
    }

    private Object read(AstraScriptExecutionContext scriptContext, List<Object> arguments) throws IOException {
        return context.computer().storage().readText(path, "/");
    }

    private Object write(AstraScriptExecutionContext scriptContext, List<Object> arguments) throws IOException {
        String contents = scriptContext.stringArgument(arguments, 0, "file:write expects text");
        context.computer().storage().writeText(path, "/", contents, false);
        return true;
    }

    private Object append(AstraScriptExecutionContext scriptContext, List<Object> arguments) throws IOException {
        String contents = scriptContext.stringArgument(arguments, 0, "file:append expects text");
        context.computer().storage().writeText(path, "/", contents, true);
        return true;
    }

    private Object delete(AstraScriptExecutionContext scriptContext, List<Object> arguments) throws IOException {
        context.computer().storage().remove(path, "/");
        return true;
    }

    private Object exists(AstraScriptExecutionContext scriptContext, List<Object> arguments) throws IOException {
        return context.computer().storage().exists(path, "/");
    }

    private Object list(AstraScriptExecutionContext scriptContext, List<Object> arguments) throws IOException {
        return listFiles(context, path);
    }

    private double size() {
        try {
            return context.computer().storage().size(path, "/");
        } catch (IOException exception) {
            throw new IllegalArgumentException(exception.getMessage());
        }
    }

    static AstraScriptTable listFiles(AstraScriptExecutionContext context, String directoryPath) throws IOException {
        AstraComputerStorageService storage = context.computer().storage();
        AstraScriptTable files = new AstraScriptTable();
        int index = 1;
        for (AstraComputerStorageService.Entry entry : storage.list(directoryPath, "/")) {
            String path = directoryPath.equals("/")
                    ? "/" + entry.name() : directoryPath + "/" + entry.name();
            files.put((double) index++, new AstraComputerFile(context, path, entry.name(), entry.directory()));
        }
        return files;
    }

    static AstraComputerFile open(AstraScriptExecutionContext context, String path) throws IOException {
        AstraComputerStorageService storage = context.computer().storage();
        String normalized = storage.normalizePath(path, context.workingDirectory());
        String name = normalized.equals("/") ? "/" : normalized.substring(normalized.lastIndexOf('/') + 1);
        boolean directory = storage.exists(normalized, "/") && storage.isDirectory(normalized, "/");
        return new AstraComputerFile(context, normalized, name, directory);
    }

    @Override
    public String toString() {
        return path;
    }

    @Override
    public String stringValue() {
        return path;
    }
}
