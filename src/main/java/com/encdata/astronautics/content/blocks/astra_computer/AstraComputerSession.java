package com.encdata.astronautics.content.blocks.astra_computer;

import com.encdata.astronautics.api.astra.AstraComputerCommandResult;
import com.encdata.astronautics.api.astra.AstraComputerStorageService;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class AstraComputerSession {
    private static final String WORKING_DIRECTORY_TAG = "WorkingDirectory";
    private static final String TERMINAL_LINES_TAG = "TerminalLines";
    private static final String COMMAND_HISTORY_TAG = "CommandHistory";
    private static final String TERMINAL_INITIALIZED_TAG = "TerminalInitialized";
    private static final String APPLICATION_ID_TAG = "ApplicationId";
    private static final String APPLICATION_STATE_TAG = "ApplicationState";
    private static final int MAX_TERMINAL_LINES = 256;
    private static final int MAX_TERMINAL_LINE_LENGTH = 512;
    private static final int MAX_COMMAND_HISTORY = 100;
    private static final int MAX_RUNNING_SCRIPTS = 2;
    private String workingDirectory = "/home/operator";
    private final List<String> terminalLines = new ArrayList<>();
    private final List<String> commandHistory = new ArrayList<>();
    private final AstraComputerShell shell = new AstraComputerShell();
    private boolean initialized;
    private final Map<UUID, Integer> runningScripts = new HashMap<>();
    private final Map<UUID, Long> scriptGenerations = new HashMap<>();
    private final Map<UUID, ScriptInputState> scriptInputs = new HashMap<>();
    private final Map<UUID, Boolean> scriptScreenHidden = new HashMap<>();
    private final ConcurrentLinkedQueue<StreamedOutput> pendingOutput = new ConcurrentLinkedQueue<>();
    private final AtomicBoolean outputFlushQueued = new AtomicBoolean();
    private int totalRunningScripts;
    private ResourceLocation applicationId;
    private CompoundTag applicationState = new CompoundTag();

    public boolean boot(AstraComputerStorageService storage) {
        boolean changed = false;
        try {
            String normalized = storage.normalizePath(workingDirectory, "/");
            if (!storage.isDirectory(normalized, "/")) {
                workingDirectory = storage.homeDirectory();
                changed = true;
            } else if (!normalized.equals(workingDirectory)) {
                workingDirectory = normalized;
                changed = true;
            }
        } catch (IOException exception) {
            workingDirectory = storage.homeDirectory();
            changed = true;
        }
        if (!initialized) {
            appendLine("A.S.T.R.A. terminal ready");
            appendLine("type help to see available commands");
            initialized = true;
            changed = true;
        }
        return changed;
    }

    public String workingDirectory() {
        return workingDirectory;
    }

    AstraComputerShell shell() {
        return shell;
    }

    public List<String> terminalLines() {
        return List.copyOf(terminalLines);
    }

    public List<String> commandHistory() {
        return List.copyOf(commandHistory);
    }

    public void appendSystemLine(String line) {
        appendLine(line);
    }

    public Snapshot execute(ServerLevel level, ServerPlayer player, BlockPos computerPosition,
                            int computerId, AstraComputerStorageService storage, String commandLine) {
        return execute(level, player, computerPosition, computerId, storage, commandLine, ignored -> {});
    }

    public Snapshot execute(ServerLevel level, ServerPlayer player, BlockPos computerPosition,
                            int computerId, AstraComputerStorageService storage, String commandLine,
                            Consumer<Snapshot> completion) {
        recordCommand(commandLine);
        appendLine(AstraComputerStorageService.promptPrefix(workingDirectory) + commandLine);
        UUID owner = player.getUUID();
        long commandGeneration = scriptGenerations.getOrDefault(owner, 0L);
        boolean reserveScriptSlot = totalRunningScripts < MAX_RUNNING_SCRIPTS;
        AtomicBoolean scriptSlotActive = new AtomicBoolean(reserveScriptSlot);
        if (reserveScriptSlot) {
            totalRunningScripts++;
            runningScripts.merge(owner, 1, Integer::sum);
        }
        AstraComputerCommandResult result = shell.execute(level, player, computerPosition, computerId,
                storage, workingDirectory, commandLine, reserveScriptSlot,
                line -> queueOutput(level, owner, commandGeneration, line, completion), completed -> {
                    if (commandGeneration != scriptGenerations.getOrDefault(owner, 0L)) return;
                    if (!scriptSlotActive.compareAndSet(true, false)) return;
                    releaseScriptSlot(owner);
                    appendResultOutput(completed);
                    completion.accept(snapshot());
                });
        applyResult(result);
        if (!result.pending() && scriptSlotActive.compareAndSet(true, false)) releaseScriptSlot(owner);
        return snapshot();
    }

    private void queueOutput(ServerLevel level, UUID owner, long generation, String line,
                             Consumer<Snapshot> completion) {
        pendingOutput.add(new StreamedOutput(owner, generation, line, completion));
        if (outputFlushQueued.compareAndSet(false, true)) {
            level.getServer().execute(() -> flushOutput(level));
        }
    }

    private void flushOutput(ServerLevel level) {
        outputFlushQueued.set(false);
        Consumer<Snapshot> notify = null;
        StreamedOutput streamed;
        while ((streamed = pendingOutput.poll()) != null) {
            if (streamed.generation() != scriptGenerations.getOrDefault(streamed.owner(), 0L)) continue;
            appendOutput(streamed.line());
            if (notify == null) notify = streamed.completion();
        }
        if (notify != null) notify.accept(snapshot());
        if (!pendingOutput.isEmpty() && outputFlushQueued.compareAndSet(false, true)) {
            level.getServer().execute(() -> flushOutput(level));
        }
    }

    private void releaseScriptSlot(UUID owner) {
        totalRunningScripts--;
        int count = runningScripts.getOrDefault(owner, 0) - 1;
        if (count <= 0) {
            runningScripts.remove(owner);
            scriptInputs.remove(owner);
            scriptScreenHidden.remove(owner);
        }
        else runningScripts.put(owner, count);
    }

    public void updateScriptInput(UUID owner, Set<Integer> keys, long gameTime) {
        if (runningScripts.containsKey(owner)) {
            scriptInputs.put(owner, new ScriptInputState(Set.copyOf(keys), gameTime));
        }
    }

    public boolean setScriptScreenHidden(UUID owner, boolean hidden) {
        if (!runningScripts.containsKey(owner)) return false;
        Boolean current = scriptScreenHidden.get(owner);
        if (current != null && current == hidden || current == null && !hidden) return false;
        scriptScreenHidden.put(owner, hidden);
        return true;
    }

    public boolean isScriptKeyDown(UUID owner, int keyCode, long gameTime) {
        ScriptInputState input = scriptInputs.get(owner);
        if (input == null) return false;
        if (gameTime - input.updatedAt() > 20) {
            scriptInputs.remove(owner);
            return false;
        }
        return input.keys().contains(keyCode);
    }

    private void applyResult(AstraComputerCommandResult result) {
        workingDirectory = result.workingDirectory();
        if (result.applicationId() != null) {
            applicationId = result.applicationId();
            applicationState = result.applicationState();
        }
        if (result.clearTerminal()) terminalLines.clear();
        for (String line : result.output()) appendOutput(line);
    }

    private void appendResultOutput(AstraComputerCommandResult result) {
        for (String line : result.output()) appendOutput(line);
    }

    public boolean scriptRunning(UUID owner) {
        return runningScripts.getOrDefault(owner, 0) > 0;
    }

    public void cancelScript(UUID owner) {
        scriptGenerations.merge(owner, 1L, Long::sum);
        totalRunningScripts -= runningScripts.getOrDefault(owner, 0);
        runningScripts.remove(owner);
        scriptInputs.remove(owner);
        scriptScreenHidden.remove(owner);
    }

    public void cancelScripts() {
        for (UUID owner : runningScripts.keySet()) scriptGenerations.merge(owner, 1L, Long::sum);
        runningScripts.clear();
        scriptInputs.clear();
        scriptScreenHidden.clear();
        totalRunningScripts = 0;
    }

    public Snapshot snapshot() {
        return new Snapshot(workingDirectory, terminalLines, commandHistory, applicationId, applicationState);
    }

    public ResourceLocation applicationId() {
        return applicationId;
    }

    public CompoundTag applicationState() {
        return applicationState.copy();
    }

    public void setApplicationState(CompoundTag state) {
        applicationState = state.copy();
    }

    public void closeApplication() {
        applicationId = null;
        applicationState = new CompoundTag();
    }

    private void recordCommand(String command) {
        String stored = limit(command);
        if (commandHistory.isEmpty() || !commandHistory.getLast().equals(stored)) {
            commandHistory.add(stored);
            if (commandHistory.size() > MAX_COMMAND_HISTORY) commandHistory.removeFirst();
        }
    }

    private void appendOutput(String output) {
        for (String line : output.split("\\R", -1)) appendLine(line);
    }

    private void appendLine(String line) {
        terminalLines.add(limit(line));
        if (terminalLines.size() > MAX_TERMINAL_LINES) terminalLines.removeFirst();
    }

    private static String limit(String value) {
        return value.length() <= MAX_TERMINAL_LINE_LENGTH
                ? value : value.substring(0, MAX_TERMINAL_LINE_LENGTH);
    }

    public void save(CompoundTag tag) {
        tag.putString(WORKING_DIRECTORY_TAG, workingDirectory);
        tag.putBoolean(TERMINAL_INITIALIZED_TAG, initialized);
        tag.put(TERMINAL_LINES_TAG, toTag(terminalLines));
        tag.put(COMMAND_HISTORY_TAG, toTag(commandHistory));
        if (applicationId != null) {
            tag.putString(APPLICATION_ID_TAG, applicationId.toString());
            tag.put(APPLICATION_STATE_TAG, applicationState.copy());
        } else {
            tag.remove(APPLICATION_ID_TAG);
            tag.remove(APPLICATION_STATE_TAG);
        }
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        save(tag);
        return tag;
    }

    public void load(CompoundTag tag) {
        cancelScripts();
        workingDirectory = tag.getString(WORKING_DIRECTORY_TAG);
        if (workingDirectory.isEmpty()) workingDirectory = "/home/operator";
        initialized = tag.getBoolean(TERMINAL_INITIALIZED_TAG);
        terminalLines.clear();
        readTagList(tag.getList(TERMINAL_LINES_TAG, Tag.TAG_STRING), terminalLines, MAX_TERMINAL_LINES);
        commandHistory.clear();
        readTagList(tag.getList(COMMAND_HISTORY_TAG, Tag.TAG_STRING), commandHistory, MAX_COMMAND_HISTORY);
        applicationId = ResourceLocation.tryParse(tag.getString(APPLICATION_ID_TAG));
        applicationState = applicationId == null ? new CompoundTag()
                : tag.getCompound(APPLICATION_STATE_TAG).copy();
    }

    private static ListTag toTag(List<String> values) {
        ListTag tag = new ListTag();
        for (String value : values) tag.add(StringTag.valueOf(limit(value)));
        return tag;
    }

    private static void readTagList(ListTag tag, List<String> target, int maxSize) {
        int start = Math.max(0, tag.size() - maxSize);
        for (int index = start; index < tag.size(); index++) target.add(limit(tag.getString(index)));
    }

    private record StreamedOutput(UUID owner, long generation, String line,
                                  Consumer<Snapshot> completion) {}

    private record ScriptInputState(Set<Integer> keys, long updatedAt) {}

    public record Snapshot(String workingDirectory, List<String> terminalLines, List<String> commandHistory,
                           ResourceLocation applicationId, CompoundTag applicationState) {
        public Snapshot {
            terminalLines = List.copyOf(terminalLines);
            commandHistory = List.copyOf(commandHistory);
            applicationState = applicationState.copy();
        }
    }
}
