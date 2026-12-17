package com.encdata.astronautics.content.blocks.astra_computer;

import com.encdata.astronautics.api.astra.AstraComputerApplicationContext;
import com.encdata.astronautics.api.astra.AstraComputerAsyncCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import com.encdata.astronautics.api.astra.AstraComputerStorageService;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

public final class AstraComputerShell {
    public static final int MAX_COMMAND_LENGTH = 512;

    public AstraComputerCommandResult execute(ServerLevel level, ServerPlayer player, BlockPos computerPosition,
                                              int computerId, AstraComputerStorageService storage,
                                              String workingDirectory, String commandLine) {
        return execute(level, player, computerPosition, computerId, storage, workingDirectory, commandLine,
                ignored -> {});
    }

    public AstraComputerCommandResult execute(ServerLevel level, ServerPlayer player, BlockPos computerPosition,
                                              int computerId, AstraComputerStorageService storage,
                                              String workingDirectory, String commandLine,
                                              Consumer<AstraComputerCommandResult> completion) {
        return execute(level, player, computerPosition, computerId, storage, workingDirectory, commandLine,
                true, completion);
    }

    public AstraComputerCommandResult execute(ServerLevel level, ServerPlayer player, BlockPos computerPosition,
                                              int computerId, AstraComputerStorageService storage,
                                              String workingDirectory, String commandLine, boolean allowAsync,
                                              Consumer<AstraComputerCommandResult> completion) {
        return execute(level, player, computerPosition, computerId, storage, workingDirectory, commandLine,
                allowAsync, ignored -> {}, completion);
    }

    public AstraComputerCommandResult execute(ServerLevel level, ServerPlayer player, BlockPos computerPosition,
                                              int computerId, AstraComputerStorageService storage,
                                              String workingDirectory, String commandLine, boolean allowAsync,
                                              Consumer<String> streamOutput,
                                              Consumer<AstraComputerCommandResult> completion) {
        if (commandLine.length() > MAX_COMMAND_LENGTH) {
            return AstraComputerCommandResult.error(workingDirectory, "command is too long");
        }

        try {
            Objects.requireNonNull(completion, "completion");
            Objects.requireNonNull(streamOutput, "streamOutput");
            List<String> tokens = tokenize(commandLine);
            if (tokens.isEmpty()) return AstraComputerCommandResult.success(workingDirectory, List.of());
            String commandName = tokens.getFirst();
            boolean directScript = commandName.endsWith(".lua");
            List<String> arguments = directScript ? tokens : tokens.subList(1, tokens.size());
            if (directScript) commandName = "lua";
            String resolvedCommandName = commandName;
            List<AstronauticsAstraApi.RegisteredCommand> matches = AstronauticsAstraApi.commandsNamed(resolvedCommandName);
            List<AstronauticsAstraApi.RegisteredApplication> applications =
                    AstronauticsAstraApi.applicationsNamed(resolvedCommandName);
            if (matches.isEmpty() && applications.isEmpty()) {
                return AstraComputerCommandResult.error(workingDirectory, commandName + ": command not found");
            }
            if (matches.size() + applications.size() > 1) {
                return AstraComputerCommandResult.error(workingDirectory, commandName + ": ambiguous command");
            }
            if (!applications.isEmpty()) {
                AstronauticsAstraApi.RegisteredApplication application = applications.getFirst();
                AstraComputerApplicationContext context = new AstraComputerApplicationContext(level,
                        computerPosition, computerId, player, storage, arguments, workingDirectory);
                return AstraComputerCommandResult.launch(workingDirectory, application.id(),
                        application.application().open(context).state());
            }
            AstraComputerCommandContext context = new AstraComputerCommandContext(level, computerPosition,
                    computerId, player, storage, resolvedCommandName, arguments, workingDirectory);
            AstraComputerCommand command = matches.getFirst().command();
            if (command instanceof AstraComputerAsyncCommand asyncCommand) {
                if (!allowAsync) {
                    return AstraComputerCommandResult.error(workingDirectory,
                            "computer already has 2 running scripts");
                }
                AtomicBoolean completed = new AtomicBoolean();
                AtomicBoolean commandReturned = new AtomicBoolean();
                AtomicReference<AstraComputerCommandResult> earlyResult = new AtomicReference<>();
                asyncCommand.executeAsync(context, streamOutput, result -> {
                    if (!completed.compareAndSet(false, true)) return;
                    AstraComputerCommandResult validated =
                            validateResult(storage, workingDirectory, resolvedCommandName, result);
                    if (!commandReturned.get()) {
                        earlyResult.set(validated);
                        if (!commandReturned.get()) return;
                        validated = earlyResult.getAndSet(null);
                        if (validated == null) return;
                    }
                    AstraComputerCommandResult resultToDeliver = validated;
                    level.getServer().execute(() -> completion.accept(resultToDeliver));
                });
                commandReturned.set(true);
                AstraComputerCommandResult earlyCompletion = earlyResult.getAndSet(null);
                if (earlyCompletion != null) {
                    AstraComputerCommandResult result = earlyCompletion;
                    level.getServer().execute(() -> completion.accept(result));
                }
                return AstraComputerCommandResult.pending(workingDirectory, "");
            }
            return validateResult(storage, workingDirectory, resolvedCommandName, command.execute(context));
        } catch (IOException | IllegalArgumentException exception) {
            return AstraComputerCommandResult.error(workingDirectory, message(exception));
        }
    }

    private static AstraComputerCommandResult validateResult(AstraComputerStorageService storage,
                                                              String workingDirectory, String commandName,
                                                              AstraComputerCommandResult result) {
        try {
            String resultDirectory = storage.normalizePath(result.workingDirectory(), "/");
            if (!storage.isDirectory(resultDirectory, "/")) {
                return AstraComputerCommandResult.error(workingDirectory,
                        commandName + ": command returned an invalid working directory");
            }
            return new AstraComputerCommandResult(resultDirectory, result.output(), result.clearTerminal(),
                    result.applicationId(), result.applicationState());
        } catch (IOException | IllegalArgumentException exception) {
            return AstraComputerCommandResult.error(workingDirectory, message(exception));
        }
    }

    private static String message(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "command failed" : message;
    }

    private static List<String> tokenize(String command) {
        List<String> arguments = new ArrayList<>();
        StringBuilder token = new StringBuilder();
        char quote = 0;
        boolean escaping = false;
        boolean tokenStarted = false;
        for (int index = 0; index < command.length(); index++) {
            char character = command.charAt(index);
            if (escaping) {
                token.append(character);
                escaping = false;
                tokenStarted = true;
            } else if (character == '\\' && quote != '\'') {
                if (index + 1 < command.length()
                        && (Character.isWhitespace(command.charAt(index + 1))
                        || command.charAt(index + 1) == '\'' || command.charAt(index + 1) == '"'
                        || command.charAt(index + 1) == '\\')) {
                    escaping = true;
                } else {
                    token.append('/');
                }
                tokenStarted = true;
            } else if (quote != 0) {
                if (character == quote) quote = 0;
                else token.append(character);
                tokenStarted = true;
            } else if (character == '\'' || character == '"') {
                quote = character;
                tokenStarted = true;
            } else if (Character.isWhitespace(character)) {
                if (tokenStarted) {
                    arguments.add(token.toString());
                    token.setLength(0);
                    tokenStarted = false;
                }
            } else {
                token.append(character);
                tokenStarted = true;
            }
        }
        if (escaping || quote != 0) throw new IllegalArgumentException("unterminated quote or escape");
        if (tokenStarted) arguments.add(token.toString());
        return arguments;
    }
}
