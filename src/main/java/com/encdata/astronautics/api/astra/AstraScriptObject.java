package com.encdata.astronautics.api.astra;

public interface AstraScriptObject {
    String typeName();

    Object getMember(String name);

    default String stringValue() {
        return typeName();
    }

    default void setMember(String name, Object value) {
        throw new IllegalArgumentException(typeName() + " values do not support field assignment");
    }
}
