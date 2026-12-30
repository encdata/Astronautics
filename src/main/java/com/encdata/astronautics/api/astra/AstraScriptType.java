package com.encdata.astronautics.api.astra;

import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public final class AstraScriptType {
    public static final AstraScriptType ANY = new AstraScriptType("any", List.of());
    public static final AstraScriptType NIL = new AstraScriptType("nil", List.of());
    public static final AstraScriptType BOOLEAN = new AstraScriptType("boolean", List.of());
    public static final AstraScriptType NUMBER = new AstraScriptType("number", List.of());
    public static final AstraScriptType INTEGER = new AstraScriptType("integer", List.of());
    public static final AstraScriptType FLOAT = new AstraScriptType("float", List.of());
    public static final AstraScriptType STRING = new AstraScriptType("string", List.of());
    public static final AstraScriptType TABLE = new AstraScriptType("table", List.of());
    public static final AstraScriptType FUNCTION = new AstraScriptType("function", List.of());
    public static final AstraScriptType USERDATA = new AstraScriptType("userdata", List.of());

    private final String name;
    private final List<AstraScriptType> alternatives;
    private final boolean intersection;
    private final Map<String, AstraScriptType> fields;
    private final List<AstraScriptType> functionParameters;
    private final List<AstraScriptType> functionReturns;

    private AstraScriptType(String name, List<AstraScriptType> alternatives) {
        this(name, alternatives, false);
    }

    private AstraScriptType(String name, List<AstraScriptType> alternatives, boolean intersection) {
        this(name, alternatives, intersection, null);
    }

    private AstraScriptType(String name, List<AstraScriptType> alternatives, boolean intersection,
                            Map<String, AstraScriptType> fields) {
        this(name, alternatives, intersection, fields, null);
    }

    private AstraScriptType(String name, List<AstraScriptType> alternatives, boolean intersection,
                            Map<String, AstraScriptType> fields, List<AstraScriptType> functionReturns) {
        this(name, alternatives, intersection, fields, null, functionReturns);
    }

    private AstraScriptType(String name, List<AstraScriptType> alternatives, boolean intersection,
                            Map<String, AstraScriptType> fields, List<AstraScriptType> functionParameters,
                            List<AstraScriptType> functionReturns) {
        this.name = name;
        this.alternatives = alternatives;
        this.intersection = intersection;
        this.fields = fields;
        this.functionParameters = functionParameters;
        this.functionReturns = functionReturns;
    }

    public static AstraScriptType named(String name) {
        Objects.requireNonNull(name, "name");
        return switch (name) {
            case "any" -> ANY;
            case "nil" -> NIL;
            case "boolean" -> BOOLEAN;
            case "number" -> NUMBER;
            case "integer" -> INTEGER;
            case "float" -> FLOAT;
            case "string" -> STRING;
            case "table" -> TABLE;
            case "function" -> FUNCTION;
            case "userdata" -> USERDATA;
            default -> new AstraScriptType(name, List.of());
        };
    }

    public static AstraScriptType parse(String source) {
        Objects.requireNonNull(source, "source");
        return new TypeParser(source).parse();
    }

    public static AstraScriptType tableOf(AstraScriptType valueType) {
        Objects.requireNonNull(valueType, "valueType");
        return new AstraScriptType("table<" + valueType + ">", List.of(valueType));
    }

    public static AstraScriptType tableOf(AstraScriptType keyType, AstraScriptType valueType) {
        Objects.requireNonNull(keyType, "keyType");
        Objects.requireNonNull(valueType, "valueType");
        return new AstraScriptType("table<" + keyType + ", " + valueType + ">", List.of(keyType, valueType));
    }

    public static AstraScriptType functionReturning(AstraScriptType... returnTypes) {
        Objects.requireNonNull(returnTypes, "returnTypes");
        List<AstraScriptType> declaredReturns = List.of(returnTypes);
        String result = declaredReturns.isEmpty() ? "()" : String.join(", ", declaredReturns.stream()
                .map(AstraScriptType::toString).toList());
        return new AstraScriptType("function -> " + result, List.of(), false, null, declaredReturns);
    }

    public static AstraScriptType function(List<AstraScriptType> parameterTypes,
                                           List<AstraScriptType> returnTypes) {
        Objects.requireNonNull(parameterTypes, "parameterTypes");
        Objects.requireNonNull(returnTypes, "returnTypes");
        List<AstraScriptType> declaredParameters = List.copyOf(parameterTypes);
        List<AstraScriptType> declaredReturns = List.copyOf(returnTypes);
        String parameters = String.join(", ", declaredParameters.stream().map(AstraScriptType::toString).toList());
        String returns = declaredReturns.isEmpty() ? "()" : String.join(", ", declaredReturns.stream()
                .map(AstraScriptType::toString).toList());
        return new AstraScriptType("(" + parameters + ") -> (" + returns + ")", List.of(), false, null,
                declaredParameters, declaredReturns);
    }

    public List<AstraScriptType> functionParameterTypes() {
        return functionParameters;
    }

    public List<AstraScriptType> functionReturnTypes() {
        return functionReturns;
    }

    public static AstraScriptType oneOf(AstraScriptType... types) {
        Objects.requireNonNull(types, "types");
        if (types.length == 0) throw new IllegalArgumentException("a union needs at least one type");
        return new AstraScriptType(String.join(" | ", java.util.Arrays.stream(types)
                .map(Objects::requireNonNull).map(AstraScriptType::toString).toList()), List.of(types));
    }

    public static AstraScriptType allOf(AstraScriptType... types) {
        Objects.requireNonNull(types, "types");
        if (types.length == 0) throw new IllegalArgumentException("an intersection needs at least one type");
        return new AstraScriptType(String.join(" & ", java.util.Arrays.stream(types)
                .map(Objects::requireNonNull).map(AstraScriptType::toString).toList()), List.of(types), true);
    }

    public static AstraScriptType record(Map<String, AstraScriptType> fields) {
        Objects.requireNonNull(fields, "fields");
        Map<String, AstraScriptType> declaredFields = new LinkedHashMap<>();
        fields.forEach((name, type) -> declaredFields.put(
                Objects.requireNonNull(name, "field name"), Objects.requireNonNull(type, "field type")));
        String name = "{" + String.join(", ", declaredFields.entrySet().stream()
                .map(field -> field.getKey() + ": " + field.getValue()).toList()) + "}";
        return new AstraScriptType(name, List.of(), false, Map.copyOf(declaredFields));
    }

    public boolean accepts(Object value) {
        if (functionReturns != null) {
            if (!(value instanceof AstraScriptFunctionValue function)) return false;
            List<AstraScriptType> actualParameters = function.parameterTypes();
            if (functionParameters != null) {
                if (actualParameters == null || actualParameters.size() != functionParameters.size()) return false;
                for (int index = 0; index < functionParameters.size(); index++) {
                    if (!actualParameters.get(index).acceptsType(functionParameters.get(index))) return false;
                }
            }
            List<AstraScriptType> actualReturns = function.returnTypes();
            if (actualReturns == null || actualReturns.size() != functionReturns.size()) return false;
            for (int index = 0; index < functionReturns.size(); index++) {
                if (!functionReturns.get(index).acceptsType(actualReturns.get(index))) return false;
            }
            return true;
        }
        if (fields != null) {
            if (!(value instanceof AstraScriptBaseTable table)) return false;
            for (Map.Entry<String, AstraScriptType> field : fields.entrySet()) {
                if (!field.getValue().accepts(table.get(field.getKey()))) return false;
            }
            return true;
        }
        if (!alternatives.isEmpty()) {
            if (name.startsWith("table<")) {
                if (!(value instanceof AstraScriptBaseTable table)) return false;
                AstraScriptType keyType = alternatives.size() == 2 ? alternatives.getFirst() : null;
                AstraScriptType elementType = alternatives.getLast();
                for (var entry : table.entries().entrySet()) {
                    if (keyType != null && !keyType.accepts(entry.getKey())
                            || !elementType.accepts(entry.getValue())) return false;
                }
                return true;
            }
            return intersection ? alternatives.stream().allMatch(type -> type.accepts(value))
                    : alternatives.stream().anyMatch(type -> type.accepts(value));
        }
        return switch (name) {
            case "any" -> true;
            case "nil" -> value == null;
            case "boolean" -> value instanceof Boolean;
            case "number" -> value instanceof Number;
            case "integer" -> value instanceof Long;
            case "float" -> value instanceof Double;
            case "string" -> value instanceof String;
            case "table" -> value instanceof AstraScriptBaseTable;
            case "function" -> value instanceof AstraScriptNativeFunction || value instanceof AstraScriptFunctionValue;
            case "userdata" -> value instanceof AstraScriptObject;
            default -> value instanceof AstraScriptInstance instance && instance.isA(name)
                    || value instanceof AstraScriptObject object && name.equals(object.typeName());
        };
    }

    private boolean acceptsType(AstraScriptType actual) {
        if (name.equals("any")) return true;
        if (!alternatives.isEmpty() && !name.startsWith("table<")) {
            return intersection
                    ? alternatives.stream().allMatch(type -> type.acceptsType(actual))
                    : alternatives.stream().anyMatch(type -> type.acceptsType(actual));
        }
        if (!actual.alternatives.isEmpty() && !actual.name.startsWith("table<")) {
            return actual.intersection
                    ? actual.alternatives.stream().anyMatch(this::acceptsType)
                    : actual.alternatives.stream().allMatch(this::acceptsType);
        }
        if (fields != null) {
            if (actual.fields == null) return false;
            for (Map.Entry<String, AstraScriptType> field : fields.entrySet()) {
                AstraScriptType actualField = actual.fields.get(field.getKey());
                if (actualField == null || !field.getValue().acceptsType(actualField)) return false;
            }
            return true;
        }
        if (name.startsWith("table<")) {
            if (!actual.name.startsWith("table<") || alternatives.size() != actual.alternatives.size()) return false;
            for (int index = 0; index < alternatives.size(); index++) {
                if (!alternatives.get(index).acceptsType(actual.alternatives.get(index))) return false;
            }
            return true;
        }
        if (functionReturns != null) {
            if (actual.functionReturns == null || functionReturns.size() != actual.functionReturns.size()) return false;
            if (functionParameters != null) {
                if (actual.functionParameters == null
                        || functionParameters.size() != actual.functionParameters.size()) return false;
                for (int index = 0; index < functionParameters.size(); index++) {
                    if (!actual.functionParameters.get(index).acceptsType(functionParameters.get(index))) return false;
                }
            }
            for (int index = 0; index < functionReturns.size(); index++) {
                if (!functionReturns.get(index).acceptsType(actual.functionReturns.get(index))) return false;
            }
            return true;
        }
        if (name.equals("number") && (actual.name.equals("integer") || actual.name.equals("float"))) return true;
        if (name.equals("table") && actual.name.startsWith("table<")) return true;
        if (name.equals("function") && actual.functionReturns != null) return true;
        return name.equals(actual.name);
    }

    @Override
    public String toString() {
        return name;
    }

    private static final class TypeParser {
        private final String source;
        private int index;

        private TypeParser(String source) {
            this.source = source;
        }

        private AstraScriptType parse() {
            AstraScriptType type = parseUnion();
            skipWhitespace();
            if (index != source.length()) throw invalidType();
            return type;
        }

        private AstraScriptType parseUnion() {
            List<AstraScriptType> types = new java.util.ArrayList<>();
            types.add(parseIntersection());
            while (consume('|')) types.add(parseIntersection());
            return types.size() == 1 ? types.getFirst() : oneOf(types.toArray(AstraScriptType[]::new));
        }

        private AstraScriptType parseIntersection() {
            List<AstraScriptType> types = new java.util.ArrayList<>();
            types.add(parsePostfix());
            while (consume('&')) types.add(parsePostfix());
            return types.size() == 1 ? types.getFirst() : allOf(types.toArray(AstraScriptType[]::new));
        }

        private AstraScriptType parsePostfix() {
            AstraScriptType type = parsePrimary();
            while (consume('?')) type = oneOf(type, NIL);
            return type;
        }

        private AstraScriptType parsePrimary() {
            skipWhitespace();
            if (consume('{')) {
                Map<String, AstraScriptType> fields = new LinkedHashMap<>();
                List<AstraScriptType> indexTypes = new java.util.ArrayList<>();
                while (true) {
                    if (consume('}')) break;
                    if (consume('[')) {
                        AstraScriptType keyType = parseUnion();
                        require(']');
                        require(':');
                        indexTypes.add(tableOf(keyType, parseUnion()));
                    } else {
                        String fieldName = readName();
                        boolean optional = consume('?');
                        require(':');
                        AstraScriptType fieldType = parseUnion();
                        if (optional) fieldType = oneOf(fieldType, NIL);
                        if (fields.putIfAbsent(fieldName, fieldType) != null) throw invalidType();
                    }
                    if (consume('}')) break;
                    if (!consume(',') && !consume(';')) throw invalidType();
                }
                AstraScriptType type = fields.isEmpty() ? TABLE : record(fields);
                if (!indexTypes.isEmpty()) {
                    AstraScriptType indexedTable = indexTypes.size() == 1 ? indexTypes.getFirst()
                            : allOf(indexTypes.toArray(AstraScriptType[]::new));
                    type = fields.isEmpty() ? indexedTable : allOf(type, indexedTable);
                }
                return type;
            }
            if (consume('(')) {
                List<AstraScriptType> parameters = new java.util.ArrayList<>();
                if (!consume(')')) {
                    parameters.add(parseUnion());
                    while (consume(',')) parameters.add(parseUnion());
                    require(')');
                }
                if (consumeArrow()) {
                    if (consume('(')) {
                        List<AstraScriptType> returnTypes = new java.util.ArrayList<>();
                        if (!consume(')')) {
                            returnTypes.add(parseUnion());
                            while (consume(',')) returnTypes.add(parseUnion());
                            require(')');
                        }
                        return function(parameters, returnTypes);
                    }
                    AstraScriptType returnType = parseUnion();
                    return function(parameters, List.of(returnType));
                }
                if (parameters.size() != 1) throw invalidType();
                return parameters.getFirst();
            }

            String name = readName();
            AstraScriptType type = named(name);
            if (!consume('<')) return type;
            List<AstraScriptType> arguments = new java.util.ArrayList<>();
            arguments.add(parseUnion());
            while (consume(',')) arguments.add(parseUnion());
            require('>');
            if (!name.equals("table") || arguments.isEmpty() || arguments.size() > 2) throw invalidType();
            return arguments.size() == 1 ? tableOf(arguments.getFirst())
                    : tableOf(arguments.getFirst(), arguments.getLast());
        }

        private String readName() {
            skipWhitespace();
            int start = index;
            if (index >= source.length() || !isNameStart(source.charAt(index))) throw invalidType();
            index++;
            while (index < source.length() && isNamePart(source.charAt(index))) index++;
            return source.substring(start, index);
        }

        private boolean consumeArrow() {
            skipWhitespace();
            if (!source.startsWith("->", index)) return false;
            index += 2;
            return true;
        }

        private boolean consume(char expected) {
            skipWhitespace();
            if (index >= source.length() || source.charAt(index) != expected) return false;
            index++;
            return true;
        }

        private void require(char expected) {
            if (!consume(expected)) throw invalidType();
        }

        private void skipWhitespace() {
            while (index < source.length() && Character.isWhitespace(source.charAt(index))) index++;
        }

        private IllegalArgumentException invalidType() {
            return new IllegalArgumentException("invalid script type " + source);
        }

        private static boolean isNameStart(char character) {
            return Character.isLetter(character) || character == '_';
        }

        private static boolean isNamePart(char character) {
            return Character.isLetterOrDigit(character) || character == '_';
        }
    }
}
