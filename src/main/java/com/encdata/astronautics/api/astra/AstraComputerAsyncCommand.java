package com.encdata.astronautics.api.astra;

import java.io.IOException;
import java.util.function.Consumer;

public interface AstraComputerAsyncCommand extends AstraComputerCommand {
    void executeAsync(AstraComputerCommandContext context,
                      Consumer<AstraComputerCommandResult> completion) throws IOException;

    default void executeAsync(AstraComputerCommandContext context, Consumer<String> output,
                              Consumer<AstraComputerCommandResult> completion) throws IOException {
        executeAsync(context, completion);
    }
}
