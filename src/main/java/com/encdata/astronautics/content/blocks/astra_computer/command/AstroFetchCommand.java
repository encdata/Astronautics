package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstraComputerCommandContext;
import com.encdata.astronautics.api.astra.AstraComputerCommandResult;
import com.encdata.astronautics.api.astra.AstraComputerStorageService;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

public final class AstroFetchCommand implements AstraComputerCommand {
    @Override
    public String usage() {
        return "astrofetch";
    }

    @Override
    public AstraComputerCommandResult execute(AstraComputerCommandContext context) throws IOException {
        if (!context.arguments().isEmpty()) {
            return AstraComputerCommandResult.error(context.workingDirectory(), "unexpected arguments");
        }

        AstraComputerStorageService.StorageUsage usage = context.storage().usage();
        String used = formatBytes(usage.usedBytes());
        String capacity = formatBytes(AstraComputerStorageService.MAX_COMPUTER_SIZE_BYTES);
        var position = context.computerPosition();
        return AstraComputerCommandResult.success(context.workingDirectory(), List.of(
                "        /\\",
                "   .---(  )---.",
                "        \\/",
                "      A.S.T.R.A.",
                "computer " + context.computerId(),
                "system Astronautics Space Technology and Research Array",
                "runtime A.S.T.R.A. shell",
                "dimension " + context.level().dimension().location(),
                "position " + position.getX() + " " + position.getY() + " " + position.getZ(),
                "directory " + context.workingDirectory(),
                "files " + usage.fileCount(),
                "storage " + used + " of " + capacity));
    }

    private static String formatBytes(long bytes) {
        if (bytes < 1024L) return bytes + " B";
        if (bytes < 1_048_576L) return String.format(Locale.ROOT, "%.1f KiB", bytes / 1024.0);
        return String.format(Locale.ROOT, "%.1f MiB", bytes / 1_048_576.0);
    }
}
