package com.encdata.astronautics.api.astra;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

public abstract class AstraScriptBase implements AstraScriptObject {
    private record Member(Object value, boolean writable, boolean computed) {}

    private final Map<String, Member> members = new LinkedHashMap<>();
    private AstraScriptBaseTable metatable;

    protected final void registerMember(String name, Object value, boolean writable) {
        registerMember(name, value, writable, false);
    }

    protected final void registerProperty(String name, Supplier<?> getter) {
        registerMember(name, Objects.requireNonNull(getter, "getter"), false, true);
    }

    private void registerMember(String name, Object value, boolean writable, boolean computed) {
        Objects.requireNonNull(name, "name");
        if (name.isBlank()) throw new IllegalArgumentException("script member name cannot be blank");
        if (members.putIfAbsent(name, new Member(value, writable, computed)) != null) {
            throw new IllegalArgumentException("duplicate script member " + name);
        }
    }

    protected final void registerFunction(String name, AstraScriptNativeFunction function) {
        registerMember(name, Objects.requireNonNull(function, "function"), false);
    }

    protected final void registerFunction(String name, List<AstraScriptType> returnTypes,
                                          AstraScriptNativeFunction function) {
        Objects.requireNonNull(returnTypes, "returnTypes");
        Objects.requireNonNull(function, "function");
        List<AstraScriptType> declaredTypes = List.copyOf(returnTypes);
        registerFunction(name, AstraScriptNativeFunction.typed(
                function.parameterTypes(), function.varargType(), declaredTypes, function));
    }

    protected final void registerFunction(String name, List<AstraScriptType> parameterTypes,
                                          AstraScriptType varargType, List<AstraScriptType> returnTypes,
                                          AstraScriptNativeFunction function) {
        registerFunction(name, AstraScriptNativeFunction.typed(parameterTypes, varargType, returnTypes, function));
    }

    protected final void registerFunction(String name, List<AstraScriptType> parameterTypes,
                                          List<AstraScriptType> returnTypes, AstraScriptNativeFunction function) {
        registerFunction(name, parameterTypes, null, returnTypes, function);
    }

    @Override
    public final Object getMember(String name) {
        Member member = members.get(name);
        if (member == null) return null;
        return member.computed() ? ((Supplier<?>) member.value()).get() : member.value();
    }

    @Override
    public final boolean hasMember(String name) {
        return members.containsKey(name);
    }

    @Override
    public final AstraScriptBaseTable scriptMetatable() {
        return metatable;
    }

    public final void setScriptMetatable(AstraScriptBaseTable metatable) {
        this.metatable = metatable;
    }

    @Override
    public void setMember(String name, Object value) {
        Member member = members.get(name);
        if (member == null || !member.writable()) {
            throw new IllegalArgumentException(typeName() + " values do not support field assignment");
        }
        members.put(name, new Member(value, true, false));
    }

    protected final void setRegisteredMember(String name, Object value) {
        Member member = members.get(name);
        if (member == null) throw new IllegalArgumentException("unknown script member " + name);
        members.put(name, new Member(value, member.writable(), member.computed()));
    }

    @Override
    public String stringValue() {
        return typeName();
    }
}
