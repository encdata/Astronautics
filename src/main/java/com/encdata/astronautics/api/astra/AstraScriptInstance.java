package com.encdata.astronautics.api.astra;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

public class AstraScriptInstance extends AstraScriptBase {
    private final String className;
    private final List<String> parentTypes;
    private final List<AstraScriptInstance> children = new ArrayList<>();
    private String name;
    private AstraScriptInstance parent;

    public AstraScriptInstance(String className, String name, String... parentTypes) {
        this.className = requireName(className, "className");
        this.name = requireName(name, "name");
        this.parentTypes = List.of(parentTypes);
        registerMember("Name", this.name, true);
        registerMember("ClassName", this.className, false);
        registerMember("Parent", null, true);
        registerFunction("GetChildren", List.of(), List.of(AstraScriptType.tableOf(AstraScriptType.USERDATA)),
                (context, arguments) -> {
                    AstraScriptTable result = new AstraScriptTable();
                    for (int index = 0; index < children.size(); index++) {
                        result.put((long) index + 1, children.get(index));
                    }
                    return result;
                });
        registerFunction("FindFirstChild", List.of(AstraScriptType.STRING),
                List.of(AstraScriptType.oneOf(AstraScriptType.USERDATA, AstraScriptType.NIL)),
                (context, arguments) -> {
                    String childName = context.stringArgument(arguments, 0,
                            className + ":FindFirstChild expects a name");
                    for (AstraScriptInstance child : children) {
                        if (child.name.equals(childName)) return child;
                    }
                    return null;
                });
        registerFunction("IsA", List.of(AstraScriptType.STRING), List.of(AstraScriptType.BOOLEAN), (context, arguments) ->
                isA(context.stringArgument(arguments, 0, className + ":IsA expects a class name")));
        registerFunction("GetFullName", List.of(), List.of(AstraScriptType.STRING), (context, arguments) -> fullName());
    }

    @Override
    public final String typeName() {
        return className;
    }

    public final String className() {
        return className;
    }

    public final String name() {
        return name;
    }

    public final AstraScriptInstance parent() {
        return parent;
    }

    public final List<AstraScriptInstance> children() {
        return List.copyOf(children);
    }

    public boolean isA(String candidate) {
        return className.equals(candidate) || "Instance".equals(candidate) || parentTypes.contains(candidate);
    }

    @Override
    public void setMember(String memberName, Object value) {
        if (memberName.equals("Name")) {
            if (!(value instanceof String nextName) || nextName.isBlank()) {
                throw new IllegalArgumentException("Name expects a nonempty string");
            }
            name = nextName;
            setRegisteredMember("Name", nextName);
            return;
        }
        if (memberName.equals("Parent")) {
            if (value != null && !(value instanceof AstraScriptInstance)) {
                throw new IllegalArgumentException("Parent expects an instance or nil");
            }
            setParent((AstraScriptInstance) value);
            return;
        }
        super.setMember(memberName, value);
    }

    private void setParent(AstraScriptInstance nextParent) {
        if (nextParent == this || nextParent != null && nextParent.isDescendantOf(this)) {
            throw new IllegalArgumentException("instance parent would create a cycle");
        }
        if (parent == nextParent) return;
        if (parent != null) parent.children.remove(this);
        parent = nextParent;
        if (parent != null && !parent.children.contains(this)) parent.children.add(this);
        setRegisteredMember("Parent", parent);
    }

    private boolean isDescendantOf(AstraScriptInstance candidate) {
        for (AstraScriptInstance current = parent; current != null; current = current.parent) {
            if (current == candidate) return true;
        }
        return false;
    }

    private String fullName() {
        List<String> names = new ArrayList<>();
        for (AstraScriptInstance current = this; current != null; current = current.parent) {
            names.add(current.name);
        }
        StringBuilder result = new StringBuilder();
        for (int index = names.size() - 1; index >= 0; index--) {
            if (!result.isEmpty()) result.append('.');
            result.append(names.get(index));
        }
        return result.toString();
    }

    private static String requireName(String value, String parameter) {
        Objects.requireNonNull(value, parameter);
        if (value.isBlank()) throw new IllegalArgumentException(parameter + " cannot be blank");
        return value;
    }
}
