package com.encdata.astronautics.api.astra;

import java.io.IOException;
import java.util.List;

public interface AstraComputerCommand {
    String usage();

    default List<String> aliases() {
        return List.of();
    }

    AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException;
}
