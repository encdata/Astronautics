package com.encdata.astronautics.api.astra;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;

public record AstraComputerCommandResult(String workingDirectory, List<String> output, boolean clearTerminal,
                                         ResourceLocation applicationId, CompoundTag applicationState,
                                         boolean pending) {
    public static final int MAX_OUTPUT_LINES = 80;
    public static final int MAX_OUTPUT_LINE_LENGTH = 512;

    public AstraComputerCommandResult(String workingDirectory, List<String> output, boolean clearTerminal) {
        this(workingDirectory, output, clearTerminal, null, new CompoundTag(), false);
    }

    public AstraComputerCommandResult(String workingDirectory, List<String> output, boolean clearTerminal,
                                      ResourceLocation applicationId, CompoundTag applicationState) {
        this(workingDirectory, output, clearTerminal, applicationId, applicationState, false);
    }

    public AstraComputerCommandResult {
        applicationState = applicationState.copy();
        List<String> boundedOutput = new ArrayList<>();
        int lineCount = Math.min(output.size(), MAX_OUTPUT_LINES);
        for (int index = 0; index < lineCount; index++) {
            String line = output.get(index);
            boundedOutput.add(line.length() <= MAX_OUTPUT_LINE_LENGTH
                    ? line : line.substring(0, MAX_OUTPUT_LINE_LENGTH));
        }
        if (output.size() > MAX_OUTPUT_LINES) {
            boundedOutput.set(MAX_OUTPUT_LINES - 1, "... output truncated");
        }
        output = List.copyOf(boundedOutput);
    }

    public static AstraComputerCommandResult success(String workingDirectory, List<String> output) {
        return new AstraComputerCommandResult(workingDirectory, output, false);
    }

    public static AstraComputerCommandResult success(String workingDirectory, String... output) {
        return success(workingDirectory, List.of(output));
    }

    public static AstraComputerCommandResult error(String workingDirectory, String message) {
        return success(workingDirectory, List.of(message));
    }

    public static AstraComputerCommandResult clear(String workingDirectory) {
        return new AstraComputerCommandResult(workingDirectory, List.of(), true);
    }

    public static AstraComputerCommandResult launch(String workingDirectory, ResourceLocation applicationId,
                                                    CompoundTag state) {
        return new AstraComputerCommandResult(workingDirectory, List.of(), false, applicationId, state);
    }

    public static AstraComputerCommandResult pending(String workingDirectory, String message) {
        return new AstraComputerCommandResult(workingDirectory, List.of(message), false, null,
                new CompoundTag(), true);
    }
}
