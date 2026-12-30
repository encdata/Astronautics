package com.encdata.astronautics.content.blocks.astra_computer.script;

import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;
import com.encdata.astronautics.api.astra.AstraScriptExecutionContext;
import com.encdata.astronautics.api.astra.AstraScriptBaseTable;
import com.encdata.astronautics.api.astra.AstraScriptFunctionValue;
import com.encdata.astronautics.api.astra.AstraScriptModuleBuilder;
import com.encdata.astronautics.api.astra.AstraScriptNativeFunction;
import com.encdata.astronautics.api.astra.AstraScriptObject;
import com.encdata.astronautics.api.astra.AstraScriptTable;
import com.encdata.astronautics.api.astra.AstraScriptType;
import com.encdata.astronautics.api.astra.AstraScriptValues;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerBlockEntity;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.PriorityQueue;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class AstraScriptEngine {
    private static final int MAX_INSTRUCTIONS = 20_000;
    private static final int MAX_SCRIPT_TOKENS = 20_000;
    private static final int MAX_CALL_DEPTH = 64;
    private static final int MAX_OUTPUT_CHARACTERS = 40_000;
    private static final int MAX_STRING_CHARACTERS = 1_048_576;
    private static final int MAX_SCRIPT_SOURCE_CHARACTERS = 262_144;
    private static final int MAX_REQUIRED_MODULES = 1_000;
    private static final int MAX_REQUIRED_SOURCE_CHARACTERS = 1_048_576;
    private static final int MAX_REQUIRED_TOKENS = 50_000;
    private static final long MAX_ALLOCATED_BYTES = 8_388_608L;
    private static final int MAX_COMPILED_SCRIPT_CACHE_BYTES = 8_388_608;
    private static final int MAX_COMPILED_SCRIPTS = 64;
    private static final long MAX_EXECUTION_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final long MAX_QUEUE_WAIT_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final int MAX_CONCURRENT_SCRIPTS = 2;
    private static final int MAX_TOTAL_SCRIPTS = 100;
    private static final Set<String> SCRIPT_KEYWORDS = Set.of(
            "and", "break", "do", "else", "elseif", "end", "false", "for", "function", "if", "in",
            "local", "nil", "not", "or", "repeat", "return", "then", "true", "until", "while");
    private static final Map<String, String> SCRIPT_GLOBAL_USAGE = Map.ofEntries(
            Map.entry("Modules", "Modules:GetModule(name: string) -> table"),
            Map.entry("arg", "arg -> table"),
            Map.entry("assert", "assert(value: any, [message: string]) -> value"),
            Map.entry("getmetatable", "getmetatable(value: any) -> table | value | nil"),
            Map.entry("ipairs", "ipairs(table: table) -> iterator"),
            Map.entry("math", "math -> table"),
            Map.entry("next", "next(table: table, [key: any]) -> any, any"),
            Map.entry("pairs", "pairs(table: table) -> iterator"),
            Map.entry("print", "print(value: any, ...) -> nil"),
            Map.entry("rawequal", "rawequal(first: any, second: any) -> boolean"),
            Map.entry("rawget", "rawget(table: table, key: any) -> any"),
            Map.entry("rawlen", "rawlen(value: string | table) -> integer"),
            Map.entry("rawset", "rawset(table: table, key: any, value: any) -> table"),
            Map.entry("require", "require(module: string | file) -> table | file"),
            Map.entry("select", "select(index: number | '#', ...) -> values"),
            Map.entry("setmetatable", "setmetatable(table: table, metatable: table | nil) -> table"),
            Map.entry("tonumber", "tonumber(value: any) -> number | nil"),
            Map.entry("tostring", "tostring(value: any) -> string"),
            Map.entry("type", "type(value: any) -> string"),
            Map.entry("wait", "wait(ticks: number) -> nil"));
    private static final Map<String, String> FILE_API_USAGE = Map.ofEntries(
            Map.entry("name", "name -> string"),
            Map.entry("path", "path -> string"),
            Map.entry("isDirectory", "isDirectory -> boolean"),
            Map.entry("read", "read() -> string"),
            Map.entry("write", "write(text: string) -> boolean"),
            Map.entry("append", "append(text: string) -> boolean"),
            Map.entry("delete", "delete() -> boolean"),
            Map.entry("exists", "exists() -> boolean"),
            Map.entry("list", "list() -> table<file>"),
            Map.entry("size", "size -> number"));
    private static volatile Set<String> cachedApiNames;
    private static final Set<String> THREE_CHARACTER_OPERATORS = Set.of("//=", "..=", "...");
    private static final Set<String> TWO_CHARACTER_OPERATORS = Set.of(
            "==", "~=", "<=", ">=", "..", "//", "<<", ">>", "+=", "-=", "*=", "/=", "%=", "^=", "->");
    private static final List<String> COMPOUND_ASSIGNMENT_OPERATORS =
            List.of("+=", "-=", "*=", "/=", "//=", "%=", "^=", "..=");
    private static final ExecutorService SCRIPT_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
    private static final Semaphore SCRIPT_CAPACITY = new Semaphore(MAX_TOTAL_SCRIPTS);
    private static final Semaphore SCRIPT_EXECUTION_PERMITS = new Semaphore(MAX_CONCURRENT_SCRIPTS);
    private static final Map<MinecraftServer, PriorityQueue<ScheduledWait>> SCHEDULED_WAITS =
            new IdentityHashMap<>();
    private static final Map<AstraComputerBlockEntity, Map<UUID, Set<ScriptTask>>> ACTIVE_SCRIPT_TASKS =
            new IdentityHashMap<>();
    private static final Map<String, CompiledScript> COMPILED_SCRIPTS =
            new LinkedHashMap<>(16, 0.75f, true);
    private static int compiledScriptCacheBytes;

    private final AstraComputerCommandContext commandContext;
    private final MinecraftServer server;
    private final AstraComputerBlockEntity computer;
    private final ExecutionPermit executionPermit;
    private final Consumer<String> streamOutput;
    private long deadlineNanos;
    private final AstraScriptExecutionContext scriptContext;
    private final List<String> output = new ArrayList<>();
    private int outputCharacters;
    private String workingDirectory;

    private AstraScriptEngine(AstraComputerCommandContext commandContext,
                              MinecraftServer server, AstraComputerBlockEntity computer, long deadlineNanos,
                              ExecutionPermit executionPermit, Consumer<String> streamOutput) {
        this.commandContext = commandContext;
        this.server = server;
        this.computer = computer;
        this.deadlineNanos = deadlineNanos;
        this.executionPermit = executionPermit;
        this.streamOutput = streamOutput;
        workingDirectory = commandContext.workingDirectory();
        scriptContext = new AstraScriptExecutionContext(commandContext, () -> workingDirectory, this::changeDirectory);
    }

    public static List<ScriptCompletion> completionCandidates(String source, String prefix, String receiver) {
        Map<String, String> candidates = new HashMap<>();
        if (receiver != null) {
            if (receiver.equals("Modules")) {
                addCompletion(candidates, "GetModule", prefix, "Modules:GetModule(name: string) -> table");
            } else {
                ModuleReference reference = moduleReference(source, receiver, 0);
                if (reference != null) {
                    for (AstronauticsAstraApi.RegisteredScriptModule registered
                            : AstronauticsAstraApi.scriptModulesNamed(reference.name())) {
                        AstraScriptModuleBuilder builder = new AstraScriptModuleBuilder();
                        registered.module().register(builder);
                        if (reference.members().isEmpty()) {
                            builder.functions().keySet().forEach(name ->
                                    addCompletion(candidates, name, prefix, builder.descriptions().getOrDefault(name, "")));
                            builder.values().keySet().forEach(name ->
                                    addCompletion(candidates, name, prefix, builder.descriptions().getOrDefault(name, "")));
                        } else {
                            Object value = builder.values().get(reference.members().getFirst());
                            for (int index = 1; value != null && index < reference.members().size(); index++) {
                                value = value instanceof AstraScriptBaseTable table
                                        ? table.get(reference.members().get(index)) : null;
                            }
                            if (value instanceof AstraScriptBaseTable table) {
                                table.entries().forEach((name, member) -> {
                                    if (name instanceof String memberName) {
                                        addCompletion(candidates, memberName, prefix,
                                                member instanceof Number ? memberName + " -> number" : "");
                                    }
                                });
                            }
                        }
                    }
                } else if (isFileObject(source, receiver)) {
                    FILE_API_USAGE.forEach((name, usage) -> addCompletion(candidates, name, prefix, usage));
                }
            }
            return completionList(candidates);
        }
        for (String keyword : SCRIPT_KEYWORDS) {
            addCompletion(candidates, keyword, prefix, "");
        }
        SCRIPT_GLOBAL_USAGE.forEach((name, usage) -> addCompletion(candidates, name, prefix, usage));
        try {
            Parser parser = new Parser(source);
            for (Token token : parser.tokens) {
                String name = token.text();
                if (isIdentifier(name) && !SCRIPT_KEYWORDS.contains(name) && name.startsWith(prefix)) {
                    candidates.putIfAbsent(name, "");
                }
            }
        } catch (ScriptException ignored) {
            return completionList(candidates);
        }
        return completionList(candidates);
    }

    public static List<ScriptCompletion> moduleCompletionCandidates(String prefix) {
        Map<String, String> candidates = new HashMap<>();
        AstronauticsAstraApi.SCRIPT_MODULE_REGISTRY.forEach(module -> {
            var id = AstronauticsAstraApi.SCRIPT_MODULE_REGISTRY.getKey(module);
            if (id != null) {
                String name = id.getPath();
                addCompletion(candidates, name, prefix, "require(\"" + name + "\") -> table");
            }
        });
        return completionList(candidates);
    }

    public static Set<String> apiNames() {
        Set<String> cached = cachedApiNames;
        if (cached != null) return cached;
        Set<String> names = new HashSet<>(SCRIPT_GLOBAL_USAGE.keySet());
        names.addAll(FILE_API_USAGE.keySet());
        names.add("GetModule");
        AstronauticsAstraApi.SCRIPT_MODULE_REGISTRY.forEach(module -> {
            AstraScriptModuleBuilder builder = new AstraScriptModuleBuilder();
            module.register(builder);
            names.addAll(builder.functions().keySet());
            names.addAll(builder.values().keySet());
        });
        cached = Set.copyOf(names);
        cachedApiNames = cached;
        return cached;
    }

    public static boolean isKeyword(String text) {
        return SCRIPT_KEYWORDS.contains(text);
    }

    private static void addCompletion(Map<String, String> candidates, String name, String prefix, String usage) {
        if (name.startsWith(prefix)) candidates.putIfAbsent(name, usage);
    }

    private static List<ScriptCompletion> completionList(Map<String, String> candidates) {
        return candidates.entrySet().stream().sorted(Map.Entry.comparingByKey())
                .limit(32).map(entry -> new ScriptCompletion(entry.getKey(), entry.getValue())).toList();
    }

    private static ModuleReference moduleReference(String source, String receiver, int depth) {
        if (depth >= 8) return null;
        Pattern directPattern = Pattern.compile("\\b" + Pattern.quote(receiver)
                + "\\s*=\\s*(?:require\\s*\\(\\s*|Modules\\s*:\\s*GetModule\\s*\\(\\s*)"
                + "['\"]([^'\"]+)['\"]\\s*\\)");
        Matcher directMatcher = directPattern.matcher(source);
        ModuleReference direct = null;
        while (directMatcher.find()) direct = new ModuleReference(directMatcher.group(1), List.of());
        if (direct != null) return direct;

        Pattern aliasPattern = Pattern.compile("\\b" + Pattern.quote(receiver)
                + "\\s*=\\s*([A-Za-z_][A-Za-z0-9_]*)(?:\\.([A-Za-z_][A-Za-z0-9_]*))*");
        Matcher aliasMatcher = aliasPattern.matcher(source);
        ModuleReference alias = null;
        while (aliasMatcher.find()) {
            String expression = aliasMatcher.group().substring(aliasMatcher.group().indexOf('=') + 1).strip();
            String[] parts = expression.split("\\.");
            ModuleReference parent = moduleReference(source, parts[0], depth + 1);
            if (parent != null) {
                List<String> members = new ArrayList<>(parent.members());
                for (int index = 1; index < parts.length; index++) members.add(parts[index]);
                alias = new ModuleReference(parent.name(), members);
            }
        }
        return alias;
    }

    private record ModuleReference(String name, List<String> members) {}

    private static boolean isFileObject(String source, String receiver) {
        Pattern pattern = Pattern.compile("\\b" + Pattern.quote(receiver)
                + "\\s*=\\s*[A-Za-z_][A-Za-z0-9_]*\\s*\\.\\s*OpenFile\\s*\\(");
        return pattern.matcher(source).find();
    }

    private static boolean isIdentifier(String value) {
        if (value.isEmpty() || !Character.isLetter(value.charAt(0)) && value.charAt(0) != '_') return false;
        for (int index = 1; index < value.length(); index++) {
            char character = value.charAt(index);
            if (!Character.isLetterOrDigit(character) && character != '_') return false;
        }
        return true;
    }

    private static CompiledScript compileScript(String source) {
        synchronized (COMPILED_SCRIPTS) {
            CompiledScript cached = COMPILED_SCRIPTS.get(source);
            if (cached != null) return cached;
        }

        Parser parser = new Parser(source);
        CompiledScript compiled = new CompiledScript(parser.parse(), parser.tokens.size(),
                source.length() * Character.BYTES + parser.tokens.size() * 128);
        if (compiled.cacheWeight() > MAX_COMPILED_SCRIPT_CACHE_BYTES) return compiled;

        synchronized (COMPILED_SCRIPTS) {
            CompiledScript cached = COMPILED_SCRIPTS.get(source);
            if (cached != null) return cached;
            while (!COMPILED_SCRIPTS.isEmpty()
                    && (compiledScriptCacheBytes + compiled.cacheWeight() > MAX_COMPILED_SCRIPT_CACHE_BYTES
                    || COMPILED_SCRIPTS.size() >= MAX_COMPILED_SCRIPTS)) {
                Map.Entry<String, CompiledScript> eldest = COMPILED_SCRIPTS.entrySet().iterator().next();
                compiledScriptCacheBytes -= eldest.getValue().cacheWeight();
                COMPILED_SCRIPTS.remove(eldest.getKey());
            }
            COMPILED_SCRIPTS.put(source, compiled);
            compiledScriptCacheBytes += compiled.cacheWeight();
        }
        return compiled;
    }

    private record CompiledScript(List<Statement> statements, int tokenCount, int cacheWeight) {
        private CompiledScript {
            statements = List.copyOf(statements);
        }
    }

    public record ScriptCompletion(String name, String usage) {}

    public static AstraComputerCommandResult execute(AstraComputerCommandContext context, String source,
                                                     List<String> arguments) throws IOException {
        return execute(context, source, arguments, context.level().getServer(), requireComputer(context),
                System.nanoTime() + MAX_EXECUTION_NANOS, null, null);
    }

    public static void executeAsync(AstraComputerCommandContext context, String source, List<String> arguments,
                                    Consumer<AstraComputerCommandResult> completion)
            throws IOException {
        executeAsync(context, source, arguments, ignored -> {}, completion);
    }

    public static void executeAsync(AstraComputerCommandContext context, String source, List<String> arguments,
                                    Consumer<String> streamOutput,
                                    Consumer<AstraComputerCommandResult> completion) throws IOException {
        if (source.length() > MAX_SCRIPT_SOURCE_CHARACTERS) throw new IOException("script exceeds 256 KiB");
        MinecraftServer server = context.level().getServer();
        AstraComputerBlockEntity computer = requireComputer(context);
        UUID owner = context.player().getUUID();
        if (!SCRIPT_CAPACITY.tryAcquire()) throw new IOException("script limit reached");
        long submittedAtNanos = System.nanoTime();
        ScriptTask task = new ScriptTask();
        registerScriptTask(computer, owner, task);
        try {
            SCRIPT_EXECUTOR.execute(() -> {
                Thread scriptThread = Thread.currentThread();
                task.thread = scriptThread;
                ExecutionPermit permit = new ExecutionPermit();
                boolean completionPending = false;
                try {
                    if (task.cancelled.get()) return;
                    permit.acquire();
                    if (task.cancelled.get()) return;
                    long startedAtNanos = System.nanoTime();
                    AstraComputerCommandResult result;
                    if (startedAtNanos - submittedAtNanos > MAX_QUEUE_WAIT_NANOS) {
                        result = AstraComputerCommandResult.error(context.workingDirectory(),
                                "script queue wait limit reached");
                    } else {
                        result = execute(context, source, arguments, server, computer,
                                System.nanoTime() + MAX_EXECUTION_NANOS, permit, streamOutput);
                    }
                    server.execute(() -> {
                        try {
                            if (!task.cancelled.get()
                                    && context.level().hasChunkAt(context.computerPosition())
                                    && context.level().getBlockEntity(context.computerPosition()) == computer) {
                                completion.accept(result);
                            }
                        } finally {
                            unregisterScriptTask(computer, owner, task);
                        }
                    });
                    completionPending = true;
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } finally {
                    permit.release();
                    if (!completionPending) unregisterScriptTask(computer, owner, task);
                    SCRIPT_CAPACITY.release();
                }
            });
        } catch (RejectedExecutionException exception) {
            unregisterScriptTask(computer, owner, task);
            SCRIPT_CAPACITY.release();
            throw new IOException("script workers are busy", exception);
        }
    }

    private static AstraComputerCommandResult execute(AstraComputerCommandContext context, String source,
                                                       List<String> arguments,
                                                       MinecraftServer server, AstraComputerBlockEntity computer,
                                                       long deadlineNanos, ExecutionPermit executionPermit,
                                                       Consumer<String> streamOutput) {
        AstraScriptEngine engine = new AstraScriptEngine(context, server, computer, deadlineNanos,
                executionPermit, streamOutput);
        try {
            engine.checkDeadline();
            if (source.length() > MAX_SCRIPT_SOURCE_CHARACTERS) {
                throw new ScriptException("script exceeds 256 KiB");
            }
            CompiledScript program = compileScript(source);
            engine.checkDeadline();
            Environment globals = new Environment(null);
            engine.installGlobals(globals, arguments);
            Runtime runtime = new Runtime(engine, globals);
            runtime.chargeParserMemory(source.length(), program.tokenCount());
            runtime.execute(program.statements());
            return AstraComputerCommandResult.success(engine.workingDirectory, engine.output);
        } catch (ReturnSignal signal) {
            return AstraComputerCommandResult.success(engine.workingDirectory, engine.output);
        } catch (BreakSignal signal) {
            engine.appendOutput("break outside loop");
            return AstraComputerCommandResult.success(engine.workingDirectory, engine.output);
        } catch (ScriptException exception) {
            engine.appendOutput(exception.getMessage());
            return AstraComputerCommandResult.success(engine.workingDirectory, engine.output);
        } catch (IllegalArgumentException exception) {
            engine.appendOutput(exception.getMessage() == null ? "invalid script value" : exception.getMessage());
            return AstraComputerCommandResult.success(engine.workingDirectory, engine.output);
        } catch (RuntimeException exception) {
            engine.appendOutput("script failed: " + (exception.getMessage() == null
                    ? exception.getClass().getSimpleName() : exception.getMessage()));
            return AstraComputerCommandResult.success(engine.workingDirectory, engine.output);
        }
    }

    private void checkDeadline() {
        if (System.nanoTime() >= deadlineNanos) throw new ScriptException("script time limit reached");
    }

    private void waitTicks(long ticks) {
        if (server.isSameThread() || executionPermit == null) {
            throw new ScriptException("wait requires asynchronous script execution");
        }
        CompletableFuture<Void> resumed = new CompletableFuture<>();
        ScheduledWait scheduledWait = callOnServer(() -> {
            synchronized (SCHEDULED_WAITS) {
                ScheduledWait wait = new ScheduledWait(server.getTickCount() + ticks, resumed);
                SCHEDULED_WAITS.computeIfAbsent(server, ignored -> new PriorityQueue<>()).add(wait);
                return wait;
            }
        });
        executionPermit.pause();
        try {
            resumed.get();
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            removeScheduledWait(server, scheduledWait);
            throw new ScriptException("script interrupted");
        } catch (ExecutionException exception) {
            throw scriptException(exception.getCause());
        } finally {
            if (!Thread.currentThread().isInterrupted()) executionPermit.resume();
        }
        deadlineNanos = System.nanoTime() + MAX_EXECUTION_NANOS;
        callOnServer(() -> null);
    }

    public static void tick(MinecraftServer server) {
        List<ScheduledWait> ready = new ArrayList<>();
        synchronized (SCHEDULED_WAITS) {
            PriorityQueue<ScheduledWait> waits = SCHEDULED_WAITS.get(server);
            if (waits == null) return;
            long tick = server.getTickCount();
            while (!waits.isEmpty() && waits.peek().resumeAtTick() <= tick) ready.add(waits.remove());
            if (waits.isEmpty()) SCHEDULED_WAITS.remove(server);
        }
        for (ScheduledWait wait : ready) wait.resumed().complete(null);
    }

    private static void removeScheduledWait(MinecraftServer server, ScheduledWait scheduledWait) {
        synchronized (SCHEDULED_WAITS) {
            PriorityQueue<ScheduledWait> waits = SCHEDULED_WAITS.get(server);
            if (waits == null) return;
            waits.remove(scheduledWait);
            if (waits.isEmpty()) SCHEDULED_WAITS.remove(server);
        }
    }

    public static void clearWaits(MinecraftServer server) {
        PriorityQueue<ScheduledWait> waits;
        synchronized (SCHEDULED_WAITS) {
            waits = SCHEDULED_WAITS.remove(server);
        }
        if (waits != null) {
            ScriptException exception = new ScriptException("server stopped");
            for (ScheduledWait wait : waits) wait.resumed().completeExceptionally(exception);
        }
    }

    public static void cancel(AstraComputerBlockEntity computer) {
        List<ScriptTask> tasks;
        synchronized (ACTIVE_SCRIPT_TASKS) {
            Map<UUID, Set<ScriptTask>> active = ACTIVE_SCRIPT_TASKS.get(computer);
            if (active == null) return;
            tasks = active.values().stream().flatMap(Set::stream).toList();
        }
        for (ScriptTask task : tasks) task.cancel();
    }

    public static void cancel(AstraComputerBlockEntity computer, UUID owner) {
        List<ScriptTask> tasks;
        synchronized (ACTIVE_SCRIPT_TASKS) {
            Map<UUID, Set<ScriptTask>> active = ACTIVE_SCRIPT_TASKS.get(computer);
            if (active == null) return;
            Set<ScriptTask> owned = active.get(owner);
            if (owned == null) return;
            tasks = List.copyOf(owned);
        }
        for (ScriptTask task : tasks) task.cancel();
    }

    private static void registerScriptTask(AstraComputerBlockEntity computer, UUID owner, ScriptTask task) {
        synchronized (ACTIVE_SCRIPT_TASKS) {
            ACTIVE_SCRIPT_TASKS.computeIfAbsent(computer, ignored -> new HashMap<>())
                    .computeIfAbsent(owner, ignored -> new HashSet<>()).add(task);
        }
    }

    private static void unregisterScriptTask(AstraComputerBlockEntity computer, UUID owner, ScriptTask task) {
        synchronized (ACTIVE_SCRIPT_TASKS) {
            Map<UUID, Set<ScriptTask>> active = ACTIVE_SCRIPT_TASKS.get(computer);
            if (active == null) return;
            Set<ScriptTask> owned = active.get(owner);
            if (owned == null) return;
            owned.remove(task);
            if (owned.isEmpty()) active.remove(owner);
            if (active.isEmpty()) ACTIVE_SCRIPT_TASKS.remove(computer);
        }
    }

    private static final class ScriptTask {
        private final AtomicBoolean cancelled = new AtomicBoolean();
        private volatile Thread thread;

        private void cancel() {
            cancelled.set(true);
            Thread runningThread = thread;
            if (runningThread != null) runningThread.interrupt();
        }
    }

    private record ScheduledWait(long resumeAtTick, CompletableFuture<Void> resumed)
            implements Comparable<ScheduledWait> {
        @Override
        public int compareTo(ScheduledWait other) {
            return Long.compare(resumeAtTick, other.resumeAtTick);
        }
    }

    private static final class ExecutionPermit {
        private boolean acquired;

        private void acquire() throws InterruptedException {
            SCRIPT_EXECUTION_PERMITS.acquire();
            acquired = true;
        }

        private void pause() {
            if (!acquired) throw new ScriptException("script execution permit is missing");
            acquired = false;
            SCRIPT_EXECUTION_PERMITS.release();
        }

        private void resume() {
            SCRIPT_EXECUTION_PERMITS.acquireUninterruptibly();
            acquired = true;
        }

        private void release() {
            if (!acquired) return;
            acquired = false;
            SCRIPT_EXECUTION_PERMITS.release();
        }
    }

    private <T> T callOnServer(Callable<T> operation) {
        if (server.isSameThread()) {
            try {
                ensureComputerLoaded();
                return operation.call();
            } catch (Exception exception) {
                throw scriptException(exception);
            }
        }
        checkDeadline();
        CompletableFuture<T> result = new CompletableFuture<>();
        server.execute(() -> {
            try {
                checkDeadline();
                ensureComputerLoaded();
                result.complete(operation.call());
            } catch (Exception exception) {
                result.completeExceptionally(exception);
            }
        });
        try {
            return result.get(Math.max(1, deadlineNanos - System.nanoTime()), TimeUnit.NANOSECONDS);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new ScriptException("script interrupted");
        } catch (ExecutionException exception) {
            throw scriptException(exception.getCause());
        } catch (TimeoutException exception) {
            result.cancel(false);
            throw new ScriptException("script time limit reached");
        }
    }

    private void ensureComputerLoaded() throws IOException {
        if (!commandContext.level().hasChunkAt(commandContext.computerPosition())
                || commandContext.level().getBlockEntity(commandContext.computerPosition()) != computer
                || computer.computerId() != commandContext.computerId()) {
            throw new IOException("computer unloaded while script was running");
        }
    }

    private static AstraComputerBlockEntity requireComputer(AstraComputerCommandContext context)
            throws IOException {
        if (!context.level().hasChunkAt(context.computerPosition())
                || !(context.level().getBlockEntity(context.computerPosition())
                instanceof AstraComputerBlockEntity computer)
                || computer.computerId() != context.computerId()) {
            throw new IOException("computer is not loaded");
        }
        return computer;
    }

    private static ScriptException scriptException(Throwable exception) {
        if (exception instanceof ScriptException scriptException) return scriptException;
        String message = exception.getMessage();
        return new ScriptException(message == null ? "script operation failed" : message);
    }

    private void installGlobals(Environment globals, List<String> arguments) {
        globals.define("print", new NativeFunction("print", (runtime, values) -> {
            List<String> parts = new ArrayList<>(values.size());
            for (Object value : values) parts.add(runtime.string(value));
            appendOutput(String.join("\t", parts));
            return new MultiValue(List.of());
        }, List.of()));
        globals.define("wait", new NativeFunction("wait", (runtime, values) -> {
            double requestedTicks = number(argument(values, 0, "wait expects a tick count"));
            if (!Double.isFinite(requestedTicks) || requestedTicks < 1
                    || requestedTicks > 1_000_000 || requestedTicks != Math.rint(requestedTicks)) {
                throw new ScriptException("wait expects a whole tick count from 1 to 1000000");
            }
            runtime.waitTicks((long) requestedTicks);
            return new MultiValue(List.of());
        }, List.of()));
        globals.define("require", new NativeFunction("require", (runtime, values) -> {
            return runtime.requireModule(argument(values, 0, "require expects a module name"));
        }));
        AstraScriptTable modules = new AstraScriptTable();
        modules.put("GetModule", new NativeFunction("Modules:GetModule", (runtime, values) -> {
            int nameIndex = !values.isEmpty() && values.getFirst() == modules ? 1 : 0;
            return runtime.getRegisteredModule(argument(values, nameIndex,
                    "Modules:GetModule expects a registered module name"));
        }));
        globals.define("Modules", modules);
        globals.define("tostring", new NativeFunction("tostring", (runtime, values) ->
                runtime.string(argument(values, 0, "tostring expects a value")), List.of(AstraScriptType.STRING)));
        globals.define("tonumber", new NativeFunction("tonumber", (runtime, values) -> numberOrNull(
                argument(values, 0, "tonumber expects a value")),
                List.of(AstraScriptType.oneOf(AstraScriptType.NUMBER, AstraScriptType.NIL))));
        globals.define("type", new NativeFunction("type", (runtime, values) -> runtime.luaTypeName(
                argument(values, 0, "type expects a value")), List.of(AstraScriptType.STRING)));
        globals.define("getmetatable", new NativeFunction("getmetatable", (runtime, values) ->
                runtime.getMetatable(argument(values, 0, "getmetatable expects a value")),
                List.of(AstraScriptType.ANY)));
        globals.define("setmetatable", new NativeFunction("setmetatable", (runtime, values) ->
                runtime.setMetatable(argument(values, 0, "setmetatable expects a table"),
                        values.size() > 1 ? values.get(1) : null), List.of(AstraScriptType.TABLE)));
        globals.define("next", new NativeFunction("next", (runtime, values) ->
                runtime.next(argument(values, 0, "next expects a table"),
                        values.size() > 1 ? values.get(1) : null)));
        globals.define("rawequal", new NativeFunction("rawequal", (runtime, values) ->
                AstraScriptEngine.equal(argument(values, 0, "rawequal expects two values"),
                        argument(values, 1, "rawequal expects two values")), List.of(AstraScriptType.BOOLEAN)));
        globals.define("rawget", new NativeFunction("rawget", (runtime, values) -> {
            Object target = argument(values, 0, "rawget expects a table and key");
            if (!(target instanceof AstraScriptBaseTable table)) {
                throw new ScriptException("rawget expects a table");
            }
            return table.get(argument(values, 1, "rawget expects a table and key"));
        }, List.of(AstraScriptType.ANY)));
        globals.define("rawlen", new NativeFunction("rawlen", (runtime, values) -> {
            Object target = argument(values, 0, "rawlen expects a string or table");
            if (target instanceof String text) return (long) text.getBytes(StandardCharsets.UTF_8).length;
            if (target instanceof AstraScriptBaseTable table) return (long) table.arrayLength();
            throw new ScriptException("rawlen expects a string or table");
        }, List.of(AstraScriptType.INTEGER)));
        globals.define("rawset", new NativeFunction("rawset", (runtime, values) -> {
            Object target = argument(values, 0, "rawset expects a table, key, and value");
            if (!(target instanceof AstraScriptBaseTable table)) {
                throw new ScriptException("rawset expects a table");
            }
            table.put(argument(values, 1, "rawset expects a table, key, and value"),
                    argument(values, 2, "rawset expects a table, key, and value"));
            runtime.chargeValue(table);
            return table;
        }, List.of(AstraScriptType.TABLE)));
        AstraScriptTable math = new AstraScriptTable();
        math.put("maxinteger", Long.MAX_VALUE);
        math.put("mininteger", Long.MIN_VALUE);
        math.put("type", new NativeFunction("math.type", (runtime, values) -> {
            Object value = argument(values, 0, "math.type expects a number");
            if (value instanceof Long) return "integer";
            if (value instanceof Number) return "float";
            return null;
        }, List.of(AstraScriptType.oneOf(AstraScriptType.STRING, AstraScriptType.NIL))));
        globals.define("math", math);
        globals.define("assert", new NativeFunction("assert", (runtime, values) -> {
            Object value = argument(values, 0, "assert expects a value");
            if (!truthy(value)) throw new ScriptException(values.size() > 1
                    ? runtime.string(values.get(1)) : "assertion failed");
            return new MultiValue(values);
        }));
        globals.define("pairs", new NativeFunction("pairs", (runtime, values) ->
                runtime.iterator(argument(values, 0, "pairs expects a table"), false)));
        globals.define("ipairs", new NativeFunction("ipairs", (runtime, values) ->
                runtime.iterator(argument(values, 0, "ipairs expects a table"), true)));
        globals.define("select", new NativeFunction("select", (runtime, values) -> {
            Object selector = argument(values, 0, "select expects an index and values");
            int argumentCount = values.size() - 1;
            if (selector instanceof String text && text.equals("#")) return (long) argumentCount;
            if (!(selector instanceof Number index) || !isInteger(index)) {
                throw new ScriptException("select index must be an integer or #");
            }
            long integerIndex = integerValue(index);
            if (integerIndex == 0 || integerIndex < -argumentCount) {
                throw new ScriptException("select index out of range");
            }
            if (integerIndex > argumentCount) return new MultiValue(List.of());
            int selectedIndex = integerIndex < 0 ? argumentCount + (int) integerIndex + 1 : (int) integerIndex;
            return new MultiValue(values.subList(selectedIndex, values.size()));
        }));
        AstraScriptTable args = new AstraScriptTable();
        for (int index = 0; index < arguments.size(); index++) args.put((long) index + 1, arguments.get(index));
        args.put("n", (long) arguments.size());
        globals.define("arg", args);
    }

    private AstraScriptTable loadModule(AstronauticsAstraApi.RegisteredScriptModule registeredModule) {
        String moduleName = registeredModule.id().toString();
        AstraScriptModuleBuilder builder = callOnServer(() -> {
            AstraScriptModuleBuilder moduleBuilder = new AstraScriptModuleBuilder();
            registeredModule.module().register(moduleBuilder);
            return moduleBuilder;
        });
        AstraScriptTable namespace = new AstraScriptTable();
        builder.values().forEach(namespace::put);
        builder.functions().forEach((name, function) -> namespace.put(name, new NativeFunction(
                moduleName + ":" + name, (runtime, values) -> {
                    List<Object> arguments = values;
                    if (!values.isEmpty() && values.getFirst() == namespace) {
                        arguments = values.subList(1, values.size());
                    }
                    List<Object> callArguments = arguments;
                    return callOnServer(() -> function.invoke(scriptContext, callArguments));
                }, function.parameterTypes(), function.varargType(), builder.returnTypes().get(name), namespace)));
        return namespace;
    }

    private String changeDirectory(String path) throws IOException {
        String normalized = commandContext.storage().normalizePath(path, workingDirectory);
        if (!commandContext.storage().isDirectory(normalized, "/")) throw new IOException("not a directory " + path);
        workingDirectory = normalized;
        return normalized;
    }

    private AstraScriptExecutionContext executionContext() {
        return scriptContext;
    }

    private void appendOutput(String text) {
        if (outputCharacters >= MAX_OUTPUT_CHARACTERS) return;
        String bounded = text.length() > MAX_OUTPUT_CHARACTERS - outputCharacters
                ? text.substring(0, MAX_OUTPUT_CHARACTERS - outputCharacters) : text;
        for (String line : bounded.split("\\R", -1)) {
            if (streamOutput == null) output.add(line);
            else streamOutput.accept(line);
        }
        outputCharacters += bounded.length();
    }

    private void resetOutputBudget() {
        outputCharacters = 0;
    }

    private static Object argument(List<Object> values, int index, String message) {
        if (index >= values.size()) throw new ScriptException(message);
        return values.get(index);
    }

    private static Object firstValue(Object value) {
        if (!(value instanceof MultiValue multiValue)) return value;
        return multiValue.values().isEmpty() ? null : multiValue.values().getFirst();
    }

    private static Object expressionValue(List<Object> values) {
        if (values.isEmpty()) return new MultiValue(List.of());
        return values.size() == 1 ? values.getFirst() : new MultiValue(values);
    }

    private static Number numberOrNull(Object value) {
        if (value instanceof Number number) return number;
        if (value instanceof String text) {
            try {
                return parseNumber(text);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static double number(Object value) {
        value = firstValue(value);
        if (value instanceof Number number) return number.doubleValue();
        throw new ScriptException("number expected");
    }

    private static Number parseNumber(String text) {
        String value = text.strip();
        if (value.isEmpty()) throw new NumberFormatException("empty number");
        if (value.matches("[+-]?[0-9]+")) {
            try {
                return Long.parseLong(value);
            } catch (NumberFormatException ignored) {
                return Double.parseDouble(value);
            }
        }
        if (value.matches("[+-]?0[xX][0-9a-fA-F]+")) {
            boolean negative = value.startsWith("-");
            int prefix = value.startsWith("+") || negative ? 3 : 2;
            String digits = value.substring(prefix);
            try {
                long integer = Long.parseUnsignedLong(digits, 16);
                return negative ? -integer : integer;
            } catch (NumberFormatException ignored) {
                return Double.parseDouble(value);
            }
        }
        return Double.parseDouble(value);
    }

    private static boolean isInteger(Number number) {
        if (number instanceof Long) return true;
        double value = number.doubleValue();
        return Double.isFinite(value) && value == Math.rint(value)
                && value >= Long.MIN_VALUE && value < 0x1.0p63;
    }

    private static long integerValue(Number number) {
        if (!isInteger(number)) throw new ScriptException("number has no integer representation");
        return number.longValue();
    }

    private static long integerValue(Object value) {
        if (value instanceof Number number) return integerValue(number);
        throw new ScriptException("number has no integer representation");
    }

    private static Object normalizeLuaNumber(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer || value instanceof Long) {
            return value instanceof Long ? value : ((Number) value).longValue();
        }
        if (value instanceof Float) return ((Number) value).doubleValue();
        return value;
    }

    private static List<Object> normalizeLuaValues(List<Object> values) {
        List<Object> normalized = null;
        for (int index = 0; index < values.size(); index++) {
            Object value = values.get(index);
            Object normalizedValue = normalizeLuaNumber(value);
            if (normalized == null && normalizedValue != value) {
                normalized = new ArrayList<>(values.size());
                normalized.addAll(values.subList(0, index));
            }
            if (normalized != null) normalized.add(normalizedValue);
        }
        return normalized == null ? values : normalized;
    }

    private static Object numericBinary(String operator, Number left, Number right) {
        if (operator.equals("&") || operator.equals("|") || operator.equals("~")
                || operator.equals("<<") || operator.equals(">>")) {
            long first = integerValue(left);
            long second = integerValue(right);
            return switch (operator) {
                case "&" -> first & second;
                case "|" -> first | second;
                case "~" -> first ^ second;
                case "<<" -> shiftLeft(first, second);
                case ">>" -> shiftRight(first, second);
                default -> throw new ScriptException("unknown operator " + operator);
            };
        }
        if (left instanceof Long first && right instanceof Long second) {
            return switch (operator) {
                case "+" -> first + second;
                case "-" -> first - second;
                case "*" -> first * second;
                case "//" -> {
                    if (second == 0) throw new ScriptException("attempt to divide by zero");
                    yield Math.floorDiv(first, second);
                }
                case "%" -> {
                    if (second == 0) throw new ScriptException("attempt to divide by zero");
                    yield Math.floorMod(first, second);
                }
                case "/" -> (double) first / second;
                case "^" -> Math.pow(first, second);
                default -> throw new ScriptException("unknown operator " + operator);
            };
        }
        double first = left.doubleValue();
        double second = right.doubleValue();
        return switch (operator) {
            case "+" -> first + second;
            case "-" -> first - second;
            case "*" -> first * second;
            case "/" -> first / second;
            case "//" -> Math.floor(first / second);
            case "%" -> {
                if (second == 0.0) throw new ScriptException("attempt to divide by zero");
                yield luaModulo(first, second);
            }
            case "^" -> Math.pow(first, second);
            default -> throw new ScriptException("unknown operator " + operator);
        };
    }

    private static long shiftLeft(long value, long amount) {
        if (amount < 0) return shiftRight(value, amount == Long.MIN_VALUE ? Long.MAX_VALUE : -amount);
        return amount >= Long.SIZE ? 0 : value << (int) amount;
    }

    private static long shiftRight(long value, long amount) {
        if (amount < 0) return shiftLeft(value, amount == Long.MIN_VALUE ? Long.MAX_VALUE : -amount);
        return amount >= Long.SIZE ? 0 : value >>> (int) amount;
    }

    private static boolean truthy(Object value) {
        value = firstValue(value);
        return value != null && !Boolean.FALSE.equals(value);
    }

    private static String typeName(Object value) {
        value = firstValue(value);
        if (value == null) return "nil";
        if (value instanceof Boolean) return "boolean";
        if (value instanceof Number) return "number";
        if (value instanceof String) return "string";
        if (value instanceof AstraScriptBaseTable) return "table";
        if (value instanceof CallableValue) return "function";
        return "userdata";
    }

    private static String string(Object value) {
        value = firstValue(value);
        if (value == null) return "nil";
        if (value instanceof Boolean bool) return bool ? "true" : "false";
        if (value instanceof Long number) return Long.toString(number);
        if (value instanceof Double number) {
            String text = number.toString();
            return Double.isFinite(number) && number == Math.rint(number) && !text.contains("E")
                    ? text + ".0" : text;
        }
        if (value instanceof AstraScriptBaseTable) return "table";
        if (value instanceof NativeFunction function) return "function " + function.name;
        if (value instanceof CallableValue) return "function";
        return String.valueOf(value);
    }

    private static Object member(Object target, Object key) {
        target = firstValue(target);
        key = firstValue(key);
        if (target instanceof AstraScriptBaseTable table) return table.get(key);
        if (target instanceof String text && "length".equals(key)) {
            return (long) text.getBytes(StandardCharsets.UTF_8).length;
        }
        throw new ScriptException("attempt to index a " + typeName(target) + " value");
    }

    private static void setMember(Object target, Object key, Object value) {
        target = firstValue(target);
        key = firstValue(key);
        value = firstValue(value);
        if (target instanceof AstraScriptBaseTable table) {
            table.put(key, value);
            return;
        }
        throw new ScriptException("attempt to index a " + typeName(target) + " value");
    }

    private interface CallableValue extends AstraScriptFunctionValue {
        Object call(Runtime runtime, List<Object> arguments);
    }

    private static final class NativeFunction implements CallableValue {
        private final String name;
        private final NativeInvoker invoker;
        private final List<AstraScriptType> parameterTypes;
        private final AstraScriptType varargType;
        private final List<AstraScriptType> returnTypes;
        private final Object boundReceiver;

        private NativeFunction(String name, NativeInvoker invoker) {
            this(name, invoker, null, null, null, null);
        }

        private NativeFunction(String name, NativeInvoker invoker, List<AstraScriptType> returnTypes) {
            this(name, invoker, null, null, returnTypes, null);
        }

        private NativeFunction(String name, NativeInvoker invoker, List<AstraScriptType> returnTypes,
                               Object boundReceiver) {
            this(name, invoker, null, null, returnTypes, boundReceiver);
        }

        private NativeFunction(String name, NativeInvoker invoker, List<AstraScriptType> parameterTypes,
                               AstraScriptType varargType, List<AstraScriptType> returnTypes, Object boundReceiver) {
            this.name = name;
            this.invoker = invoker;
            this.parameterTypes = parameterTypes == null ? null : List.copyOf(parameterTypes);
            this.varargType = varargType;
            this.returnTypes = returnTypes == null ? null : List.copyOf(returnTypes);
            this.boundReceiver = boundReceiver;
        }

        @Override
        public List<AstraScriptType> returnTypes() {
            return returnTypes;
        }

        @Override
        public List<AstraScriptType> parameterTypes() {
            return parameterTypes;
        }

        @Override
        public AstraScriptType varargType() {
            return varargType;
        }

        @Override
        public Object call(Runtime runtime, List<Object> arguments) {
            runtime.step();
            try {
                return invoker.invoke(runtime, arguments);
            } catch (IOException exception) {
                throw new ScriptException(exception.getMessage() == null ? "os operation failed" : exception.getMessage());
            }
        }
    }

    @FunctionalInterface
    private interface NativeInvoker {
        Object invoke(Runtime runtime, List<Object> arguments) throws IOException;
    }

    private static final class NextCursor {
        private final long structureRevision;
        private final Iterator<Map.Entry<Object, Object>> entries;
        private Object control;

        private NextCursor(long structureRevision, Iterator<Map.Entry<Object, Object>> entries, Object control) {
            this.structureRevision = structureRevision;
            this.entries = entries;
            this.control = control;
        }
    }

    private static final class ScriptIterator implements CallableValue {
        private final AstraScriptBaseTable table;
        private final List<Object> keys;
        private final boolean arrayOnly;
        private final Object function;
        private final Object state;
        private int keyIndex;
        private long arrayIndex;
        private Object control;

        private ScriptIterator(AstraScriptBaseTable table, boolean arrayOnly) {
            this.table = table;
            keys = arrayOnly ? null : List.copyOf(table.entries().keySet());
            this.arrayOnly = arrayOnly;
            function = null;
            state = null;
            control = null;
        }

        private ScriptIterator(Object function, Object state, Object control) {
            table = null;
            keys = null;
            arrayOnly = false;
            this.function = function;
            this.state = state;
            this.control = control;
        }

        private long allocationBytes() {
            if (table != null && keys != null) return 64L + (long) keys.size() * 24L;
            return 64L;
        }

        private List<Object> nextValues(Runtime runtime) {
            if (table != null) {
                if (arrayOnly) {
                    runtime.step();
                    long key = ++arrayIndex;
                    Object value = table.get(key);
                    return value == null ? null : List.of(key, value);
                }
                while (keyIndex < keys.size()) {
                    Object key = keys.get(keyIndex++);
                    runtime.step();
                    Object value = table.get(key);
                    if (value != null) return List.of(key, value);
                }
                return null;
            }
            Object result = runtime.call(function, java.util.Arrays.asList(state, control));
            if (result instanceof MultiValue values) {
                if (values.values().isEmpty() || values.values().getFirst() == null) return null;
                control = values.values().getFirst();
                return values.values();
            }
            if (result == null) return null;
            control = result;
            return List.of(control);
        }

        @Override
        public Object call(Runtime runtime, List<Object> arguments) {
            if (table != null) {
                Object nextControl = arguments.size() > 1 ? firstValue(arguments.get(1)) : null;
                if (arrayOnly) {
                    arrayIndex = nextControl == null ? 0 : integerValue(nextControl);
                } else if (nextControl == null) {
                    keyIndex = 0;
                } else {
                    int currentIndex = keyIndexOf(nextControl);
                    if (currentIndex < 0) throw new ScriptException("invalid key to iterator");
                    keyIndex = currentIndex + 1;
                }
            } else if (arguments.size() > 1) {
                control = firstValue(arguments.get(1));
            }
            List<Object> values = nextValues(runtime);
            return values == null ? null : new MultiValue(values);
        }

        private int keyIndexOf(Object key) {
            for (int index = 0; index < keys.size(); index++) {
                if (AstraScriptEngine.equal(keys.get(index), key)) return index;
            }
            return -1;
        }
    }

    private record MultiValue(List<Object> values) {
        private MultiValue {
            values = Collections.unmodifiableList(new ArrayList<>(values));
        }
    }

    private static final class Environment {
        private final Environment parent;
        private final Map<String, Object> values = new LinkedHashMap<>();

        private Environment(Environment parent) {
            this.parent = parent;
        }

        private void define(String name, Object value) {
            values.put(name, value);
        }

        private Object get(String name) {
            if (values.containsKey(name)) return values.get(name);
            if (parent != null) return parent.get(name);
            throw new ScriptException("unknown name " + name);
        }

        private void assign(String name, Object value) {
            if (values.containsKey(name)) {
                values.put(name, value);
            } else if (parent != null) {
                parent.assign(name, value);
            } else {
                values.put(name, value);
            }
        }

    }

    private static final class Runtime {
        private final AstraScriptEngine engine;
        private final Environment globals;
        private final Map<String, Object> loadedModules = new HashMap<>();
        private final Map<String, String> moduleNames = new HashMap<>();
        private final Set<String> loadingModules = new HashSet<>();
        private final IdentityHashMap<AstraScriptBaseTable, Map<Object, Object>> chargedTables = new IdentityHashMap<>();
        private final IdentityHashMap<AstraScriptBaseTable, Long> chargedTableRevisions = new IdentityHashMap<>();
        private final IdentityHashMap<AstraScriptBaseTable, NextCursor> nextCursors = new IdentityHashMap<>();
        private final Set<AstraScriptBaseTable> chargingTables = Collections.newSetFromMap(new IdentityHashMap<>());
        private int remainingInstructions = MAX_INSTRUCTIONS;
        private int callDepth;
        private int requiredModuleCount;
        private int requiredSourceCharacters;
        private int requiredTokenCount;
        private int moduleDepth;
        private int tableIndexDepth;
        private long allocatedBytes;

        private Runtime(AstraScriptEngine engine, Environment globals) {
            this.engine = engine;
            this.globals = globals;
        }

        private void execute(List<Statement> statements) {
            executeBlock(statements, globals);
        }

        private Object requireModule(Object moduleArgument) {
            String name;
            if (moduleArgument instanceof String text) name = text;
            else if (moduleArgument instanceof AstraScriptObject object && typeName(object).equals("file")) {
                name = string(object);
            } else {
                throw new ScriptException("require expects a module name or file");
            }
            String id = moduleNames.get(name);
            if (id != null) return loadedModules.get(id);
            List<AstronauticsAstraApi.RegisteredScriptModule> modules =
                    engine.callOnServer(() -> AstronauticsAstraApi.scriptModulesNamed(name));
            if (modules.size() > 1) throw new ScriptException("ambiguous module " + name);
            if (!modules.isEmpty()) {
                AstronauticsAstraApi.RegisteredScriptModule module = modules.getFirst();
                id = module.id().toString();
                Object namespace = loadedModules.computeIfAbsent(id, ignored -> engine.loadModule(module));
                moduleNames.put(name, id);
                return namespace;
            }
            return requireFileModule(name);
        }

        private Object getRegisteredModule(Object moduleArgument) {
            if (!(moduleArgument instanceof String name)) {
                throw new ScriptException("Modules:GetModule expects a module name");
            }
            String loadedId = moduleNames.get(name);
            if (loadedId != null) return loadedModules.get(loadedId);
            List<AstronauticsAstraApi.RegisteredScriptModule> modules =
                    engine.callOnServer(() -> AstronauticsAstraApi.scriptModulesNamed(name));
            if (modules.isEmpty()) throw new ScriptException("no registered module named " + name);
            if (modules.size() > 1) throw new ScriptException("ambiguous module " + name);
            AstronauticsAstraApi.RegisteredScriptModule module = modules.getFirst();
            String id = module.id().toString();
            Object namespace = loadedModules.computeIfAbsent(id, ignored -> engine.loadModule(module));
            moduleNames.put(name, id);
            moduleNames.put(id, id);
            moduleNames.put(module.id().getPath(), id);
            return namespace;
        }

        private Object requireFileModule(String name) {
            if (requiredModuleCount >= MAX_REQUIRED_MODULES) {
                throw new ScriptException("required module limit reached");
            }
            if (moduleDepth >= MAX_CALL_DEPTH) throw new ScriptException("module nesting limit reached");
            String filePath = name.endsWith(".lua") ? name : name + ".lua";
            String normalizedPath;
            try {
                normalizedPath = engine.commandContext.storage().normalizePath(filePath, engine.workingDirectory);
                Object cached = loadedModules.get(normalizedPath);
                if (cached != null) return cached;
                if (!loadingModules.add(normalizedPath)) {
                    throw new ScriptException("circular require for " + normalizedPath);
                }
            } catch (IOException exception) {
                throw new ScriptException(exception.getMessage() == null ? "could not load module" : exception.getMessage());
            }
            String source;
            try {
                source = engine.commandContext.storage().readText(normalizedPath, "/");
            } catch (IOException exception) {
                loadingModules.remove(normalizedPath);
                throw new ScriptException(exception.getMessage() == null ? "could not load module" : exception.getMessage());
            }
            if (source.length() > MAX_SCRIPT_SOURCE_CHARACTERS) {
                loadingModules.remove(normalizedPath);
                throw new ScriptException("required module exceeds 256 KiB");
            }
            if (requiredSourceCharacters + source.length() > MAX_REQUIRED_SOURCE_CHARACTERS) {
                loadingModules.remove(normalizedPath);
                throw new ScriptException("required module source limit reached");
            }
            moduleDepth++;
            requiredSourceCharacters += source.length();
            try {
                CompiledScript program = compileScript(source);
                if (requiredTokenCount + program.tokenCount() > MAX_REQUIRED_TOKENS) {
                    throw new ScriptException("required module token limit reached");
                }
                requiredTokenCount += program.tokenCount();
                chargeBytes((long) source.length() * Character.BYTES + (long) program.tokenCount() * 48L);
                Object exports = executeModule(program.statements(), new Environment(globals));
                if (exports == null) exports = Boolean.TRUE;
                loadedModules.put(normalizedPath, exports);
                requiredModuleCount++;
                return exports;
            } catch (IllegalArgumentException exception) {
                throw new ScriptException(exception.getMessage() == null
                        ? "invalid required module" : exception.getMessage());
            } finally {
                moduleDepth--;
                loadingModules.remove(normalizedPath);
            }
        }

        private Object executeModule(List<Statement> statements, Environment environment) {
            try {
                executeBlock(statements, environment);
                return null;
            } catch (ReturnSignal signal) {
                Object value = expressionValue(signal.values.values());
                return value instanceof MultiValue multiValue && multiValue.values().isEmpty() ? null : value;
            }
        }

        private Object member(Object target, Object key) {
            Object value;
            if (target instanceof AstraScriptObject object) {
                value = key instanceof String name
                        ? normalizeLuaNumber(engine.callOnServer(() -> object.getMember(name))) : null;
                if (value == null) {
                    Object index = metamethod(object, "__index");
                    if (index != null) return indexMember(target, key, index);
                }
            } else if (target instanceof AstraScriptBaseTable table) {
                value = table.get(key);
                if (value == null) {
                    Object index = metamethod(table, "__index");
                    if (index != null) return indexMember(target, key, index);
                }
            } else {
                value = AstraScriptEngine.member(target, key);
            }
            if (!(target instanceof AstraScriptObject) || !(value instanceof AstraScriptNativeFunction function)) {
                return value;
            }
            return new NativeFunction(typeName(target) + "." + key,
                    (runtime, values) -> engine.callOnServer(() ->
                            function.invoke(engine.executionContext(), values)), function.parameterTypes(),
                    function.varargType(), function.returnTypes(), target);
        }

        private Object indexMember(Object target, Object key, Object index) {
            if (index instanceof AstraScriptBaseTable || index instanceof AstraScriptObject) {
                if (++tableIndexDepth > MAX_CALL_DEPTH) {
                    tableIndexDepth--;
                    throw new ScriptException("metamethod index chain is too deep");
                }
                try {
                    return member(index, key);
                } finally {
                    tableIndexDepth--;
                }
            }
            return firstValue(call(index, java.util.Arrays.asList(target, key)));
        }

        private void setMember(Object target, Object key, Object value) {
            if (target instanceof AstraScriptBaseTable && key == null) {
                throw new ScriptException("table index cannot be nil");
            }
            if (target instanceof AstraScriptObject object) {
                if (key instanceof String name && engine.callOnServer(() -> object.hasMember(name))) {
                    engine.callOnServer(() -> {
                        object.setMember(name, value);
                        return null;
                    });
                    return;
                }
                Object newIndex = metamethod(object, "__newindex");
                if (newIndex != null) {
                    writeIndex(target, key, value, newIndex);
                    return;
                }
                if (key instanceof String name) {
                    engine.callOnServer(() -> {
                        object.setMember(name, value);
                        return null;
                    });
                } else throw new ScriptException("attempt to index a " + typeName(target) + " value");
                return;
            }
            if (target instanceof AstraScriptBaseTable table && table.get(key) == null) {
                Object newIndex = metamethod(table, "__newindex");
                if (newIndex != null) {
                    writeIndex(target, key, value, newIndex);
                    return;
                }
            }
            AstraScriptEngine.setMember(target, key, value);
            if (target instanceof AstraScriptBaseTable && value != null) {
                chargeValue(target);
            }
        }

        private void writeIndex(Object target, Object key, Object value, Object newIndex) {
            if (newIndex instanceof AstraScriptBaseTable || newIndex instanceof AstraScriptObject) {
                if (++tableIndexDepth > MAX_CALL_DEPTH) {
                    tableIndexDepth--;
                    throw new ScriptException("metamethod newindex chain is too deep");
                }
                try {
                    setMember(newIndex, key, value);
                } finally {
                    tableIndexDepth--;
                }
                return;
            }
            call(newIndex, java.util.Arrays.asList(target, key, value));
        }

        private Object metamethod(Object value, String name) {
            AstraScriptBaseTable metatable;
            if (value instanceof AstraScriptBaseTable table) metatable = table.metatable();
            else if (value instanceof AstraScriptObject object) {
                metatable = engine.callOnServer(object::scriptMetatable);
            } else return null;
            return metatable == null ? null : metatable.get(name);
        }

        private Object getMetatable(Object value) {
            AstraScriptBaseTable metatable;
            if (value instanceof AstraScriptBaseTable table) metatable = table.metatable();
            else if (value instanceof AstraScriptObject object) metatable = engine.callOnServer(object::scriptMetatable);
            else return null;
            if (metatable == null) return null;
            Object protection = metatable.get("__metatable");
            return protection == null ? metatable : protection;
        }

        private AstraScriptBaseTable setMetatable(Object value, Object metatableValue) {
            if (!(value instanceof AstraScriptBaseTable table)) {
                throw new ScriptException("setmetatable expects a table");
            }
            if (table.metatable() != null && table.metatable().get("__metatable") != null) {
                throw new ScriptException("cannot change a protected metatable");
            }
            if (metatableValue != null && !(metatableValue instanceof AstraScriptBaseTable)) {
                throw new ScriptException("metatable must be a table or nil");
            }
            table.setMetatable((AstraScriptBaseTable) metatableValue);
            chargeValue(table);
            return table;
        }

        private String typeName(Object value) {
            if (value instanceof AstraScriptObject object) return engine.callOnServer(object::typeName);
            return AstraScriptEngine.typeName(value);
        }

        private String luaTypeName(Object value) {
            if (value instanceof AstraScriptObject) return "userdata";
            return AstraScriptEngine.typeName(value);
        }

        private String string(Object value) {
            if (value instanceof AstraScriptBaseTable || value instanceof AstraScriptObject) {
                Object toString = metamethod(value, "__tostring");
                if (toString != null) {
                    Object result = firstValue(call(toString, List.of(value)));
                    if (result instanceof String text) return text;
                    throw new ScriptException("__tostring must return a string");
                }
            }
            if (value instanceof AstraScriptObject object) return engine.callOnServer(object::stringValue);
            return AstraScriptEngine.string(value);
        }

        private Object length(Object value) {
            if (value instanceof String text) return (long) text.getBytes(StandardCharsets.UTF_8).length;
            if (value instanceof AstraScriptBaseTable table) {
                Object length = metamethod(table, "__len");
                if (length != null) return firstValue(call(length, List.of(table, table)));
                return (long) table.arrayLength();
            }
            if (value instanceof AstraScriptObject) {
                Object length = metamethod(value, "__len");
                if (length != null) return firstValue(call(length, List.of(value, value)));
            }
            throw new ScriptException("length expects a string or table");
        }

        private MultiValue iterator(Object value, boolean arrayOnly) {
            value = firstValue(value);
            if (!(value instanceof AstraScriptBaseTable table)) throw new ScriptException("expected a table");
            Object customIterator = metamethod(table, arrayOnly ? "__ipairs" : "__pairs");
            if (customIterator != null) {
                Object result = call(customIterator, List.of(table));
                List<Object> values = result instanceof MultiValue multiValue
                        ? multiValue.values() : Collections.singletonList(result);
                Object iterator = values.isEmpty() ? null : values.get(0);
                if (iterator instanceof AstraScriptBaseTable resultTable
                        && metamethod(resultTable, "__call") == null) {
                    return iteratorValues(new ScriptIterator(resultTable, false), resultTable,
                            values.size() > 2 ? values.get(2) : null);
                }
                return new MultiValue(values.subList(0, Math.min(3, values.size())));
            }
            return iteratorValues(new ScriptIterator(table, arrayOnly), table, arrayOnly ? 0L : null);
        }

        private Object next(Object value, Object control) {
            if (!(value instanceof AstraScriptBaseTable table)) {
                throw new ScriptException("next expects a table");
            }
            NextCursor cursor = nextCursors.get(table);
            if (control == null || cursor == null || cursor.structureRevision != table.structureRevision()
                    || !AstraScriptEngine.equal(cursor.control, control)) {
                Iterator<Map.Entry<Object, Object>> entries = table.entries().entrySet().iterator();
                boolean foundControl = control == null;
                while (entries.hasNext()) {
                    Map.Entry<Object, Object> entry = entries.next();
                    if (foundControl) {
                        cursor = new NextCursor(table.structureRevision(), entries, entry.getKey());
                        nextCursors.put(table, cursor);
                        chargeBytes(64L);
                        return new MultiValue(java.util.Arrays.asList(entry.getKey(), entry.getValue()));
                    }
                    if (AstraScriptEngine.equal(entry.getKey(), control)) foundControl = true;
                }
                if (!foundControl) throw new ScriptException("invalid key to 'next'");
                nextCursors.put(table, new NextCursor(table.structureRevision(), entries, control));
                chargeBytes(64L);
                return null;
            }
            if (cursor.entries.hasNext()) {
                Map.Entry<Object, Object> entry = cursor.entries.next();
                cursor.control = entry.getKey();
                return new MultiValue(java.util.Arrays.asList(entry.getKey(), entry.getValue()));
            }
            return null;
        }

        private MultiValue iteratorValues(CallableValue iterator, Object state, Object control) {
            return new MultiValue(java.util.Arrays.asList(iterator, state, control));
        }

        private Object unaryMinus(Object value) {
            if (value instanceof Long number) return -number;
            if (value instanceof Number number) return -number.doubleValue();
            if (value instanceof AstraScriptBaseTable || value instanceof AstraScriptObject) {
                Object unaryMethod = metamethod(value, "__unm");
                if (unaryMethod != null) return firstValue(call(unaryMethod, List.of(value, value)));
            }
            throw new ScriptException("number expected");
        }

        private Object bitwiseNot(Object value) {
            if (value instanceof AstraScriptBaseTable || value instanceof AstraScriptObject) {
                Object unaryMethod = metamethod(value, "__bnot");
                if (unaryMethod != null) return firstValue(call(unaryMethod, List.of(value, value)));
            }
            return ~integerValue(value);
        }

        private Object binary(String operator, Object first, Object second) {
            if (operator.equals("==")) return equal(first, second);
            if (operator.equals("~=")) return !equal(first, second);
            if (operator.equals("<") || operator.equals("<=") || operator.equals(">")
                    || operator.equals(">=")) return compare(operator, first, second);
            if (first instanceof Number left && second instanceof Number right) {
                return numericBinary(operator, left, right);
            }
            if (operator.equals("..") && (first instanceof String || first instanceof Number)
                    && (second instanceof String || second instanceof Number)) {
                return boundedString(string(first) + string(second));
            }
            String metamethodName = switch (operator) {
                case "+" -> "__add";
                case "-" -> "__sub";
                case "*" -> "__mul";
                case "/" -> "__div";
                case "//" -> "__idiv";
                case "%" -> "__mod";
                case "^" -> "__pow";
                case "&" -> "__band";
                case "|" -> "__bor";
                case "~" -> "__bxor";
                case "<<" -> "__shl";
                case ">>" -> "__shr";
                case ".." -> "__concat";
                default -> null;
            };
            if (metamethodName != null) {
                Object function = metamethod(first, metamethodName);
                if (function == null) function = metamethod(second, metamethodName);
                if (function != null) {
                    return firstValue(call(function, java.util.Arrays.asList(first, second)));
                }
            }
            if (operator.equals("..")) {
                throw new ScriptException("attempt to concatenate " + typeName(first)
                        + " with " + typeName(second));
            }
            return AstraScriptEngine.binary(operator, first, second, this);
        }

        private boolean equal(Object first, Object second) {
            if ((first instanceof AstraScriptBaseTable || first instanceof AstraScriptObject)
                    && (second instanceof AstraScriptBaseTable || second instanceof AstraScriptObject)) {
                if (first == second) return true;
                Object leftMethod = metamethod(first, "__eq");
                Object rightMethod = metamethod(second, "__eq");
                if (leftMethod != null && leftMethod == rightMethod) {
                    Object result = call(leftMethod, List.of(first, second));
                    return truthy(result);
                }
            }
            return AstraScriptEngine.equal(first, second);
        }

        private boolean compare(String operator, Object first, Object second) {
            if (first instanceof String && second instanceof String
                    || first instanceof Number && second instanceof Number) {
                return AstraScriptEngine.compare(first, second, operator);
            }
            boolean reversed = operator.equals(">") || operator.equals(">=");
            String metamethodName = operator.equals("<") || operator.equals(">") ? "__lt" : "__le";
            Object left = reversed ? second : first;
            Object right = reversed ? first : second;
            Object function = metamethod(left, metamethodName);
            if (function == null) function = metamethod(right, metamethodName);
            if (function != null) {
                return truthy(firstValue(call(function, java.util.Arrays.asList(left, right))));
            }
            if (operator.equals("<=")) {
                return !compare("<", second, first);
            }
            if (operator.equals(">=")) return !compare("<", first, second);
            return AstraScriptEngine.compare(first, second, operator);
        }

        private void executeBlock(List<Statement> statements, Environment environment) {
            for (Statement statement : statements) {
                step();
                statement.execute(this, environment);
            }
        }

        private void step() {
            if (Thread.currentThread().isInterrupted()) throw new ScriptException("script interrupted");
            if (--remainingInstructions < 0) throw new ScriptException("script instruction limit reached");
            if ((remainingInstructions & 63) == 0) engine.checkDeadline();
        }

        private void waitTicks(long ticks) {
            engine.waitTicks(ticks);
            remainingInstructions = MAX_INSTRUCTIONS;
            engine.resetOutputBudget();
        }

        private void chargeValue(Object value) {
            chargeValue(value, false);
        }

        private void chargeValue(Object value, boolean inspectNestedTables) {
            if (value instanceof AstraScriptBaseTable table) {
                if (!chargingTables.add(table)) return;
                try {
                    Map<Object, Object> chargedEntries = chargedTables.get(table);
                    Long previousRevision = chargedTableRevisions.get(table);
                    if (chargedEntries != null && previousRevision != null
                            && previousRevision == table.revision() && !inspectNestedTables) return;
                    if (chargedEntries == null) {
                        chargedEntries = new HashMap<>();
                        chargedTables.put(table, chargedEntries);
                        chargeBytes(64L);
                    }
                    for (Map.Entry<Object, Object> entry : table.entries().entrySet()) {
                        Object key = entry.getKey() instanceof AstraScriptObject object
                                ? new IdentityChargeKey(object) : entry.getKey();
                        Object previous = chargedEntries.get(key);
                        if (!chargedEntries.containsKey(key) || !sameChargedValue(previous, entry.getValue())) {
                            chargedEntries.put(key, entry.getValue());
                            chargeBytes(48L);
                            chargeValue(entry.getKey(), inspectNestedTables);
                            chargeValue(entry.getValue(), inspectNestedTables);
                        } else if (entry.getValue() instanceof AstraScriptBaseTable) {
                            chargeValue(entry.getValue(), inspectNestedTables);
                        }
                    }
                    if (table.metatable() != null) chargeValue(table.metatable(), inspectNestedTables);
                    chargedTableRevisions.put(table, table.revision());
                } finally {
                    chargingTables.remove(table);
                }
            } else if (value instanceof ScriptIterator iterator) {
                chargeBytes(iterator.allocationBytes());
                if (iterator.function != null) chargeValue(iterator.function);
                chargeValue(iterator.state);
                chargeValue(iterator.control);
            } else if (value instanceof MultiValue multiValue) {
                chargeBytes(32L + multiValue.values().size() * 8L);
                for (Object item : multiValue.values()) chargeValue(item);
            } else if (value instanceof String text) {
                chargeBytes(40L + (long) text.length() * Character.BYTES);
            } else if (value instanceof ScriptFunction || value instanceof NativeFunction
                    || value instanceof AstraScriptObject) {
                chargeBytes(128L);
            } else {
                chargeBytes(16L);
            }
        }

        private void chargeBytes(long bytes) {
            allocatedBytes += bytes;
            if (allocatedBytes > MAX_ALLOCATED_BYTES) {
                throw new ScriptException("script allocation limit reached");
            }
        }

        private void chargeParserMemory(int sourceCharacters, int tokenCount) {
            chargeBytes((long) sourceCharacters * Character.BYTES + (long) tokenCount * 48L);
        }

        private Object call(Object callable, List<Object> arguments) {
            callable = firstValue(callable);
            List<Object> callArguments = arguments;
            int callDispatchDepth = 0;
            while (!(callable instanceof CallableValue)) {
                if (callDepth + callDispatchDepth >= MAX_CALL_DEPTH) {
                    throw new ScriptException("script call depth limit reached");
                }
                Object callMethod = metamethod(callable, "__call");
                if (callMethod == null) {
                    throw new ScriptException("attempt to call a " + typeName(callable) + " value");
                }
                chargeBytes(24L + (long) (callArguments.size() + 1) * Long.BYTES);
                List<Object> nestedArguments = new ArrayList<>(callArguments.size() + 1);
                nestedArguments.add(callable);
                nestedArguments.addAll(callArguments);
                callArguments = nestedArguments;
                callable = firstValue(callMethod);
                callDispatchDepth++;
            }
            CallableValue function = (CallableValue) callable;
            if (callDepth + callDispatchDepth >= MAX_CALL_DEPTH) {
                throw new ScriptException("script call depth limit reached");
            }
            callDepth += callDispatchDepth + 1;
            try {
                validateArguments(function, callArguments);
                Object result = function.call(this, callArguments);
                boolean inspectNestedTables = function instanceof NativeFunction;
                for (Object argument : callArguments) chargeValue(argument, inspectNestedTables);
                if (result instanceof AstraScriptValues values) {
                    result = new MultiValue(normalizeLuaValues(values.values()));
                } else if (result instanceof MultiValue multiValue) {
                    List<Object> normalized = normalizeLuaValues(multiValue.values());
                    if (normalized != multiValue.values()) result = new MultiValue(normalized);
                } else {
                    result = normalizeLuaNumber(result);
                }
                if (function instanceof NativeFunction nativeFunction && nativeFunction.returnTypes != null) {
                    validateReturns("native function " + nativeFunction.name, result, nativeFunction.returnTypes);
                } else if (function instanceof ScriptFunction scriptFunction
                        && scriptFunction.returnTypes != null) {
                    validateReturns("script function", result, scriptFunction.returnTypes);
                }
                chargeValue(result, inspectNestedTables);
                return result;
            } finally {
                callDepth -= callDispatchDepth + 1;
            }
        }

        private void validateArguments(CallableValue function, List<Object> arguments) {
            List<AstraScriptType> parameterTypes = function.parameterTypes();
            if (parameterTypes != null) {
                for (int index = 0; index < parameterTypes.size(); index++) {
                    Object value = index < arguments.size() ? arguments.get(index) : null;
                    AstraScriptType expected = parameterTypes.get(index);
                    if (!expected.accepts(value)) {
                        throw new ScriptException("argument " + (index + 1) + " has type " + typeName(value)
                                + " expected " + expected);
                    }
                }
            }
            AstraScriptType varargType = function.varargType();
            if (varargType != null) {
                for (int index = parameterTypes == null ? 0 : parameterTypes.size(); index < arguments.size(); index++) {
                    Object value = arguments.get(index);
                    if (!varargType.accepts(value)) {
                        throw new ScriptException("argument " + (index + 1) + " has type " + typeName(value)
                                + " expected " + varargType);
                    }
                }
            }
        }

        private void validateReturns(String functionName, Object result, List<AstraScriptType> returnTypes) {
            List<Object> returned = result instanceof MultiValue multiValue
                    ? multiValue.values() : Collections.singletonList(result);
            if (returned.size() != returnTypes.size()) {
                throw new ScriptException(functionName + " returned " + returned.size()
                        + " values but its contract declares " + returnTypes.size());
            }
            for (int index = 0; index < returned.size(); index++) {
                AstraScriptType expected = returnTypes.get(index);
                if (!expected.accepts(returned.get(index))) {
                    throw new ScriptException(functionName + " returned " + typeName(returned.get(index))
                            + " for result " + (index + 1) + " expected " + expected);
                }
            }
        }
    }

    private static final class ScriptFunction implements CallableValue {
        private final List<String> parameters;
        private final List<AstraScriptType> parameterTypes;
        private final boolean varargs;
        private final AstraScriptType varargType;
        private final List<Statement> body;
        private final Environment closure;
        private final List<AstraScriptType> returnTypes;

        private ScriptFunction(List<String> parameters, List<AstraScriptType> parameterTypes,
                               boolean varargs, AstraScriptType varargType, List<Statement> body,
                               Environment closure, List<AstraScriptType> returnTypes) {
            this.parameters = List.copyOf(parameters);
            this.parameterTypes = List.copyOf(parameterTypes);
            this.varargs = varargs;
            this.varargType = varargType;
            this.body = List.copyOf(body);
            this.closure = closure;
            this.returnTypes = returnTypes == null ? null : List.copyOf(returnTypes);
        }

        @Override
        public List<AstraScriptType> returnTypes() {
            return returnTypes;
        }

        @Override
        public List<AstraScriptType> parameterTypes() {
            return parameterTypes;
        }

        @Override
        public AstraScriptType varargType() {
            return varargType;
        }

        @Override
        public Object call(Runtime runtime, List<Object> arguments) {
            Environment local = new Environment(closure);
            for (int index = 0; index < parameters.size(); index++) {
                local.define(parameters.get(index), index < arguments.size() ? arguments.get(index) : null);
            }
            if (varargs) {
                MultiValue values = new MultiValue(arguments.subList(
                        Math.min(parameters.size(), arguments.size()), arguments.size()));
                runtime.chargeValue(values);
                local.define("...", values);
            }
            try {
                runtime.executeBlock(body, local);
                return new MultiValue(List.of());
            } catch (ReturnSignal signal) {
                return expressionValue(signal.values.values());
            } catch (BreakSignal signal) {
                throw new ScriptException("break outside loop");
            }
        }
    }

    private interface Statement {
        void execute(Runtime runtime, Environment environment);
    }

    private interface Expression {
        Object evaluate(Runtime runtime, Environment environment);
    }

    private record LocalStatement(List<String> names, List<Expression> values) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            runtime.step();
            List<Object> evaluated = evaluateAll(values, runtime, environment);
            for (int index = 0; index < names.size(); index++) {
                Object value = index < evaluated.size() ? evaluated.get(index) : null;
                runtime.chargeValue(value);
                environment.define(names.get(index), value);
            }
        }
    }

    private record FunctionStatement(Expression target, String localName, List<String> parameters,
                                     List<AstraScriptType> parameterTypes, boolean varargs,
                                     AstraScriptType varargType, List<Statement> body,
                                     List<AstraScriptType> returnTypes) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            runtime.step();
            ScriptFunction function = new ScriptFunction(parameters, parameterTypes, varargs, varargType,
                    body, environment, returnTypes);
            runtime.chargeValue(function);
            if (localName != null) environment.define(localName, function);
            else assign(target, function, runtime, environment);
        }
    }

    private record AssignmentStatement(List<Expression> targets, List<Expression> values, String compoundOperator)
            implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            runtime.step();
            if (compoundOperator != null) {
                LValue target = resolve(targets.getFirst(), runtime, environment);
                Object currentValue = target.get();
                Object value = values.getFirst().evaluate(runtime, environment);
                Object result = binary(compoundOperator, currentValue, value, runtime);
                runtime.chargeValue(result);
                target.set(result);
                return;
            }
            List<Object> evaluated = evaluateAll(values, runtime, environment);
            for (int index = 0; index < targets.size(); index++) {
                Object value = index < evaluated.size() ? evaluated.get(index) : null;
                runtime.chargeValue(value);
                assign(targets.get(index), value, runtime, environment);
            }
        }
    }

    private record CallStatement(Expression expression) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            runtime.step();
            expression.evaluate(runtime, environment);
        }
    }

    private record IfBranch(Expression condition, List<Statement> body) {}

    private record IfStatement(List<IfBranch> branches, List<Statement> otherwise) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            for (IfBranch branch : branches) {
                runtime.step();
                if (truthy(branch.condition().evaluate(runtime, environment))) {
                    runtime.executeBlock(branch.body(), new Environment(environment));
                    return;
                }
            }
            if (otherwise != null) runtime.executeBlock(otherwise, new Environment(environment));
        }
    }

    private record WhileStatement(Expression condition, List<Statement> body) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            while (truthy(condition.evaluate(runtime, environment))) {
                runtime.step();
                try {
                    runtime.executeBlock(body, new Environment(environment));
                } catch (BreakSignal signal) {
                    return;
                }
            }
        }
    }

    private record RepeatUntilStatement(List<Statement> body, Expression condition) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            do {
                runtime.step();
                Environment iteration = new Environment(environment);
                try {
                    runtime.executeBlock(body, iteration);
                } catch (BreakSignal signal) {
                    return;
                }
                if (truthy(condition.evaluate(runtime, iteration))) return;
            } while (true);
        }
    }

    private record DoStatement(List<Statement> body) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            runtime.executeBlock(body, new Environment(environment));
        }
    }

    private record NumericForStatement(String name, Expression start, Expression end, Expression step,
                                       List<Statement> body) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            Object startValue = firstValue(start.evaluate(runtime, environment));
            Object endValue = firstValue(end.evaluate(runtime, environment));
            Object stepValue = step == null ? 1L : firstValue(step.evaluate(runtime, environment));
            if (!(startValue instanceof Number first) || !(endValue instanceof Number last)
                    || !(stepValue instanceof Number increment)) {
                throw new ScriptException("numeric for loop expects numbers");
            }
            if (first instanceof Long && last instanceof Long && increment instanceof Long) {
                executeInteger(runtime, environment, first.longValue(), last.longValue(), increment.longValue());
                return;
            }
            double firstNumber = first.doubleValue();
            double lastNumber = last.doubleValue();
            double incrementNumber = increment.doubleValue();
            if (incrementNumber == 0.0 || !Double.isFinite(incrementNumber)) {
                throw new ScriptException("invalid for loop step");
            }
            Environment loop = new Environment(environment);
            for (double index = firstNumber;
                 incrementNumber > 0 ? index <= lastNumber : index >= lastNumber;
                 index += incrementNumber) {
                runtime.step();
                loop.define(name, index);
                try {
                    runtime.executeBlock(body, new Environment(loop));
                } catch (BreakSignal signal) {
                    return;
                }
                double next = index + incrementNumber;
                if (!Double.isFinite(next) || next == index) break;
            }
        }

        private void executeInteger(Runtime runtime, Environment environment, long first, long last, long increment) {
            if (increment == 0) throw new ScriptException("invalid for loop step");
            Environment loop = new Environment(environment);
            long index = first;
            while (increment > 0 ? index <= last : index >= last) {
                runtime.step();
                loop.define(name, index);
                try {
                    runtime.executeBlock(body, new Environment(loop));
                } catch (BreakSignal signal) {
                    return;
                }
                try {
                    index = Math.addExact(index, increment);
                } catch (ArithmeticException overflow) {
                    return;
                }
            }
        }
    }

    private record GenericForStatement(List<String> names, List<Expression> iterators, List<Statement> body)
            implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            List<Object> values = evaluateAll(iterators, runtime, environment);
            if (values.isEmpty()) throw new ScriptException("for loop expects an iterator");
            Object value = values.getFirst();
            Object state = values.size() > 1 ? values.get(1) : null;
            Object control = values.size() > 2 ? values.get(2) : null;
            ScriptIterator scriptIterator;
            if (value instanceof AstraScriptBaseTable table && runtime.metamethod(table, "__call") == null) {
                scriptIterator = new ScriptIterator(table, false);
            } else {
                scriptIterator = new ScriptIterator(value, state, control);
            }
            Environment loop = new Environment(environment);
            while (true) {
                List<Object> nextValues = scriptIterator.nextValues(runtime);
                if (nextValues == null) return;
                runtime.step();
                for (int index = 0; index < names.size(); index++) {
                    loop.define(names.get(index), index < nextValues.size() ? nextValues.get(index) : null);
                }
                try {
                    runtime.executeBlock(body, new Environment(loop));
                } catch (BreakSignal signal) {
                    return;
                }
            }
        }
    }

    private record ReturnStatement(List<Expression> values) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            throw new ReturnSignal(evaluateAll(values, runtime, environment));
        }
    }

    private record BreakStatement() implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            throw new BreakSignal();
        }
    }

    private record EmptyStatement() implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            runtime.step();
        }
    }

    private record LiteralExpression(Object value) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            return value;
        }
    }

    private record VariableExpression(String name) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            return environment.get(name);
        }
    }

    private record VarargExpression() implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            return environment.get("...");
        }
    }

    private record UnaryExpression(String operator, Expression operand) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            Object value = firstValue(operand.evaluate(runtime, environment));
            return switch (operator) {
                case "not" -> !truthy(value);
                case "-" -> runtime.unaryMinus(value);
                case "~" -> runtime.bitwiseNot(value);
                case "#" -> runtime.length(value);
                default -> throw new ScriptException("unknown unary operator " + operator);
            };
        }
    }

    private record BinaryExpression(String operator, Expression left, Expression right) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            Object first = firstValue(left.evaluate(runtime, environment));
            if (operator.equals("and")) {
                return truthy(first) ? firstValue(right.evaluate(runtime, environment)) : first;
            }
            if (operator.equals("or")) return truthy(first) ? first : firstValue(right.evaluate(runtime, environment));
            Object second = right.evaluate(runtime, environment);
            return runtime.binary(operator, first, second);
        }
    }

    private static Object binary(String operator, Object first, Object second, Runtime runtime) {
        first = firstValue(first);
        second = firstValue(second);
        return switch (operator) {
            case "+" -> number(first) + number(second);
            case "-" -> number(first) - number(second);
            case "*" -> number(first) * number(second);
            case "/" -> number(first) / number(second);
            case "//" -> Math.floor(number(first) / number(second));
            case "%" -> luaModulo(number(first), number(second));
            case "^" -> Math.pow(number(first), number(second));
            case ".." -> boundedString(runtime.string(first) + runtime.string(second));
            case "==" -> equal(first, second);
            case "~=" -> !equal(first, second);
            case "<" -> compare(first, second, "<");
            case "<=" -> compare(first, second, "<=");
            case ">" -> compare(first, second, ">");
            case ">=" -> compare(first, second, ">=");
            default -> throw new ScriptException("unknown operator " + operator);
        };
    }

    private record MemberExpression(Expression target, Expression key) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            return runtime.member(target.evaluate(runtime, environment), key.evaluate(runtime, environment));
        }
    }

    private record IndexExpression(Expression target, Expression key) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            return runtime.member(target.evaluate(runtime, environment), key.evaluate(runtime, environment));
        }
    }

    private record ParenthesizedExpression(Expression expression) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            return firstValue(expression.evaluate(runtime, environment));
        }
    }

    private record CallExpression(Expression function, List<Expression> arguments) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            Object callable = function.evaluate(runtime, environment);
            return runtime.call(callable, evaluateAll(arguments, runtime, environment));
        }
    }

    private record MethodCallExpression(Expression receiver, String method, List<Expression> arguments)
            implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            Object target = firstValue(receiver.evaluate(runtime, environment));
            Object callable = runtime.member(target, method);
            List<Object> values = new ArrayList<>(arguments.size() + 1);
            if (!(callable instanceof NativeFunction function && function.boundReceiver == target)) {
                values.add(target);
            }
            values.addAll(evaluateAll(arguments, runtime, environment));
            return runtime.call(callable, values);
        }
    }

    private record FunctionExpression(List<String> parameters, List<AstraScriptType> parameterTypes,
                                      boolean varargs, AstraScriptType varargType, List<Statement> body,
                                      List<AstraScriptType> returnTypes)
            implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            return new ScriptFunction(parameters, parameterTypes, varargs, varargType,
                    body, environment, returnTypes);
        }
    }

    private record TableExpression(List<TableField> fields) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            AstraScriptTable table = new AstraScriptTable();
            long nextIndex = 1;
            for (int fieldIndex = 0; fieldIndex < fields.size(); fieldIndex++) {
                TableField field = fields.get(fieldIndex);
                runtime.step();
                Object key = field.key() == null ? null : firstValue(field.key().evaluate(runtime, environment));
                Object value = field.value().evaluate(runtime, environment);
                if (field.key() == null && fieldIndex == fields.size() - 1
                        && value instanceof MultiValue multiValue) {
                    for (Object item : multiValue.values()) table.put(nextIndex++, item);
                } else {
                    if (field.key() == null) key = nextIndex++;
                    table.put(key, firstValue(value));
                }
            }
            runtime.chargeValue(table);
            return table;
        }
    }

    private record TableField(Expression key, Expression value) {}

    private static List<Object> evaluateAll(List<Expression> expressions, Runtime runtime, Environment environment) {
        List<Object> values = new ArrayList<>(expressions.size());
        for (int index = 0; index < expressions.size(); index++) {
            Object value = expressions.get(index).evaluate(runtime, environment);
            if (index == expressions.size() - 1 && value instanceof MultiValue multiValue) {
                values.addAll(multiValue.values());
            } else {
                values.add(firstValue(value));
            }
        }
        return values;
    }

    private static void assign(Expression target, Object value, Runtime runtime, Environment environment) {
        if (target instanceof VariableExpression variable) {
            environment.assign(variable.name(), value);
        } else if (target instanceof MemberExpression member) {
            runtime.setMember(member.target().evaluate(runtime, environment),
                    member.key().evaluate(runtime, environment), value);
        } else if (target instanceof IndexExpression index) {
            runtime.setMember(index.target().evaluate(runtime, environment),
                    index.key().evaluate(runtime, environment), value);
        } else {
            throw new ScriptException("invalid assignment target");
        }
    }

    private static LValue resolve(Expression target, Runtime runtime, Environment environment) {
        if (target instanceof VariableExpression variable) {
            return new LValue() {
                @Override
                public Object get() {
                    return environment.get(variable.name());
                }

                @Override
                public void set(Object value) {
                    environment.assign(variable.name(), value);
                }
            };
        }
        if (target instanceof MemberExpression member) {
            Object object = member.target().evaluate(runtime, environment);
            Object key = member.key().evaluate(runtime, environment);
            return indexedValue(object, key, runtime);
        }
        if (target instanceof IndexExpression index) {
            Object object = index.target().evaluate(runtime, environment);
            Object key = index.key().evaluate(runtime, environment);
            return indexedValue(object, key, runtime);
        }
        throw new ScriptException("invalid assignment target");
    }

    private static LValue indexedValue(Object object, Object key, Runtime runtime) {
        return new LValue() {
            @Override
            public Object get() {
                return runtime.member(object, key);
            }

            @Override
            public void set(Object value) {
                runtime.setMember(object, key, value);
            }
        };
    }

    private interface LValue {
        Object get();

        void set(Object value);
    }

    private static boolean compare(Object first, Object second, String operator) {
        first = firstValue(first);
        second = firstValue(second);
        if (first instanceof Number left && second instanceof Number right) {
            if (left instanceof Double leftNumber && leftNumber.isNaN()
                    || right instanceof Double rightNumber && rightNumber.isNaN()) return false;
            int order = compareNumbers(left, right);
            return switch (operator) {
                case "<" -> order < 0;
                case "<=" -> order <= 0;
                case ">" -> order > 0;
                case ">=" -> order >= 0;
                default -> throw new ScriptException("unknown comparison " + operator);
            };
        }
        if (first instanceof String left && second instanceof String right) {
            int order = compareStrings(left, right);
            return switch (operator) {
                case "<" -> order < 0;
                case "<=" -> order <= 0;
                case ">" -> order > 0;
                case ">=" -> order >= 0;
                default -> throw new ScriptException("unknown comparison " + operator);
            };
        }
        throw new ScriptException("comparison expects two numbers or two strings");
    }

    private static int compareNumbers(Number first, Number second) {
        if (first instanceof Long left && second instanceof Long right) return Long.compare(left, right);
        if (first instanceof Long left && second instanceof Double right) return compareLongToDouble(left, right);
        if (first instanceof Double left && second instanceof Long right) return -compareLongToDouble(right, left);
        return Double.compare(first.doubleValue(), second.doubleValue());
    }

    private static int compareLongToDouble(long integer, double floating) {
        if (floating < -0x1.0p63) return 1;
        if (floating >= 0x1.0p63) return -1;
        long truncated = (long) floating;
        int order = Long.compare(integer, truncated);
        if (order != 0) return order;
        double truncatedAsDouble = (double) truncated;
        if (floating > truncatedAsDouble) return -1;
        if (floating < truncatedAsDouble) return 1;
        return 0;
    }

    private static int compareStrings(String first, String second) {
        int leftIndex = 0;
        int rightIndex = 0;
        while (leftIndex < first.length() && rightIndex < second.length()) {
            int order = Integer.compare(first.codePointAt(leftIndex), second.codePointAt(rightIndex));
            if (order != 0) return order;
            leftIndex += Character.charCount(first.codePointAt(leftIndex));
            rightIndex += Character.charCount(second.codePointAt(rightIndex));
        }
        return Integer.compare(first.length() - leftIndex, second.length() - rightIndex);
    }

    private static double luaModulo(double value, double modulus) {
        double remainder = value % modulus;
        if (remainder != 0.0 && (remainder < 0.0) != (modulus < 0.0)) remainder += modulus;
        return remainder;
    }

    private static boolean equal(Object first, Object second) {
        if (first instanceof AstraScriptObject || second instanceof AstraScriptObject) return first == second;
        if (first instanceof Number left && second instanceof Number right) {
            if (left instanceof Double leftNumber && leftNumber.isNaN()
                    || right instanceof Double rightNumber && rightNumber.isNaN()) return false;
            return compareNumbers(left, right) == 0;
        }
        return Objects.equals(first, second);
    }

    private static boolean sameChargedValue(Object first, Object second) {
        if (first == second) return true;
        if (first instanceof Number left && second instanceof Number right) {
            return !Double.isNaN(left.doubleValue()) && !Double.isNaN(right.doubleValue())
                    && compareNumbers(left, right) == 0;
        }
        if (first instanceof String || first instanceof Boolean) return first.equals(second);
        return false;
    }

    private static final class IdentityChargeKey {
        private final AstraScriptObject value;

        private IdentityChargeKey(AstraScriptObject value) {
            this.value = value;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof IdentityChargeKey key && key.value == value;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(value);
        }
    }

    private static String boundedString(String value) {
        if (value.length() > MAX_STRING_CHARACTERS) throw new ScriptException("string is too large");
        return value;
    }

    private static final class ReturnSignal extends RuntimeException {
        private final MultiValue values;

        private ReturnSignal(List<Object> values) {
            super(null, null, false, false);
            this.values = new MultiValue(values);
        }
    }

    private static final class BreakSignal extends RuntimeException {
        private BreakSignal() {
            super(null, null, false, false);
        }
    }

    private static final class ScriptException extends RuntimeException {
        private ScriptException(String message) {
            super(message);
        }
    }

    private record Token(String text, int line, int column) {}

    private static final class Parser {
        private final List<Token> tokens;
        private int current;
        private int blockDepth;
        private int expressionDepth;
        private int binaryDepth;
        private int unaryDepth;
        private int typeDepth;
        private final List<Boolean> varargFunctionStack = new ArrayList<>();

        private record FunctionParameters(List<String> names, List<AstraScriptType> types,
                                          boolean varargs, AstraScriptType varargType) {}

        private Parser(String source) {
            tokens = tokenize(source);
        }

        private List<Statement> parse() {
            List<Statement> statements = parseBlock("<eof>");
            consume("<eof>", "expected end of file");
            return statements;
        }

        private List<Statement> parseBlock(String... endings) {
            if (++blockDepth > 128) throw error(peek(), "block nesting limit reached");
            try {
                List<Statement> statements = new ArrayList<>();
                while (!atEnd() && !matchesAny(endings)) statements.add(parseStatement());
                return statements;
            } finally {
                blockDepth--;
            }
        }

        private Statement parseStatement() {
            if (match("local")) return parseLocal();
            if (match("function")) return parseFunction(false);
            if (match("if")) return parseIf();
            if (match("while")) return parseWhile();
            if (match("for")) return parseFor();
            if (match("repeat")) {
                List<Statement> body = parseBlock("until");
                consume("until", "expected until after repeat body");
                return new RepeatUntilStatement(body, expression());
            }
            if (match("do")) {
                List<Statement> body = parseBlock("end");
                consume("end", "expected end after do block");
                return new DoStatement(body);
            }
            if (match("return")) return new ReturnStatement(
                    matchesAny("end", "else", "elseif", "until", ";", "<eof>") ? List.of() : expressionList());
            if (match("break")) return new BreakStatement();
            if (match(";")) return new EmptyStatement();

            Expression first = expression();
            if (match("=")) return new AssignmentStatement(List.of(first), expressionList(), null);
            if (match(",")) {
                List<Expression> targets = new ArrayList<>();
                targets.add(first);
                do {
                    targets.add(parseAssignable());
                } while (match(","));
                consume("=", "expected = in assignment");
                return new AssignmentStatement(targets, expressionList(), null);
            }
            String compoundOperator = matchCompoundAssignment();
            if (compoundOperator != null) {
                if (!(first instanceof VariableExpression || first instanceof MemberExpression
                        || first instanceof IndexExpression)) {
                    throw error(previous(), "invalid assignment target");
                }
                return new AssignmentStatement(List.of(first), List.of(expression()), compoundOperator);
            }
            if (first instanceof CallExpression || first instanceof MethodCallExpression) {
                return new CallStatement(first);
            }
            throw error(peek(), "expected assignment or function call");
        }

        private String matchCompoundAssignment() {
            for (String operator : COMPOUND_ASSIGNMENT_OPERATORS) {
                if (match(operator)) return operator.substring(0, operator.length() - 1);
            }
            return null;
        }

        private Statement parseLocal() {
            if (match("function")) return parseFunction(true);
            List<String> names = new ArrayList<>();
            names.add(consumeIdentifier("expected a local variable name").text());
            if (match(":")) parseType();
            while (match(",")) {
                names.add(consumeIdentifier("expected a local variable name").text());
                if (match(":")) parseType();
            }
            List<Expression> values = match("=") ? expressionList() : List.of();
            return new LocalStatement(names, values);
        }

        private Statement parseFunction(boolean local) {
            String name = consumeIdentifier("expected a function name").text();
            Expression target = new VariableExpression(name);
            boolean method = false;
            if (!local) {
                while (match(".")) {
                    String member = consumeIdentifier("expected a field name after .").text();
                    target = new MemberExpression(target, new LiteralExpression(member));
                }
                if (match(":")) {
                    String member = consumeIdentifier("expected a method name after :").text();
                    target = new MemberExpression(target, new LiteralExpression(member));
                    method = true;
                }
            }
            parseGenericParameters();
            consume("(", "expected ( after function name");
            FunctionParameters functionParameters = parameterList();
            List<String> parameters = new ArrayList<>(functionParameters.names());
            List<AstraScriptType> parameterTypes = new ArrayList<>(functionParameters.types());
            if (method) {
                parameters.add(0, "self");
                parameterTypes.add(0, AstraScriptType.ANY);
            }
            List<AstraScriptType> returnTypes = match(":") ? parseReturnTypes() : null;
            List<Statement> body = parseFunctionBody(functionParameters.varargs());
            consume("end", "expected end after function body");
            return new FunctionStatement(target, local ? name : null, parameters, parameterTypes,
                    functionParameters.varargs(), functionParameters.varargType(), body, returnTypes);
        }

        private Statement parseIf() {
            List<IfBranch> branches = new ArrayList<>();
            Expression condition = expression();
            consume("then", "expected then after if condition");
            branches.add(new IfBranch(condition, parseBlock("elseif", "else", "end")));
            while (match("elseif")) {
                Expression nextCondition = expression();
                consume("then", "expected then after elseif condition");
                branches.add(new IfBranch(nextCondition, parseBlock("elseif", "else", "end")));
            }
            List<Statement> otherwise = match("else") ? parseBlock("end") : null;
            consume("end", "expected end after if statement");
            return new IfStatement(branches, otherwise);
        }

        private Statement parseWhile() {
            Expression condition = expression();
            consume("do", "expected do after while condition");
            List<Statement> body = parseBlock("end");
            consume("end", "expected end after while loop");
            return new WhileStatement(condition, body);
        }

        private Statement parseFor() {
            String name = consumeIdentifier("expected loop variable").text();
            if (match("=")) {
                Expression start = expression();
                consume(",", "expected , after for loop start");
                Expression end = expression();
                Expression step = match(",") ? expression() : null;
                consume("do", "expected do after for loop range");
                List<Statement> body = parseBlock("end");
                consume("end", "expected end after for loop");
                return new NumericForStatement(name, start, end, step, body);
            }
            List<String> names = new ArrayList<>();
            names.add(name);
            while (match(",")) names.add(consumeIdentifier("expected loop variable").text());
            consume("in", "expected = or in after loop variable");
            List<Expression> iterators = expressionList();
            consume("do", "expected do after iterator");
            List<Statement> body = parseBlock("end");
            consume("end", "expected end after for loop");
            return new GenericForStatement(names, iterators, body);
        }

        private Expression parseAssignable() {
            Expression expression = prefixExpression();
            if (!(expression instanceof VariableExpression || expression instanceof MemberExpression
                    || expression instanceof IndexExpression)) {
                throw error(previous(), "invalid assignment target");
            }
            return expression;
        }

        private List<Expression> expressionList() {
            List<Expression> expressions = new ArrayList<>();
            expressions.add(expression());
            while (match(",")) expressions.add(expression());
            return expressions;
        }

        private FunctionParameters parameterList() {
            List<String> parameters = new ArrayList<>();
            List<AstraScriptType> parameterTypes = new ArrayList<>();
            boolean varargs = false;
            AstraScriptType varargType = null;
            if (!check(")")) {
                while (true) {
                    if (match("...")) {
                        varargs = true;
                        if (match(":")) varargType = parseType();
                        if (!check(")")) throw error(peek(), "vararg parameter must be last");
                        break;
                    }
                    parameters.add(consumeIdentifier("expected parameter name").text());
                    parameterTypes.add(match(":") ? parseType() : AstraScriptType.ANY);
                    if (!match(",")) break;
                }
            }
            consume(")", "expected ) after parameters");
            return new FunctionParameters(parameters, parameterTypes, varargs, varargType);
        }

        private List<Statement> parseFunctionBody(boolean varargs) {
            varargFunctionStack.add(varargs);
            try {
                return parseBlock("end");
            } finally {
                varargFunctionStack.removeLast();
            }
        }

        private void parseGenericParameters() {
            if (!match("<")) return;
            do {
                consumeTypeName("expected a generic type name");
                if (match(":")) parseType();
            } while (match(","));
            consume(">", "expected > after generic type parameters");
        }

        private List<AstraScriptType> parseReturnTypes() {
            if (!match("(")) return List.of(parseType());
            List<AstraScriptType> signatureTypes = new ArrayList<>();
            if (!check(")")) {
                do {
                    signatureTypes.add(parseType());
                } while (match(","));
            }
            consume(")", "expected ) after return types");
            if (!match("->")) return List.copyOf(signatureTypes);

            List<AstraScriptType> functionReturns = new ArrayList<>();
            if (match("(")) {
                if (!check(")")) {
                    do {
                        functionReturns.add(parseType());
                    } while (match(","));
                }
                consume(")", "expected ) after function return types");
            } else {
                functionReturns.add(parseType());
            }
            return List.of(AstraScriptType.function(signatureTypes, functionReturns));
        }

        private AstraScriptType parseType() {
            if (++typeDepth > 64) throw error(peek(), "type nesting limit reached");
            try {
                return parseTypeUnion();
            } finally {
                typeDepth--;
            }
        }

        private AstraScriptType parseTypeUnion() {
            List<AstraScriptType> types = new ArrayList<>();
            types.add(parseTypeIntersection());
            while (match("|")) types.add(parseTypeIntersection());
            return types.size() == 1 ? types.getFirst()
                    : AstraScriptType.oneOf(types.toArray(AstraScriptType[]::new));
        }

        private AstraScriptType parseTypeIntersection() {
            List<AstraScriptType> types = new ArrayList<>();
            types.add(parseTypePrimary());
            while (match("&")) types.add(parseTypePrimary());
            return types.size() == 1 ? types.getFirst()
                    : AstraScriptType.allOf(types.toArray(AstraScriptType[]::new));
        }

        private AstraScriptType parseTypePrimary() {
            AstraScriptType type;
            if (match("(")) {
                List<AstraScriptType> parameterTypes = new ArrayList<>();
                if (!check(")")) {
                    parameterTypes.add(parseType());
                    while (match(",")) parameterTypes.add(parseType());
                }
                consume(")", "expected ) in function type");
                if (match("->")) {
                    List<AstraScriptType> returnTypes = new ArrayList<>();
                    if (match("(")) {
                        if (!check(")")) {
                            returnTypes.add(parseType());
                            while (match(",")) returnTypes.add(parseType());
                        }
                        consume(")", "expected ) after function return types");
                    } else {
                        returnTypes.add(parseType());
                    }
                    type = AstraScriptType.function(parameterTypes, returnTypes);
                } else {
                    if (parameterTypes.size() != 1) {
                        throw error(previous(), "expected a function return type after )");
                    }
                    type = parameterTypes.getFirst();
                }
            } else if (match("{")) {
                Map<String, AstraScriptType> fields = new LinkedHashMap<>();
                List<AstraScriptType> indexTypes = new ArrayList<>();
                if (!check("}")) {
                    do {
                        if (match("[")) {
                            AstraScriptType keyType = parseType();
                            consume("]", "expected ] in table type");
                            consume(":", "expected : in table type");
                            indexTypes.add(AstraScriptType.tableOf(keyType, parseType()));
                        } else if (isIdentifier(peek().text()) && (checkNext(":") || checkNext("?"))) {
                            String fieldName = consumeTypeName("expected a table field name").text();
                            boolean optional = match("?");
                            consume(":", "expected : after table field");
                            AstraScriptType fieldType = parseType();
                            if (optional) fieldType = AstraScriptType.oneOf(fieldType, AstraScriptType.NIL);
                            if (fields.putIfAbsent(fieldName, fieldType) != null) {
                                throw error(previous(), "duplicate table type field " + fieldName);
                            }
                        } else {
                            parseType();
                        }
                    } while (match(",") || match(";"));
                }
                consume("}", "expected } after table type");
                type = fields.isEmpty() ? AstraScriptType.TABLE : AstraScriptType.record(fields);
                if (!indexTypes.isEmpty()) {
                    AstraScriptType indexedTable = indexTypes.size() == 1 ? indexTypes.getFirst()
                            : AstraScriptType.allOf(indexTypes.toArray(AstraScriptType[]::new));
                    type = fields.isEmpty() ? indexedTable : AstraScriptType.allOf(type, indexedTable);
                }
            } else {
                String name = consumeTypeName("expected a type name").text();
                type = AstraScriptType.named(name);
                if (match("<")) {
                    List<AstraScriptType> genericArguments = new ArrayList<>();
                    genericArguments.add(parseType());
                    while (match(",")) genericArguments.add(parseType());
                    consume(">", "expected > after generic type arguments");
                    if (!name.equals("table") || genericArguments.size() > 2) {
                        throw error(previous(), "unsupported generic script type " + name);
                    }
                    type = genericArguments.size() == 1
                            ? AstraScriptType.tableOf(genericArguments.getFirst())
                            : AstraScriptType.tableOf(genericArguments.getFirst(), genericArguments.getLast());
                }
            }
            if (match("?")) type = AstraScriptType.oneOf(type, AstraScriptType.NIL);
            return type;
        }

        private Token consumeTypeName(String message) {
            if (isIdentifier(peek().text())) return advance();
            throw error(peek(), message);
        }

        private Expression expression() {
            if (++expressionDepth > 128) throw error(peek(), "expression nesting limit reached");
            try {
                return binaryExpression(1);
            } finally {
                expressionDepth--;
            }
        }

        private Expression binaryExpression(int minimumPrecedence) {
            if (++binaryDepth > 128) throw error(peek(), "expression nesting limit reached");
            try {
                Expression expression = unaryExpression();
                while (true) {
                    String operator = peek().text();
                    int precedence = precedence(operator);
                    if (precedence < minimumPrecedence) break;
                    advance();
                    int nextPrecedence = operator.equals("..") || operator.equals("^")
                            ? precedence : precedence + 1;
                    Expression right = binaryExpression(nextPrecedence);
                    expression = new BinaryExpression(operator, expression, right);
                }
                return expression;
            } finally {
                binaryDepth--;
            }
        }

        private Expression unaryExpression() {
            if (++unaryDepth > 128) throw error(peek(), "expression nesting limit reached");
            try {
                if (match("not")) {
                    String operator = previous().text();
                    return new UnaryExpression(operator, binaryExpression(3));
                }
                if (match("-") || match("#")) {
                    String operator = previous().text();
                    return new UnaryExpression(operator, binaryExpression(11));
                }
                if (match("~")) return new UnaryExpression(previous().text(), binaryExpression(11));
                return prefixExpression();
            } finally {
                unaryDepth--;
            }
        }

        private Expression prefixExpression() {
            Expression expression;
            if (match("nil")) expression = new LiteralExpression(null);
            else if (match("true")) expression = new LiteralExpression(true);
            else if (match("false")) expression = new LiteralExpression(false);
            else if (match("function")) {
                parseGenericParameters();
                consume("(", "expected ( after function");
                FunctionParameters parameters = parameterList();
                List<AstraScriptType> returnTypes = match(":") ? parseReturnTypes() : null;
                List<Statement> body = parseFunctionBody(parameters.varargs());
                consume("end", "expected end after function body");
                expression = new FunctionExpression(parameters.names(), parameters.types(), parameters.varargs(),
                        parameters.varargType(), body, returnTypes);
            } else if (match("...")) {
                if (varargFunctionStack.isEmpty() || !varargFunctionStack.getLast()) {
                    throw error(previous(), "cannot use ... outside a vararg function");
                }
                expression = new VarargExpression();
            } else if (match("(")) {
                expression = new ParenthesizedExpression(expression());
                consume(")", "expected ) after expression");
            } else if (match("{")) {
                expression = tableExpression();
            } else if (peek().text().startsWith("\"") || peek().text().startsWith("'")) {
                expression = new LiteralExpression(readString(advance()));
            } else if (isNumber(peek().text())) {
                Token number = advance();
                try {
                    expression = new LiteralExpression(parseNumber(number.text()));
                } catch (NumberFormatException exception) {
                    throw error(number, "invalid number");
                }
            } else {
                expression = new VariableExpression(consumeIdentifier("expected expression").text());
            }

            while (true) {
                if (match(".")) {
                    Token member = consumeIdentifier("expected a field name after .");
                    expression = new MemberExpression(expression, new LiteralExpression(member.text()));
                } else if (match("[")) {
                    Expression key = expression();
                    consume("]", "expected ] after table index");
                    expression = new IndexExpression(expression, key);
                } else if (match(":")) {
                    Token method = consumeIdentifier("expected a method name after :");
                    consume("(", "expected ( after method name");
                    List<Expression> arguments = new ArrayList<>();
                    if (!check(")")) arguments.addAll(expressionList());
                    consume(")", "expected ) after arguments");
                    expression = new MethodCallExpression(expression, method.text(), arguments);
                } else if (match("(")) {
                    List<Expression> arguments = check(")") ? List.of() : expressionList();
                    consume(")", "expected ) after arguments");
                    expression = new CallExpression(expression, arguments);
                } else {
                    return expression;
                }
            }
        }

        private Expression tableExpression() {
            List<TableField> fields = new ArrayList<>();
            while (!check("}") && !atEnd()) {
                if (match("[")) {
                    Expression key = expression();
                    consume("]", "expected ] after table key");
                    consume("=", "expected = after table key");
                    fields.add(new TableField(key, expression()));
                } else if (isIdentifier(peek().text()) && checkNext("=")) {
                    String key = advance().text();
                    advance();
                    fields.add(new TableField(new LiteralExpression(key), expression()));
                } else {
                    fields.add(new TableField(null, expression()));
                }
                if (!match(",") && !match(";")) break;
            }
            consume("}", "expected } after table constructor");
            return new TableExpression(fields);
        }

        private List<Token> tokenize(String source) {
            List<Token> result = new ArrayList<>();
            int line = 1;
            int column = 1;
            for (int index = 0; index < source.length();) {
                char character = source.charAt(index);
                if (character == '\n') {
                    line++;
                    column = 1;
                    index++;
                } else if (Character.isWhitespace(character)) {
                    column++;
                    index++;
                } else if (character == '-' && index + 1 < source.length() && source.charAt(index + 1) == '-') {
                    index += 2;
                    column += 2;
                    while (index < source.length() && source.charAt(index) != '\n') {
                        index++;
                        column++;
                    }
                } else if (character == '\'' || character == '"') {
                    int start = index;
                    int startColumn = column;
                    char quote = character;
                    index++;
                    column++;
                    boolean escaped = false;
                    boolean closed = false;
                    while (index < source.length()) {
                        char currentCharacter = source.charAt(index++);
                        column++;
                        if (currentCharacter == '\n') {
                            line++;
                            column = 1;
                        }
                        if (escaped) escaped = false;
                        else if (currentCharacter == '\\') escaped = true;
                        else if (currentCharacter == quote) {
                            closed = true;
                            break;
                        }
                    }
                    if (!closed) {
                        throw error(new Token("", line, startColumn), "unterminated string");
                    }
                    result.add(new Token(source.substring(start, index), line, startColumn));
                } else if (Character.isLetter(character) || character == '_') {
                    int start = index;
                    int startColumn = column;
                    while (index < source.length()
                            && (Character.isLetterOrDigit(source.charAt(index)) || source.charAt(index) == '_')) {
                        index++;
                        column++;
                    }
                    result.add(new Token(source.substring(start, index), line, startColumn));
                } else if (Character.isDigit(character)
                        || character == '.' && index + 1 < source.length() && Character.isDigit(source.charAt(index + 1))) {
                    int start = index;
                    int startColumn = column;
                    while (index < source.length()
                            && (Character.isLetterOrDigit(source.charAt(index)) || source.charAt(index) == '.'
                            || source.charAt(index) == '+' || source.charAt(index) == '-')) {
                        char currentCharacter = source.charAt(index);
                        if ((currentCharacter == '+' || currentCharacter == '-') && index > start
                                && "eEpP".indexOf(source.charAt(index - 1)) < 0) break;
                        if (currentCharacter == '.' && index + 1 < source.length()
                                && source.charAt(index + 1) == '.') break;
                        index++;
                        column++;
                    }
                    result.add(new Token(source.substring(start, index), line, startColumn));
                } else {
                    int startColumn = column;
                    String operator = index + 2 < source.length()
                            ? source.substring(index, index + 3) : "";
                    if (THREE_CHARACTER_OPERATORS.contains(operator)) {
                        index += 3;
                        column += 3;
                    } else {
                        operator = index + 1 < source.length()
                                ? source.substring(index, index + 2) : String.valueOf(character);
                    }
                    if (index < source.length() && TWO_CHARACTER_OPERATORS.contains(operator)) {
                        index += 2;
                        column += 2;
                    } else if (!THREE_CHARACTER_OPERATORS.contains(operator)) {
                        operator = String.valueOf(character);
                        index++;
                        column++;
                    }
                    if ("+-*/%^#=~<>(),{}[];:.|&?".indexOf(operator.charAt(0)) < 0) {
                        throw error(new Token(operator, line, startColumn), "unexpected character");
                    }
                    result.add(new Token(operator, line, startColumn));
                }
                if (result.size() >= MAX_SCRIPT_TOKENS) {
                    throw error(new Token("", line, column), "script exceeds the token limit");
                }
            }
            result.add(new Token("<eof>", line, column));
            return List.copyOf(result);
        }

        private String readString(Token token) {
            String content = token.text().substring(1, token.text().length() - 1);
            StringBuilder value = new StringBuilder(content.length());
            boolean escaping = false;
            for (int index = 0; index < content.length(); index++) {
                char character = content.charAt(index);
                if (!escaping && character == '\\') {
                    escaping = true;
                    continue;
                }
                if (escaping) {
                    value.append(switch (character) {
                        case 'n' -> '\n';
                        case 'r' -> '\r';
                        case 't' -> '\t';
                        default -> character;
                    });
                    escaping = false;
                } else {
                    value.append(character);
                }
            }
            if (escaping) value.append('\\');
            return value.toString();
        }

        private int precedence(String operator) {
            return switch (operator) {
                case "or" -> 1;
                case "and" -> 2;
                case "==", "~=", "<", "<=", ">", ">=" -> 3;
                case "|" -> 4;
                case "~" -> 5;
                case "&" -> 6;
                case "<<", ">>" -> 7;
                case ".." -> 8;
                case "+", "-" -> 9;
                case "*", "/", "//", "%" -> 10;
                case "^" -> 12;
                default -> 0;
            };
        }

        private boolean isNumber(String text) {
            return !text.isEmpty() && (Character.isDigit(text.charAt(0))
                    || text.charAt(0) == '.' && text.length() > 1 && Character.isDigit(text.charAt(1)));
        }

        private boolean isIdentifier(String text) {
            return !text.isEmpty() && (Character.isLetter(text.charAt(0)) || text.charAt(0) == '_');
        }

        private boolean matchesAny(String... values) {
            for (String value : values) if (check(value)) return true;
            return false;
        }

        private boolean match(String text) {
            if (!check(text)) return false;
            advance();
            return true;
        }

        private boolean check(String text) {
            return peek().text().equals(text);
        }

        private boolean checkNext(String text) {
            return current + 1 < tokens.size() && tokens.get(current + 1).text().equals(text);
        }

        private Token consume(String text, String message) {
            if (check(text)) return advance();
            throw error(peek(), message);
        }

        private Token consumeIdentifier(String message) {
            if (isIdentifier(peek().text()) && !isKeyword(peek().text())) return advance();
            throw error(peek(), message);
        }

        private boolean isKeyword(String text) {
            return List.of("local", "function", "end", "if", "then", "elseif", "else", "while",
                    "do", "for", "in", "repeat", "until", "return", "break", "nil", "true", "false",
                    "and", "or", "not")
                    .contains(text);
        }

        private Token advance() {
            if (!atEnd()) current++;
            return previous();
        }

        private boolean atEnd() {
            return check("<eof>");
        }

        private Token peek() {
            return tokens.get(current);
        }

        private Token previous() {
            return tokens.get(current - 1);
        }

        private ScriptException error(Token token, String message) {
            return new ScriptException("line " + token.line() + " column " + token.column() + " " + message);
        }
    }
}
