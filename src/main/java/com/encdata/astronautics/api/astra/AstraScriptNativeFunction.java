package com.encdata.astronautics.api.astra;

import java.io.IOException;
import java.util.List;
import java.util.Objects;

@FunctionalInterface
public interface AstraScriptNativeFunction extends AstraScriptFunctionValue {
    Object invoke(AstraScriptExecutionContext context, List<Object> arguments) throws IOException;

    static AstraScriptNativeFunction typed(List<AstraScriptType> parameterTypes, AstraScriptType varargType,
                                           List<AstraScriptType> returnTypes,
                                           AstraScriptNativeFunction implementation) {
        Objects.requireNonNull(returnTypes, "returnTypes");
        Objects.requireNonNull(implementation, "implementation");
        List<AstraScriptType> parameters = parameterTypes == null ? null : List.copyOf(parameterTypes);
        List<AstraScriptType> returns = List.copyOf(returnTypes);
        return new AstraScriptNativeFunction() {
            @Override
            public Object invoke(AstraScriptExecutionContext context, List<Object> arguments) throws IOException {
                return implementation.invoke(context, arguments);
            }

            @Override
            public List<AstraScriptType> parameterTypes() {
                return parameters;
            }

            @Override
            public AstraScriptType varargType() {
                return varargType;
            }

            @Override
            public List<AstraScriptType> returnTypes() {
                return returns;
            }
        };
    }

    @Override
    default List<AstraScriptType> returnTypes() {
        return null;
    }
}
