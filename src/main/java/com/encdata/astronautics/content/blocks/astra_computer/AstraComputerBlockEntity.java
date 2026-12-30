package com.encdata.astronautics.content.blocks.astra_computer;

import java.io.IOException;
import java.util.UUID;

import com.encdata.astronautics.Astronautics;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import com.encdata.astronautics.api.astra.AstraComputerStorageService;
import com.encdata.astronautics.registry.AstronauticsBlockEntities;
import com.encdata.astronautics.registry.AstronauticsDataComponents;
import com.encdata.astronautics.content.blocks.astra_computer.script.AstraScriptEngine;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponentMap;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

public final class AstraComputerBlockEntity extends BlockEntity {
    private static final String COMPUTER_ID_TAG = "ComputerId";
    private int computerId;
    private UUID shipModuleId;
    private boolean booted;
    private String bootError;
    private AstraComputerStorageService storage;
    private final AstraComputerSession session = new AstraComputerSession();

    public AstraComputerBlockEntity(BlockPos pos, BlockState state) {
        super(AstronauticsBlockEntities.ASTRA_COMPUTER.get(), pos, state);
    }

    public int computerId() {
        return computerId;
    }

    public UUID shipModuleId() {
        return shipModuleId;
    }

    public void attachShipModule(UUID moduleId) {
        if (moduleId.equals(shipModuleId)) return;
        shipModuleId = moduleId;
        setChanged();
    }

    AstraComputerSession session() {
        return session;
    }

    AstraComputerStorageService storage() {
        return storage;
    }

    public void ensureComputerId(ServerLevel level) {
        if (computerId <= 0) {
            computerId = AstraComputerIdData.get(level).allocate();
            setChanged();
        } else {
            AstraComputerIdData.get(level).reserve(computerId);
        }
    }

    @Override
    public void onLoad() {
        super.onLoad();
        if (level instanceof ServerLevel serverLevel) boot(serverLevel);
    }

    @Override
    public void onChunkUnloaded() {
        session.cancelScripts();
        AstraScriptEngine.cancel(this);
        booted = false;
        storage = null;
        super.onChunkUnloaded();
    }

    @Override
    public void setRemoved() {
        session.cancelScripts();
        AstraScriptEngine.cancel(this);
        booted = false;
        storage = null;
        super.setRemoved();
    }

    public void boot(ServerLevel level) {
        if (booted) return;
        ensureComputerId(level);
        try {
            AstraComputerStorageService storageService = new AstraComputerStorageService(level, computerId);
            storageService.initialize();
            var terminalData = storageService.readTerminalData();
            terminalData.ifPresent(session::load);
            boolean changed = session.boot(storageService) || terminalData.isEmpty();
            if (session.applicationId() != null
                    && AstronauticsAstraApi.APPLICATION_REGISTRY.get(session.applicationId()) == null) {
                session.closeApplication();
                session.appendSystemLine("saved application could not be restored");
                changed = true;
            }
            if (changed) setChanged();
            storage = storageService;
            bootError = null;
            booted = true;
        } catch (IOException exception) {
            bootError = exception.getMessage();
            Astronautics.LOGGER.error("Could not start A.S.T.R.A. computer {}", computerId, exception);
        }
    }

    public boolean isBooted() {
        return booted;
    }

    public String bootError() {
        return bootError;
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (computerId > 0) tag.putInt(COMPUTER_ID_TAG, computerId);
        if (shipModuleId != null) tag.putUUID("ShipModuleId", shipModuleId);
        if (level instanceof ServerLevel serverLevel && computerId > 0) {
            try {
                AstraComputerStorageService storageService = storage != null
                        ? storage : new AstraComputerStorageService(serverLevel, computerId);
                storageService.writeTerminalData(session.save());
            } catch (IOException exception) {
                Astronautics.LOGGER.error("could not save astra computer {} session", computerId, exception);
            }
        }
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        computerId = Math.max(0, tag.getInt(COMPUTER_ID_TAG));
        shipModuleId = tag.hasUUID("ShipModuleId") ? tag.getUUID("ShipModuleId") : null;
        session.load(tag);
    }

    @Override
    protected void collectImplicitComponents(DataComponentMap.Builder components) {
        super.collectImplicitComponents(components);
        if (computerId > 0) components.set(AstronauticsDataComponents.ASTRA_COMPUTER_ID.get(), computerId);
    }

    @Override
    protected void applyImplicitComponents(BlockEntity.DataComponentInput components) {
        super.applyImplicitComponents(components);
        Integer id = components.get(AstronauticsDataComponents.ASTRA_COMPUTER_ID.get());
        computerId = id == null ? 0 : id;
    }

    @Override
    public void removeComponentsFromTag(CompoundTag tag) {
        super.removeComponentsFromTag(tag);
        tag.remove(COMPUTER_ID_TAG);
    }
}
