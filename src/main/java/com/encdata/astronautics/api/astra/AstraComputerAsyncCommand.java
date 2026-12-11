package com.encdata.astronautics.api.astra;

import java.io.IOException;
import java.util.function.Consumer;

public interface AstraComputerAsyncCommand extends AstraComputerCommand {
    void executeAsync(AstraComputerCommandContext context,
                      Consumer<AstraComputerCommandResult> completion) throws IOException;
}
