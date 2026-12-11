package com.encdata.astronautics.api.astra;

import java.io.IOException;
import java.util.List;

@FunctionalInterface
public interface AstraScriptNativeFunction {
    Object invoke(AstraScriptExecutionContext context, List<Object> arguments) throws IOException;
}
