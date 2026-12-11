package com.encdata.astronautics.content.blocks.astra_computer;

import com.encdata.astronautics.registry.AstronauticsBlocks;
import com.encdata.astronautics.registry.AstronauticsMenus;
import com.encdata.astronautics.api.astra.AstraComputerApplication;
import com.encdata.astronautics.api.astra.AstraComputerApplicationContext;
import com.encdata.astronautics.api.astra.AstraComputerApplicationResult;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import com.encdata.astronautics.network.AstraComputerApplicationPayload;
import com.encdata.astronautics.network.AstraComputerOutputPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.util.List;

public final class AstraComputerMenu extends AbstractContainerMenu {
    private final Level level;
    private final BlockPos pos;
    private String workingDirectory = "/home/operator";
    private long lastCommandTick = Long.MIN_VALUE;

    public AstraComputerMenu(int id, Inventory inventory, FriendlyByteBuf buffer) {
        this(id, inventory, inventory.player.level(), buffer.readBlockPos());
    }

    public AstraComputerMenu(int id, Inventory inventory, Level level, BlockPos pos) {
        super(AstronauticsMenus.ASTRA_COMPUTER.get(), id);
        this.level = level;
        this.pos = pos.immutable();
    }

    @Override
    public boolean stillValid(Player player) {
        return player.level() == level && level.hasChunkAt(pos)
                && level.getBlockState(pos).is(AstronauticsBlocks.ASTRA_COMPUTER.get())
                && player.distanceToSqr(pos.getCenter()) <= 64.0;
    }

    public void executeCommand(ServerPlayer player, String command) {
        if (player.containerMenu != this || !stillValid(player) || !(level instanceof ServerLevel serverLevel)) return;
        long gameTime = serverLevel.getGameTime();
        if (!(level.getBlockEntity(pos) instanceof AstraComputerBlockEntity computer)) return;
        computer.boot(serverLevel);
        if (computer.session().applicationId() != null) return;
        if (!computer.isBooted()) {
            computer.session().appendSystemLine("A.S.T.R.A. failed to start: " + computer.bootError());
            computer.setChanged();
            sendStateToViewers(serverLevel, computer);
            return;
        }
        if (lastCommandTick == gameTime) {
            computer.session().appendSystemLine("terminal is busy");
            computer.setChanged();
            sendStateToViewers(serverLevel, computer);
            return;
        }
        lastCommandTick = gameTime;
        AstraComputerSession.Snapshot snapshot = computer.session().execute(serverLevel, player, pos,
                computer.computerId(), computer.storage(), command, completed -> {
                    if (serverLevel.hasChunkAt(pos) && serverLevel.getBlockEntity(pos) == computer) {
                        computer.setChanged();
                        sendStateToViewers(serverLevel, computer);
                    }
                });
        computer.setChanged();
        sendStateToViewers(serverLevel, computer);
        if (snapshot.applicationId() != null) {
            sendApplicationToViewers(serverLevel, snapshot.applicationId(), snapshot.applicationState(),
                    false, true);
        }
    }

    public void synchronizeState(ServerPlayer player) {
        if (player.containerMenu != this || !stillValid(player) || !(level instanceof ServerLevel serverLevel)) return;
        if (!(level.getBlockEntity(pos) instanceof AstraComputerBlockEntity computer)) return;
        computer.boot(serverLevel);
        sendState(player, computer);
    }

    public void handleApplicationInput(ServerPlayer player, ResourceLocation requestedApplication,
                                       String action, CompoundTag input) {
        if (player.containerMenu != this || !stillValid(player)
                || !(level instanceof ServerLevel serverLevel)
                || !(level.getBlockEntity(pos) instanceof AstraComputerBlockEntity computer)) return;
        AstraComputerSession session = computer.session();
        ResourceLocation applicationId = session.applicationId();
        if (applicationId == null || !applicationId.equals(requestedApplication)) return;
        AstraComputerApplication app = AstronauticsAstraApi.APPLICATION_REGISTRY.get(requestedApplication);
        if (app == null) return;
        AstraComputerApplicationContext context = new AstraComputerApplicationContext(serverLevel, pos,
                computer.computerId(), player, computer.storage(), List.of(), workingDirectory);
        AstraComputerApplicationResult result;
        try {
            result = app.handleInput(context, session.applicationState(), action, input.copy());
        } catch (IOException exception) {
            CompoundTag failedState = session.applicationState();
            String message = exception.getMessage();
            failedState.putString("_error", message == null ? "application input failed" : message);
            result = AstraComputerApplicationResult.update(failedState);
        }
        session.setApplicationState(result.state());
        computer.setChanged();
        if (result.close()) session.closeApplication();
        sendApplicationToViewers(serverLevel, applicationId, result.clientUpdate(), result.close(),
                result.snapshot());
    }

    private void sendApplicationToViewers(ServerLevel serverLevel, ResourceLocation applicationId,
                                          CompoundTag state, boolean close, boolean snapshot) {
        for (ServerPlayer viewer : serverLevel.players()) {
            if (viewer.containerMenu instanceof AstraComputerMenu menu
                    && menu.level == level && menu.pos.equals(pos) && menu.stillValid(viewer)) {
                menu.sendApplication(viewer, applicationId, state, close, snapshot);
            }
        }
    }

    private void sendApplication(ServerPlayer player, ResourceLocation id, CompoundTag state,
                                 boolean close, boolean snapshot) {
        PacketDistributor.sendToPlayer(player,
                new AstraComputerApplicationPayload(containerId, id, state, close, snapshot));
    }

    private void sendStateToViewers(ServerLevel serverLevel, AstraComputerBlockEntity computer) {
        for (ServerPlayer viewer : serverLevel.players()) {
            if (viewer.containerMenu instanceof AstraComputerMenu menu
                    && menu.level == level && menu.pos.equals(pos) && menu.stillValid(viewer)) {
                menu.sendState(viewer, computer);
            }
        }
    }

    private void sendState(ServerPlayer player, AstraComputerBlockEntity computer) {
        AstraComputerSession.Snapshot snapshot = computer.session().snapshot();
        workingDirectory = snapshot.workingDirectory();
        PacketDistributor.sendToPlayer(player, new AstraComputerOutputPayload(
                containerId, snapshot.workingDirectory(), snapshot.terminalLines(), snapshot.commandHistory()));
        if (snapshot.applicationId() != null) {
            sendApplication(player, snapshot.applicationId(), snapshot.applicationState(), false, true);
        }
    }

    public String workingDirectory() {
        return workingDirectory;
    }

    public void setWorkingDirectory(String workingDirectory) {
        this.workingDirectory = workingDirectory;
    }

    @Override
    public ItemStack quickMoveStack(Player player, int index) {
        return ItemStack.EMPTY;
    }
}
