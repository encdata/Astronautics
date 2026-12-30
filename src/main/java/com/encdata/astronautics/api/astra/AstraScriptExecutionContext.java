package com.encdata.astronautics.api.astra;

import java.io.IOException;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class AstraScriptExecutionContext {
    private final AstraComputerCommandContext computer;
    private final Supplier<String> workingDirectory;
    private final DirectoryChanger directoryChanger;

    public AstraScriptExecutionContext(AstraComputerCommandContext computer, Supplier<String> workingDirectory,
                                       DirectoryChanger directoryChanger) {
        this.computer = Objects.requireNonNull(computer, "computer");
        this.workingDirectory = Objects.requireNonNull(workingDirectory, "workingDirectory");
        this.directoryChanger = Objects.requireNonNull(directoryChanger, "directoryChanger");
    }

    public AstraComputerCommandContext computer() {
        return computer;
    }

    public String workingDirectory() {
        return workingDirectory.get();
    }

    public String changeDirectory(String path) throws IOException {
        return directoryChanger.change(path);
    }

    public Object argument(List<Object> arguments, int index, String usage) {
        if (index < 0 || index >= arguments.size()) throw new IllegalArgumentException(usage);
        return arguments.get(index);
    }

    public String stringArgument(List<Object> arguments, int index, String usage) {
        Object value = argument(arguments, index, usage);
        if (value instanceof String string) return string;
        throw new IllegalArgumentException("expected a string");
    }

    public double numberArgument(List<Object> arguments, int index, String usage) {
        Object value = argument(arguments, index, usage);
        if (value instanceof Number number) return number.doubleValue();
        throw new IllegalArgumentException("expected a number");
    }

    public AstraScriptTable tableArgument(List<Object> arguments, int index, String usage) {
        Object value = argument(arguments, index, usage);
        if (value instanceof AstraScriptTable table) return table;
        throw new IllegalArgumentException("expected a table");
    }

    public AstraScriptBaseTable baseTableArgument(List<Object> arguments, int index, String usage) {
        Object value = argument(arguments, index, usage);
        if (value instanceof AstraScriptBaseTable table) return table;
        throw new IllegalArgumentException("expected a table");
    }

    public boolean booleanArgument(List<Object> arguments, int index, boolean defaultValue) {
        if (index < 0 || index >= arguments.size()) return defaultValue;
        Object value = arguments.get(index);
        if (value instanceof Boolean bool) return bool;
        throw new IllegalArgumentException("expected a boolean");
    }

    @FunctionalInterface
    public interface DirectoryChanger {
        String change(String path) throws IOException;
    }
}
