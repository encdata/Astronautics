package com.encdata.astronautics.content.blocks.astra_computer.script;

import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;
import com.encdata.astronautics.api.astra.AstraScriptExecutionContext;
import com.encdata.astronautics.api.astra.AstraScriptModuleBuilder;
import com.encdata.astronautics.api.astra.AstraScriptNativeFunction;
import com.encdata.astronautics.api.astra.AstraScriptObject;
import com.encdata.astronautics.api.astra.AstraScriptTable;
import com.encdata.astronautics.api.astra.AstraScriptValues;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import com.encdata.astronautics.content.blocks.astra_computer.AstraComputerBlockEntity;
import net.minecraft.server.MinecraftServer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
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
    private static final long MAX_EXECUTION_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final long MAX_QUEUE_WAIT_NANOS = TimeUnit.SECONDS.toNanos(30);
    private static final int MAX_CONCURRENT_SCRIPTS = 2;
    private static final int MAX_TOTAL_SCRIPTS = 100;
    private static final Set<String> THREE_CHARACTER_OPERATORS = Set.of("//=", "..=", "...");
    private static final Set<String> TWO_CHARACTER_OPERATORS = Set.of(
            "==", "~=", "<=", ">=", "..", "//", "+=", "-=", "*=", "/=", "%=", "^=", "->");
    private static final List<String> COMPOUND_ASSIGNMENT_OPERATORS =
            List.of("+=", "-=", "*=", "/=", "//=", "%=", "^=", "..=");
    private static final ExecutorService SCRIPT_EXECUTOR = Executors.newVirtualThreadPerTaskExecutor();
    private static final Semaphore SCRIPT_CAPACITY = new Semaphore(MAX_TOTAL_SCRIPTS);
    private static final Semaphore SCRIPT_EXECUTION_PERMITS = new Semaphore(MAX_CONCURRENT_SCRIPTS);
    private static final Map<MinecraftServer, PriorityQueue<ScheduledWait>> SCHEDULED_WAITS =
            new IdentityHashMap<>();
    private static final Map<AstraComputerBlockEntity, Map<UUID, Set<ScriptTask>>> ACTIVE_SCRIPT_TASKS =
            new IdentityHashMap<>();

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
                        if (context.level().hasChunkAt(context.computerPosition())
                                && context.level().getBlockEntity(context.computerPosition()) == computer) {
                            completion.accept(result);
                        }
                    });
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                } finally {
                    permit.release();
                    unregisterScriptTask(computer, owner, task);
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
            Parser parser = new Parser(source);
            List<Statement> program = parser.parse();
            engine.checkDeadline();
            Environment globals = new Environment(null);
            engine.installGlobals(globals, arguments);
            Runtime runtime = new Runtime(engine, globals);
            runtime.chargeParserMemory(source.length(), parser.tokens.size());
            runtime.execute(program);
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
            return null;
        }));
        globals.define("wait", new NativeFunction("wait", (runtime, values) -> {
            double requestedTicks = number(argument(values, 0, "wait expects a tick count"));
            if (!Double.isFinite(requestedTicks) || requestedTicks < 1
                    || requestedTicks > 1_000_000 || requestedTicks != Math.rint(requestedTicks)) {
                throw new ScriptException("wait expects a whole tick count from 1 to 1000000");
            }
            runtime.waitTicks((long) requestedTicks);
            return null;
        }));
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
                runtime.string(argument(values, 0, "tostring expects a value"))));
        globals.define("tonumber", new NativeFunction("tonumber", (runtime, values) -> numberOrNull(
                argument(values, 0, "tonumber expects a value"))));
        globals.define("type", new NativeFunction("type", (runtime, values) -> runtime.typeName(
                argument(values, 0, "type expects a value"))));
        globals.define("assert", new NativeFunction("assert", (runtime, values) -> {
            Object value = argument(values, 0, "assert expects a value");
            if (!truthy(value)) throw new ScriptException(values.size() > 1
                    ? runtime.string(values.get(1)) : "assertion failed");
            return value;
        }));
        globals.define("pairs", new NativeFunction("pairs", (runtime, values) ->
                iterator(argument(values, 0, "pairs expects a table"), false)));
        globals.define("ipairs", new NativeFunction("ipairs", (runtime, values) ->
                iterator(argument(values, 0, "ipairs expects a table"), true)));
        globals.define("select", new NativeFunction("select", (runtime, values) -> {
            Object selector = argument(values, 0, "select expects an index and values");
            int argumentCount = values.size() - 1;
            if (selector instanceof String text && text.equals("#")) return (double) argumentCount;
            if (!(selector instanceof Double index) || index != Math.rint(index)) {
                throw new ScriptException("select index must be an integer or #");
            }
            int selectedIndex = index < 0 ? argumentCount + index.intValue() + 1 : index.intValue();
            if (selectedIndex < 1 || selectedIndex > argumentCount) {
                throw new ScriptException("select index out of range");
            }
            return new MultiValue(values.subList(selectedIndex, values.size()));
        }));
        AstraScriptTable args = new AstraScriptTable();
        for (int index = 0; index < arguments.size(); index++) args.put((double) index + 1, arguments.get(index));
        args.put("n", (double) arguments.size());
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
                })));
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

    private static Object iterator(Object value, boolean arrayOnly) {
        value = firstValue(value);
        if (!(value instanceof AstraScriptTable table)) throw new ScriptException("expected a table");
        if (arrayOnly) {
            List<Map.Entry<Object, Object>> entries = new ArrayList<>();
            for (int index = 1; table.get((double) index) != null; index++) {
                entries.add(Map.entry((double) index, table.get((double) index)));
            }
            return new ScriptIterator(entries);
        }
        return new ScriptIterator(new ArrayList<>(table.entries().entrySet()));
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

    private static Double numberOrNull(Object value) {
        if (value instanceof Double number) return number;
        if (value instanceof String text) {
            try {
                return Double.parseDouble(text);
            } catch (NumberFormatException ignored) {
                return null;
            }
        }
        return null;
    }

    private static double number(Object value) {
        value = firstValue(value);
        if (value instanceof Double number) return number;
        throw new ScriptException("number expected");
    }

    private static boolean truthy(Object value) {
        value = firstValue(value);
        return value != null && !Boolean.FALSE.equals(value);
    }

    private static String typeName(Object value) {
        value = firstValue(value);
        if (value == null) return "nil";
        if (value instanceof Boolean) return "boolean";
        if (value instanceof Double) return "number";
        if (value instanceof String) return "string";
        if (value instanceof AstraScriptTable) return "table";
        if (value instanceof ScriptFunction || value instanceof NativeFunction) return "function";
        return "userdata";
    }

    private static String string(Object value) {
        value = firstValue(value);
        if (value == null) return "nil";
        if (value instanceof Boolean bool) return bool ? "true" : "false";
        if (value instanceof Double number) {
            if (number == Math.rint(number) && Math.abs(number) < 9.0e15) return Long.toString(number.longValue());
            return number.toString();
        }
        if (value instanceof AstraScriptTable) return "table";
        if (value instanceof NativeFunction function) return "function " + function.name;
        if (value instanceof ScriptFunction) return "function";
        return String.valueOf(value);
    }

    private static Object member(Object target, Object key) {
        target = firstValue(target);
        key = firstValue(key);
        if (target instanceof AstraScriptTable table) return table.get(key);
        if (target instanceof String text && key.equals("length")) return (double) text.length();
        throw new ScriptException("attempt to index a " + typeName(target) + " value");
    }

    private static void setMember(Object target, Object key, Object value) {
        target = firstValue(target);
        key = firstValue(key);
        value = firstValue(value);
        if (target instanceof AstraScriptTable table) {
            table.put(key, value);
            return;
        }
        throw new ScriptException("attempt to index a " + typeName(target) + " value");
    }

    private interface CallableValue {
        Object call(Runtime runtime, List<Object> arguments);
    }

    private static final class NativeFunction implements CallableValue {
        private final String name;
        private final NativeInvoker invoker;

        private NativeFunction(String name, NativeInvoker invoker) {
            this.name = name;
            this.invoker = invoker;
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

    private record ScriptIterator(List<Map.Entry<Object, Object>> entries) {}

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
        private final IdentityHashMap<AstraScriptTable, Integer> chargedTables = new IdentityHashMap<>();
        private int remainingInstructions = MAX_INSTRUCTIONS;
        private int callDepth;
        private int requiredModuleCount;
        private int requiredSourceCharacters;
        private int requiredTokenCount;
        private int moduleDepth;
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
                Parser parser = new Parser(source);
                List<Statement> program = parser.parse();
                if (requiredTokenCount + parser.tokens.size() > MAX_REQUIRED_TOKENS) {
                    throw new ScriptException("required module token limit reached");
                }
                requiredTokenCount += parser.tokens.size();
                chargeBytes((long) source.length() * Character.BYTES + (long) parser.tokens.size() * 48L);
                Object exports = executeModule(program, new Environment(globals));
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
            if (target instanceof AstraScriptObject object && key instanceof String name) {
                value = engine.callOnServer(() -> object.getMember(name));
            } else {
                value = AstraScriptEngine.member(target, key);
            }
            if (!(target instanceof AstraScriptObject) || !(value instanceof AstraScriptNativeFunction function)) {
                return value;
            }
            return new NativeFunction(typeName(target) + "." + key, (runtime, values) -> {
                List<Object> arguments = values;
                if (!values.isEmpty() && values.getFirst() == target) arguments = values.subList(1, values.size());
                List<Object> callArguments = arguments;
                return engine.callOnServer(() -> function.invoke(engine.executionContext(), callArguments));
            });
        }

        private void setMember(Object target, Object key, Object value) {
            if (target instanceof AstraScriptObject object && key instanceof String name) {
                engine.callOnServer(() -> {
                    object.setMember(name, value);
                    return null;
                });
                return;
            }
            AstraScriptEngine.setMember(target, key, value);
            if (target instanceof AstraScriptTable table) chargeValue(table);
        }

        private String typeName(Object value) {
            if (value instanceof AstraScriptObject object) return engine.callOnServer(object::typeName);
            return AstraScriptEngine.typeName(value);
        }

        private String string(Object value) {
            if (value instanceof AstraScriptObject object) return engine.callOnServer(object::stringValue);
            return AstraScriptEngine.string(value);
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
            if (value instanceof AstraScriptTable table) {
                Integer previousSize = chargedTables.put(table, table.size());
                if (previousSize == null) {
                    chargeBytes(64L);
                    for (Map.Entry<Object, Object> entry : table.entries().entrySet()) {
                        chargeBytes(48L);
                        chargeValue(entry.getKey());
                        chargeValue(entry.getValue());
                    }
                } else if (table.size() > previousSize) {
                    chargeBytes((long) (table.size() - previousSize) * 48L);
                }
            } else if (value instanceof ScriptIterator iterator) {
                chargeBytes(64L + iterator.entries().size() * 48L);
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
            if (!(callable instanceof CallableValue function)) {
                throw new ScriptException("attempt to call a " + typeName(callable) + " value");
            }
            if (callDepth >= MAX_CALL_DEPTH) throw new ScriptException("script call depth limit reached");
            callDepth++;
            try {
                Object result = function.call(this, arguments);
                if (result instanceof AstraScriptValues values) result = new MultiValue(values.values());
                chargeValue(result);
                return result;
            } finally {
                callDepth--;
            }
        }
    }

    private static final class ScriptFunction implements CallableValue {
        private final List<String> parameters;
        private final boolean varargs;
        private final List<Statement> body;
        private final Environment closure;

        private ScriptFunction(List<String> parameters, boolean varargs, List<Statement> body, Environment closure) {
            this.parameters = List.copyOf(parameters);
            this.varargs = varargs;
            this.body = List.copyOf(body);
            this.closure = closure;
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

    private record FunctionStatement(Expression target, String localName, List<String> parameters, boolean varargs,
                                     List<Statement> body) implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            runtime.step();
            ScriptFunction function = new ScriptFunction(parameters, varargs, body, environment);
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
            double first = number(start.evaluate(runtime, environment));
            double last = number(end.evaluate(runtime, environment));
            double increment = step == null ? 1.0 : number(step.evaluate(runtime, environment));
            if (increment == 0.0 || !Double.isFinite(increment)) throw new ScriptException("invalid for loop step");
            Environment loop = new Environment(environment);
            for (double index = first; increment > 0 ? index <= last : index >= last; index += increment) {
                runtime.step();
                loop.define(name, index);
                try {
                    runtime.executeBlock(body, new Environment(loop));
                } catch (BreakSignal signal) {
                    return;
                }
                if (!Double.isFinite(index + increment)) break;
            }
        }
    }

    private record GenericForStatement(List<String> names, Expression iterator, List<Statement> body)
            implements Statement {
        @Override
        public void execute(Runtime runtime, Environment environment) {
            Object value = iterator.evaluate(runtime, environment);
            List<Map.Entry<Object, Object>> entries;
            if (value instanceof ScriptIterator scriptIterator) entries = scriptIterator.entries();
            else if (value instanceof AstraScriptTable table) {
                entries = new ArrayList<>(table.entries().entrySet());
            } else {
                throw new ScriptException("for loop expects a table iterator");
            }
            Environment loop = new Environment(environment);
            for (Map.Entry<Object, Object> entry : entries) {
                runtime.step();
                if (!names.isEmpty()) loop.define(names.get(0), entry.getKey());
                if (names.size() > 1) loop.define(names.get(1), entry.getValue());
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
                case "-" -> -number(value);
                case "#" -> {
                    if (value instanceof String text) yield (double) text.length();
                    if (value instanceof AstraScriptTable table) yield (double) table.arrayLength();
                    throw new ScriptException("length expects a string or table");
                }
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
            return binary(operator, first, second, runtime);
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
            case "<" -> compare(first, second) < 0;
            case "<=" -> compare(first, second) <= 0;
            case ">" -> compare(first, second) > 0;
            case ">=" -> compare(first, second) >= 0;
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
            values.add(target);
            values.addAll(evaluateAll(arguments, runtime, environment));
            return runtime.call(callable, values);
        }
    }

    private record FunctionExpression(List<String> parameters, boolean varargs, List<Statement> body)
            implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            return new ScriptFunction(parameters, varargs, body, environment);
        }
    }

    private record TableExpression(List<TableField> fields) implements Expression {
        @Override
        public Object evaluate(Runtime runtime, Environment environment) {
            runtime.step();
            AstraScriptTable table = new AstraScriptTable();
            double nextIndex = 1;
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

    private static int compare(Object first, Object second) {
        first = firstValue(first);
        second = firstValue(second);
        if (first instanceof Double left && second instanceof Double right) return Double.compare(left, right);
        if (first instanceof String left && second instanceof String right) return left.compareTo(right);
        throw new ScriptException("comparison expects two numbers or two strings");
    }

    private static double luaModulo(double value, double modulus) {
        double remainder = value % modulus;
        if (remainder != 0.0 && (remainder < 0.0) != (modulus < 0.0)) remainder += modulus;
        return remainder;
    }

    private static boolean equal(Object first, Object second) {
        if (first instanceof AstraScriptObject || second instanceof AstraScriptObject) return first == second;
        return Objects.equals(first, second);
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

        private record FunctionParameters(List<String> names, boolean varargs) {}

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
            if (method) parameters.add(0, "self");
            if (match(":")) parseType();
            List<Statement> body = parseFunctionBody(functionParameters.varargs());
            consume("end", "expected end after function body");
            return new FunctionStatement(target, local ? name : null, parameters,
                    functionParameters.varargs(), body);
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
            Expression iterator = expression();
            consume("do", "expected do after iterator");
            List<Statement> body = parseBlock("end");
            consume("end", "expected end after for loop");
            return new GenericForStatement(names, iterator, body);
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
            boolean varargs = false;
            if (!check(")")) {
                while (true) {
                    if (match("...")) {
                        varargs = true;
                        if (match(":")) parseType();
                        if (!check(")")) throw error(peek(), "vararg parameter must be last");
                        break;
                    }
                    parameters.add(consumeIdentifier("expected parameter name").text());
                    if (match(":")) parseType();
                    if (!match(",")) break;
                }
            }
            consume(")", "expected ) after parameters");
            return new FunctionParameters(parameters, varargs);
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

        private void parseType() {
            if (++typeDepth > 64) throw error(peek(), "type nesting limit reached");
            try {
                parseTypePrimary();
                while (match("|") || match("&")) parseTypePrimary();
            } finally {
                typeDepth--;
            }
        }

        private void parseTypePrimary() {
            if (match("(")) {
                if (!check(")")) {
                    parseType();
                    while (match(",")) parseType();
                }
                consume(")", "expected ) in function type");
                if (match("->")) parseType();
            } else if (match("{")) {
                if (!check("}")) {
                    do {
                        if (match("[")) {
                            parseType();
                            consume("]", "expected ] in table type");
                            consume(":", "expected : in table type");
                            parseType();
                        } else if (checkNext(":")) {
                            consumeTypeName("expected a table field name");
                            consume(":", "expected : after table field");
                            parseType();
                        } else {
                            parseType();
                        }
                    } while (match(",") || match(";"));
                }
                consume("}", "expected } after table type");
            } else {
                consumeTypeName("expected a type name");
                if (match("<")) {
                    parseType();
                    while (match(",")) parseType();
                    consume(">", "expected > after generic type arguments");
                }
            }
            match("?");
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
                    return new UnaryExpression(operator, binaryExpression(8));
                }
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
                if (match(":")) parseType();
                List<Statement> body = parseFunctionBody(parameters.varargs());
                consume("end", "expected end after function body");
                expression = new FunctionExpression(parameters.names(), parameters.varargs(), body);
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
                    expression = new LiteralExpression(Double.parseDouble(number.text()));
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
                                && source.charAt(index - 1) != 'e' && source.charAt(index - 1) != 'E') break;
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
                case ".." -> 4;
                case "+", "-" -> 5;
                case "*", "/", "//", "%" -> 6;
                case "^" -> 8;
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
