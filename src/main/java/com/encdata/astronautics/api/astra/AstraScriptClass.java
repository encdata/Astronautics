package com.encdata.astronautics.api.astra;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

public abstract class AstraScriptClass<T extends AstraScriptInstance> extends AstraScriptBase {
    private final String className;

    protected AstraScriptClass(String className) {
        this.className = Objects.requireNonNull(className, "className");
        if (className.isBlank()) throw new IllegalArgumentException("className cannot be blank");
        registerMember("Name", className, false);
        registerMember("ClassName", "Class", false);
        registerFunction("new", List.of(), AstraScriptType.ANY,
                List.of(AstraScriptType.named(className)), (context, arguments) -> {
            T instance = create(context, arguments);
            if (instance == null || !instance.isA(className)) {
                throw new IllegalStateException("class factory returned an incompatible instance");
            }
            return instance;
        });
    }

    @Override
    public final String typeName() {
        return "Class";
    }

    @Override
    public final String stringValue() {
        return className;
    }

    public final String className() {
        return className;
    }

    protected abstract T create(AstraScriptExecutionContext context, List<Object> arguments) throws IOException;
}
