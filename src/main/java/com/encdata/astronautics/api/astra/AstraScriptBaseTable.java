package com.encdata.astronautics.api.astra;

import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

public class AstraScriptBaseTable {
    private static final int MAX_ENTRIES = 4_096;
    private final Map<Object, Object> values = new LinkedHashMap<>();
    private final Map<Object, Object> entryView = createEntryView();
    private AstraScriptBaseTable metatable;
    private long revision;
    private long structureRevision;
    private long arrayLengthStructureRevision = -1;
    private int cachedArrayLength;

    public long revision() {
        return revision;
    }

    public long structureRevision() {
        return structureRevision;
    }

    public AstraScriptBaseTable metatable() {
        return metatable;
    }

    public void setMetatable(AstraScriptBaseTable metatable) {
        if (this.metatable == metatable) return;
        this.metatable = metatable;
        revision++;
    }

    public Object get(Object key) {
        return values.get(normalizeKey(key));
    }

    public void put(Object key, Object value) {
        key = normalizeKey(key);
        value = normalizeNumber(value);
        if (value == null) {
            if (values.containsKey(key)) {
                values.remove(key);
                revision++;
                structureRevision++;
            }
        } else {
            boolean newKey = !values.containsKey(key);
            if (newKey && values.size() >= MAX_ENTRIES) {
                throw new IllegalArgumentException("table is too large");
            }
            Object previous = values.put(key, value);
            if (!Objects.equals(previous, value)) {
                revision++;
                if (newKey) structureRevision++;
            }
        }
    }

    public int size() {
        return values.size();
    }

    public int arrayLength() {
        if (arrayLengthStructureRevision == structureRevision) return cachedArrayLength;
        int length = 0;
        while (values.containsKey((long) length + 1)) length++;
        cachedArrayLength = length;
        arrayLengthStructureRevision = structureRevision;
        return cachedArrayLength;
    }

    public Map<Object, Object> entries() {
        return entryView;
    }

    private Map<Object, Object> createEntryView() {
        return Collections.unmodifiableMap(new AbstractMap<>() {
            @Override
            public Object get(Object key) {
                return AstraScriptBaseTable.this.get(key);
            }

            @Override
            public int size() {
                return values.size();
            }

            @Override
            public java.util.Set<Entry<Object, Object>> entrySet() {
                return new AbstractSet<>() {
                    @Override
                    public Iterator<Entry<Object, Object>> iterator() {
                        Iterator<Entry<Object, Object>> entries = values.entrySet().iterator();
                        return new Iterator<>() {
                            @Override
                            public boolean hasNext() {
                                return entries.hasNext();
                            }

                            @Override
                            public Entry<Object, Object> next() {
                                Entry<Object, Object> entry = entries.next();
                                Object key = entry.getKey() instanceof IdentityKey identityKey
                                        ? identityKey.value : entry.getKey();
                                return new SimpleImmutableEntry<>(key, entry.getValue());
                            }
                        };
                    }

                    @Override
                    public int size() {
                        return values.size();
                    }
                };
            }
        });
    }

    private static Object normalizeKey(Object key) {
        if (key == null) throw new IllegalArgumentException("table index cannot be nil");
        key = normalizeNumber(key);
        if (key instanceof Double number) {
            if (number.isNaN()) throw new IllegalArgumentException("table index is NaN");
            if (number == 0.0) return 0L;
            if (Double.isFinite(number) && number == Math.rint(number)
                    && number >= Long.MIN_VALUE && number < 0x1.0p63) {
                return number.longValue();
            }
        }
        if (key instanceof AstraScriptObject) return new IdentityKey(key);
        return key;
    }

    private static Object normalizeNumber(Object value) {
        if (value instanceof Byte || value instanceof Short || value instanceof Integer) {
            return ((Number) value).longValue();
        }
        if (value instanceof Float) return ((Number) value).doubleValue();
        return value;
    }

    private static final class IdentityKey {
        private final Object value;

        private IdentityKey(Object value) {
            this.value = value;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof IdentityKey identityKey && identityKey.value == value;
        }

        @Override
        public int hashCode() {
            return System.identityHashCode(value);
        }
    }
}
