package com.encdata.astronautics.api.astra;

public interface AstraScriptObject {
    String typeName();

    Object getMember(String name);

    default boolean hasMember(String name) {
        return getMember(name) != null;
    }

    default AstraScriptBaseTable scriptMetatable() {
        return null;
    }

    default String stringValue() {
        return typeName();
    }

    default void setMember(String name, Object value) {
        throw new IllegalArgumentException(typeName() + " values do not support field assignment");
    }
}
