package com.encdata.astronautics.api.astra;

import java.util.LinkedHashMap;
import java.util.Collections;
import java.util.Map;

public final class AstraScriptTable {
    private static final int MAX_ENTRIES = 4_096;
    private final Map<Object, Object> values = new LinkedHashMap<>();

    public Object get(Object key) {
        return values.get(key);
    }

    public void put(Object key, Object value) {
        if (key == null) throw new IllegalArgumentException("table index cannot be nil");
        if (value == null) values.remove(key);
        else {
            if (!values.containsKey(key) && values.size() >= MAX_ENTRIES) {
                throw new IllegalArgumentException("table is too large");
            }
            values.put(key, value);
        }
    }

    public int size() {
        return values.size();
    }

    public int arrayLength() {
        int length = 0;
        while (values.containsKey((double) length + 1)) length++;
        return length;
    }

    public Map<Object, Object> entries() {
        return Collections.unmodifiableMap(values);
    }
}
