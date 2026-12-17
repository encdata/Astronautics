package com.encdata.astronautics.api.astra;

import java.util.Locale;

import net.minecraft.core.Registry;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.NewRegistryEvent;
import net.neoforged.neoforge.registries.RegistryBuilder;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

public final class AstronauticsAstraApi {
    public static final ResourceKey<Registry<AstraComputerCommand>> COMMAND_REGISTRY_KEY =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath("astronautics", "astra_command"));
    public static final Registry<AstraComputerCommand> COMMAND_REGISTRY =
            new RegistryBuilder<>(COMMAND_REGISTRY_KEY).create();
    public static final ResourceKey<Registry<AstraComputerApplication>> APPLICATION_REGISTRY_KEY =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath("astronautics", "astra_application"));
    public static final Registry<AstraComputerApplication> APPLICATION_REGISTRY =
            new RegistryBuilder<>(APPLICATION_REGISTRY_KEY).sync(true).create();
    public static final ResourceKey<Registry<AstraScriptModule>> SCRIPT_MODULE_REGISTRY_KEY =
            ResourceKey.createRegistryKey(ResourceLocation.fromNamespaceAndPath("astronautics", "astra_script_module"));
    public static final Registry<AstraScriptModule> SCRIPT_MODULE_REGISTRY =
            new RegistryBuilder<>(SCRIPT_MODULE_REGISTRY_KEY).create();

    private AstronauticsAstraApi() {}

    public static DeferredRegister<AstraComputerCommand> createCommands(String modId) {
        return DeferredRegister.create(COMMAND_REGISTRY, Objects.requireNonNull(modId, "modId"));
    }

    public static DeferredRegister<AstraComputerApplication> createApplications(String modId) {
        return DeferredRegister.create(APPLICATION_REGISTRY, Objects.requireNonNull(modId, "modId"));
    }

    public static DeferredRegister<AstraScriptModule> createScriptModules(String modId) {
        return DeferredRegister.create(SCRIPT_MODULE_REGISTRY, Objects.requireNonNull(modId, "modId"));
    }

    public static void registerRegistry(NewRegistryEvent event) {
        Objects.requireNonNull(event, "event").register(COMMAND_REGISTRY);
        event.register(APPLICATION_REGISTRY);
        event.register(SCRIPT_MODULE_REGISTRY);
    }

    public static void attachCommands(IEventBus modEventBus,
                                      DeferredRegister<AstraComputerCommand> commands) {
        Objects.requireNonNull(commands, "commands").register(Objects.requireNonNull(modEventBus, "modEventBus"));
    }

    public static void attachApplications(IEventBus modEventBus,
                                          DeferredRegister<AstraComputerApplication> applications) {
        Objects.requireNonNull(applications, "applications").register(Objects.requireNonNull(modEventBus, "modEventBus"));
    }

    public static void attachScriptModules(IEventBus modEventBus,
                                           DeferredRegister<AstraScriptModule> modules) {
        Objects.requireNonNull(modules, "modules").register(Objects.requireNonNull(modEventBus, "modEventBus"));
    }

    public static List<RegisteredCommand> commands() {
        List<RegisteredCommand> commands = new ArrayList<>();
        COMMAND_REGISTRY.forEach(command -> {
            ResourceLocation id = COMMAND_REGISTRY.getKey(command);
            if (id != null) commands.add(new RegisteredCommand(id, command));
        });
        commands.sort(Comparator.comparing(command -> command.id().toString()));
        return List.copyOf(commands);
    }

    public static List<RegisteredCommand> commandsNamed(String name) {
        List<RegisteredCommand> commands = commands();
        List<RegisteredCommand> exact = commands.stream()
                .filter(command -> command.id().toString().equals(name))
                .toList();
        if (!exact.isEmpty()) return exact;
        return commands.stream()
                .filter(command -> command.id().getPath().equals(name) || command.command().aliases().contains(name))
                .toList();
    }

    public static List<RegisteredApplication> applications() {
        List<RegisteredApplication> applications = new ArrayList<>();
        APPLICATION_REGISTRY.forEach(application -> {
            ResourceLocation id = APPLICATION_REGISTRY.getKey(application);
            if (id != null) applications.add(new RegisteredApplication(id, application));
        });
        applications.sort(Comparator.comparing(application -> application.id().toString()));
        return List.copyOf(applications);
    }

    public static List<RegisteredApplication> applicationsNamed(String name) {
        return applications().stream()
                .filter(application -> application.id().toString().equals(name)
                        || application.id().getPath().equals(name))
                .toList();
    }

    public static List<RegisteredScriptModule> scriptModulesNamed(String name) {
        List<RegisteredScriptModule> modules = new ArrayList<>();
        SCRIPT_MODULE_REGISTRY.forEach(module -> {
            ResourceLocation id = SCRIPT_MODULE_REGISTRY.getKey(module);
            if (id != null) modules.add(new RegisteredScriptModule(id, module));
        });
        List<RegisteredScriptModule> exact = modules.stream()
                .filter(module -> module.id().toString().equals(name) || module.id().getPath().equals(name))
                .toList();
        if (!exact.isEmpty()) return exact;
        String normalizedName = normalizeModuleName(name);
        return modules.stream().filter(module -> normalizeModuleName(module.id().toString()).equals(normalizedName)
                || normalizeModuleName(module.id().getPath()).equals(normalizedName)).toList();
    }

    private static String normalizeModuleName(String name) {
        return name.replace("_", "").replace("-", "").toLowerCase(Locale.ROOT);
    }

    public record RegisteredCommand(ResourceLocation id, AstraComputerCommand command) {}
    public record RegisteredApplication(ResourceLocation id, AstraComputerApplication application) {}
    public record RegisteredScriptModule(ResourceLocation id, AstraScriptModule module) {}
}
