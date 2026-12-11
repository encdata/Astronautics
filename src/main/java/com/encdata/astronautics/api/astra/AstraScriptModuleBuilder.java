package com.encdata.astronautics.api.astra;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class AstraScriptModuleBuilder {
    private final Map<String, AstraScriptNativeFunction> functions = new LinkedHashMap<>();
    private final Map<String, Object> values = new LinkedHashMap<>();

    public void registerFunction(String name, AstraScriptNativeFunction function) {
        validateName(name);
        Objects.requireNonNull(function, "function");
        if (functions.containsKey(name) || values.containsKey(name)) {
            throw new IllegalArgumentException("duplicate script module value " + name);
        }
        functions.put(name, function);
    }

    public void registerValue(String name, Object value) {
        validateName(name);
        Objects.requireNonNull(value, "value");
        if (values.containsKey(name) || functions.containsKey(name)) {
            throw new IllegalArgumentException("duplicate script module value " + name);
        }
        values.put(name, value);
    }

    public Map<String, AstraScriptNativeFunction> functions() {
        return Map.copyOf(functions);
    }

    public Map<String, Object> values() {
        return Map.copyOf(values);
    }

    private static void validateName(String name) {
        Objects.requireNonNull(name, "name");
        if (!name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("invalid script module name " + name);
        }
    }
}
