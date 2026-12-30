package com.encdata.astronautics.api.astra;

import java.util.List;

public interface AstraScriptFunctionValue {
    default List<AstraScriptType> parameterTypes() {
        return null;
    }

    default AstraScriptType varargType() {
        return null;
    }

    default List<AstraScriptType> returnTypes() {
        return null;
    }
}
