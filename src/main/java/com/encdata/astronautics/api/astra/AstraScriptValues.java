package com.encdata.astronautics.api.astra;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public final class AstraScriptValues {
    private final List<Object> values;

    private AstraScriptValues(List<Object> values) {
        this.values = Collections.unmodifiableList(new ArrayList<>(values));
    }

    public static AstraScriptValues of(Object... values) {
        Objects.requireNonNull(values, "values");
        return new AstraScriptValues(Arrays.asList(values));
    }

    public List<Object> values() {
        return values;
    }
}
