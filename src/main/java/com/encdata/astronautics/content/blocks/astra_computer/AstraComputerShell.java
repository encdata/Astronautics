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

    public List<String> complete(AstraComputerStorageService storage, String workingDirectory,
                                 String commandLine, int cursor) {
        if (cursor != commandLine.length() || cursor > MAX_COMMAND_LENGTH) return List.of();
        int tokenStart = 0;
        char quote = 0;
        for (int index = 0; index < cursor; index++) {
            char character = commandLine.charAt(index);
            if (quote != 0) {
                if (character == quote) quote = 0;
            } else if (character == '\'' || character == '"') {
                if (index == tokenStart) tokenStart = index + 1;
                quote = character;
            } else if (Character.isWhitespace(character)) {
                tokenStart = index + 1;
            }
        }

        String prefix = commandLine.substring(tokenStart, cursor);
        String beforeToken = commandLine.substring(0, tokenStart);
        boolean closeQuote = quote != 0;
        List<String> previousTokens;
        try {
            String tokenBoundary = closeQuote ? beforeToken.substring(0, beforeToken.length() - 1) : beforeToken;
            previousTokens = tokenize(tokenBoundary);
        } catch (IllegalArgumentException exception) {
            return List.of();
        }
        String insertionPrefix = beforeToken;
        if (previousTokens.isEmpty()) {
            List<String> names = new ArrayList<>();
            for (AstronauticsAstraApi.RegisteredCommand registered : AstronauticsAstraApi.commands()) {
                addCommandName(names, registered.id().getPath(), prefix);
                for (String alias : registered.command().aliases()) addCommandName(names, alias, prefix);
            }
            for (AstronauticsAstraApi.RegisteredApplication registered : AstronauticsAstraApi.applications()) {
                addCommandName(names, registered.id().getPath(), prefix);
            }
            return names.stream().distinct().sorted().limit(64).toList();
        }

        String commandName = previousTokens.getFirst();
        List<AstronauticsAstraApi.RegisteredCommand> commands = AstronauticsAstraApi.commandsNamed(commandName);
        List<AstronauticsAstraApi.RegisteredApplication> applications =
                AstronauticsAstraApi.applicationsNamed(commandName);
        if (commands.size() + applications.size() != 1) return List.of();
        String usage = commands.isEmpty()
                ? applications.getFirst().application().usage()
                : commands.getFirst().command().usage();
        int argumentIndex = previousTokens.size() - 1;
        List<String> optionCandidates = optionCandidates(usage, prefix, insertionPrefix);
        if (prefix.startsWith("-")) return optionCandidates;
        String usageArgument = usageArgument(usage, argumentIndex);
        if (usageArgument == null) return optionCandidates;
        String normalized = usageArgument.toLowerCase(java.util.Locale.ROOT);
        if (!normalized.contains("file") && !normalized.contains("path")
                && !normalized.contains("directory") && !normalized.contains("source")
                && !normalized.contains("destination")) return optionCandidates;

        boolean directoriesOnly = normalized.contains("directory") && !normalized.contains("file");
        String requiredSuffix = normalized.contains(".lua") ? ".lua" : null;
        try {
            List<String> paths = storage.completePath(prefix, workingDirectory, directoriesOnly, requiredSuffix);
            List<String> completed = new ArrayList<>(optionCandidates);
            for (String path : paths) {
                String value = path;
                if (closeQuote) value += quote;
                else if (value.chars().anyMatch(Character::isWhitespace)) value = "\"" + value + "\"";
                completed.add(insertionPrefix + value + (path.endsWith("/") ? "" : " "));
            }
            return completed;
        } catch (IOException | IllegalArgumentException exception) {
            return List.of();
        }
    }

    private static void addCommandName(List<String> names, String name, String prefix) {
        if (name.startsWith(prefix)) names.add(name + " ");
    }

    private static List<String> optionCandidates(String usage, String prefix, String insertionPrefix) {
        List<String> options = new ArrayList<>();
        for (String argument : usage.split("\\s+")) {
            if (!argument.startsWith("[-") || !argument.endsWith("]")) continue;
            String choices = argument.substring(2, argument.length() - 1);
            for (String option : choices.split("\\|")) {
                if (option.startsWith(prefix)) options.add(insertionPrefix + option + " ");
            }
        }
        return options;
    }

    private static String usageArgument(String usage, int argumentIndex) {
        List<String> arguments = new ArrayList<>(List.of(usage.split("\\s+")));
        if (!arguments.isEmpty()) arguments.removeFirst();
        arguments.removeIf(argument -> argument.startsWith("[-"));
        if (arguments.isEmpty() || argumentIndex < 0) return null;
        return arguments.get(Math.min(argumentIndex, arguments.size() - 1));
    }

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

        String usage = null;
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
                usage = application.application().usage();
                AstraComputerApplicationContext context = new AstraComputerApplicationContext(level,
                        computerPosition, computerId, player, storage, arguments, workingDirectory);
                return AstraComputerCommandResult.launch(workingDirectory, application.id(),
                        application.application().open(context).state());
            }
            AstraComputerCommandContext context = new AstraComputerCommandContext(level, computerPosition,
                    computerId, player, storage, resolvedCommandName, arguments, workingDirectory);
            AstraComputerCommand command = matches.getFirst().command();
            usage = command.usage();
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
                    AstraComputerCommandResult validated = withUsage(
                            validateResult(storage, workingDirectory, resolvedCommandName, result), command.usage());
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
            return withUsage(validateResult(storage, workingDirectory, resolvedCommandName,
                    command.execute(context)), usage);
        } catch (IOException | IllegalArgumentException exception) {
            return errorWithUsage(workingDirectory, message(exception), usage);
        }
    }

    private static AstraComputerCommandResult withUsage(AstraComputerCommandResult result, String usage) {
        if (usage == null || result.output().isEmpty()) return result;
        String message = result.output().getFirst().toLowerCase(java.util.Locale.ROOT);
        if (!message.contains("expected") && !message.contains("unexpected argument")
                && !message.contains("unsupported option")) return result;
        List<String> output = new ArrayList<>(result.output());
        output.add("usage: " + usage);
        return new AstraComputerCommandResult(result.workingDirectory(), output, result.clearTerminal(),
                result.applicationId(), result.applicationState());
    }

    private static AstraComputerCommandResult errorWithUsage(String workingDirectory, String message,
                                                              String usage) {
        return usage == null ? AstraComputerCommandResult.error(workingDirectory, message)
                : new AstraComputerCommandResult(workingDirectory,
                List.of(message, "usage: " + usage), false, null, new net.minecraft.nbt.CompoundTag());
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
