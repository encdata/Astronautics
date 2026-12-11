package com.encdata.astronautics.content.blocks.astra_computer.command;

import com.encdata.astronautics.api.astra.AstraComputerCommand;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;

public final class AstraComputerBuiltinCommands {
    private static final DeferredRegister<AstraComputerCommand> COMMANDS =
            AstronauticsAstraApi.createCommands("astronautics");

    static {
        COMMANDS.register("help", HelpCommand::new);
        COMMANDS.register("whoami", WhoAmICommand::new);
        COMMANDS.register("lua", RunScriptCommand::new);
        COMMANDS.register("pwd", PrintWorkingDirectoryCommand::new);
        COMMANDS.register("cd", ChangeDirectoryCommand::new);
        COMMANDS.register("ls", ListDirectoryCommand::new);
        COMMANDS.register("cat", ConcatenateFilesCommand::new);
        COMMANDS.register("mkdir", MakeDirectoryCommand::new);
        COMMANDS.register("touch", TouchFileCommand::new);
        COMMANDS.register("cp", CopyFileCommand::new);
        COMMANDS.register("mv", MoveFileCommand::new);
        COMMANDS.register("rm", RemoveFileCommand::new);
        COMMANDS.register("clear", ClearTerminalCommand::new);
        COMMANDS.register("astrofetch", AstroFetchCommand::new);
    }

    private AstraComputerBuiltinCommands() {}

    public static void register(IEventBus modEventBus) {
        COMMANDS.register(modEventBus);
    }
}
