package com.encdata.astronautics.api.astra;

import java.util.LinkedHashMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

public final class AstraScriptModuleBuilder {
    private final Map<String, AstraScriptNativeFunction> functions = new LinkedHashMap<>();
    private final Map<String, List<AstraScriptType>> returnTypes = new LinkedHashMap<>();
    private final Map<String, Object> values = new LinkedHashMap<>();
    private final Map<String, String> descriptions = new LinkedHashMap<>();

    public void registerFunction(String name, AstraScriptNativeFunction function) {
        validateName(name);
        Objects.requireNonNull(function, "function");
        validateUniqueName(name);
        functions.put(name, function);
        List<AstraScriptType> declaredTypes = function.returnTypes();
        if (declaredTypes != null) returnTypes.put(name, List.copyOf(declaredTypes));
    }

    public void registerFunction(String name, String description, AstraScriptNativeFunction function) {
        validateName(name);
        validateDescription(name, description);
        registerFunction(name, description, function, parseReturnTypes(description).toArray(AstraScriptType[]::new));
    }

    public void registerFunction(String name, String description, AstraScriptNativeFunction function,
                                 AstraScriptType... declaredReturnTypes) {
        validateName(name);
        validateDescription(name, description);
        Objects.requireNonNull(function, "function");
        Objects.requireNonNull(declaredReturnTypes, "declaredReturnTypes");
        validateUniqueName(name);
        List<AstraScriptType> returnContract = List.of(declaredReturnTypes);
        if (!sameTypes(returnContract, parseReturnTypes(description))) {
            throw new IllegalArgumentException("script return signature does not match declared types: " + name);
        }
        functions.put(name, function);
        descriptions.put(name, description.strip());
        returnTypes.put(name, returnContract);
    }

    public void registerFunction(String name, AstraScriptNativeFunction function, AstraScriptType... returnTypes) {
        validateName(name);
        Objects.requireNonNull(returnTypes, "returnTypes");
        Objects.requireNonNull(function, "function");
        validateUniqueName(name);
        functions.put(name, function);
        this.returnTypes.put(name, List.of(returnTypes));
    }

    public void registerFunction(String name, List<AstraScriptType> parameterTypes, AstraScriptType varargType,
                                 List<AstraScriptType> returnTypes, AstraScriptNativeFunction function) {
        registerFunction(name, AstraScriptNativeFunction.typed(parameterTypes, varargType, returnTypes, function));
    }

    public void registerValue(String name, Object value) {
        validateName(name);
        Objects.requireNonNull(value, "value");
        validateUniqueName(name);
        values.put(name, value);
    }

    public void registerClass(String name, AstraScriptClass<?> scriptClass) {
        validateName(name);
        Objects.requireNonNull(scriptClass, "scriptClass");
        if (!name.equals(scriptClass.className())) {
            throw new IllegalArgumentException("script class name must match its module member name");
        }
        registerValue(name, scriptClass);
    }

    public void registerService(String name, AstraScriptService service) {
        validateName(name);
        Objects.requireNonNull(service, "service");
        if (!name.equals(service.serviceName())) {
            throw new IllegalArgumentException("script service name must match its module member name");
        }
        registerValue(name, service);
    }

    public void registerValue(String name, String description, Object value) {
        validateName(name);
        validateDescription(name, description);
        Objects.requireNonNull(value, "value");
        validateUniqueName(name);
        values.put(name, value);
        descriptions.put(name, description.strip());
    }

    public Map<String, String> descriptions() {
        return Map.copyOf(descriptions);
    }

    public Map<String, AstraScriptNativeFunction> functions() {
        return Map.copyOf(functions);
    }

    public Map<String, List<AstraScriptType>> returnTypes() {
        return Map.copyOf(returnTypes);
    }

    public Map<String, Object> values() {
        return Map.copyOf(values);
    }

    private void validateUniqueName(String name) {
        if (values.containsKey(name) || functions.containsKey(name)) {
            throw new IllegalArgumentException("duplicate script module value " + name);
        }
    }

    private static void validateName(String name) {
        Objects.requireNonNull(name, "name");
        if (!name.matches("[A-Za-z_][A-Za-z0-9_]*")) {
            throw new IllegalArgumentException("invalid script module name " + name);
        }
    }

    private static void validateDescription(String name, String description) {
        if (description == null) {
            throw new IllegalArgumentException(
                    "script module value description needs actual usage and return type: " + name);
        }
        String usage = description.strip();
        int returnType = usage.indexOf("->");
        if (returnType < 1 || usage.substring(returnType + 2).isBlank()) {
            throw new IllegalArgumentException(
                    "script module value description needs actual usage and return type: " + name);
        }
    }

    private static List<AstraScriptType> parseReturnTypes(String description) {
        String returns = description.substring(description.indexOf("->") + 2).strip();
        List<AstraScriptType> types = new ArrayList<>();
        int start = 0;
        int nesting = 0;
        for (int index = 0; index <= returns.length(); index++) {
            if (index < returns.length()) {
                char character = returns.charAt(index);
                if (character == '<' || character == '(' || character == '{') nesting++;
                else if (character == '>' || character == ')' || character == '}') nesting--;
                if (character != ',' || nesting != 0) continue;
            }
            String result = returns.substring(start, index).strip();
            if (result.isEmpty() || nesting < 0) {
                throw new IllegalArgumentException("invalid script return types " + returns);
            }
            types.add(AstraScriptType.parse(result));
            start = index + 1;
        }
        return List.copyOf(types);
    }

    private static boolean sameTypes(List<AstraScriptType> first, List<AstraScriptType> second) {
        if (first.size() != second.size()) return false;
        for (int index = 0; index < first.size(); index++) {
            if (!first.get(index).toString().equals(second.get(index).toString())) return false;
        }
        return true;
    }
}
