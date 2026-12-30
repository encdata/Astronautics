package com.encdata.astronautics.content.blocks.astra_computer;

import com.encdata.astronautics.registry.AstronauticsBlocks;
import com.encdata.astronautics.registry.AstronauticsMenus;
import com.encdata.astronautics.api.astra.AstraComputerApplication;
import com.encdata.astronautics.api.astra.AstraComputerApplicationContext;
import com.encdata.astronautics.api.astra.AstraComputerApplicationResult;
import com.encdata.astronautics.api.astra.AstronauticsAstraApi;
import com.encdata.astronautics.content.blocks.astra_computer.script.AstraScriptEngine;
import com.encdata.astronautics.network.AstraComputerApplicationPayload;
import com.encdata.astronautics.network.AstraComputerCompletionPayload;
import com.encdata.astronautics.network.AstraComputerOutputPayload;
import com.encdata.astronautics.network.AstraComputerScriptScreenPayload;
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
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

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
                        if (player.containerMenu == this
                                && !computer.session().scriptRunning(player.getUUID())) {
                            sendScriptScreen(player, false);
                        }
                    }
                });
        computer.setChanged();
        sendStateToViewers(serverLevel, computer);
        if (snapshot.applicationId() != null) {
            sendApplicationToViewers(serverLevel, snapshot.applicationId(), snapshot.applicationState(),
                    false, true);
        }
    }

    public void completeCommand(ServerPlayer player, String commandLine, int cursor) {
        if (player.containerMenu != this || !stillValid(player) || !(level instanceof ServerLevel serverLevel)) return;
        if (cursor < 0 || cursor > commandLine.length()
                || !(level.getBlockEntity(pos) instanceof AstraComputerBlockEntity computer)) return;
        computer.boot(serverLevel);
        if (!computer.isBooted() || computer.session().applicationId() != null) return;
        List<String> candidates = computer.session().shell().complete(computer.storage(),
                computer.session().workingDirectory(), commandLine, cursor);
        PacketDistributor.sendToPlayer(player,
                new AstraComputerCompletionPayload(containerId, commandLine, cursor, candidates));
    }

    public void cancelScript(ServerPlayer player) {
        if (player.containerMenu != this || !stillValid(player) || !(level instanceof ServerLevel serverLevel)) return;
        if (!(level.getBlockEntity(pos) instanceof AstraComputerBlockEntity computer)
                || !computer.session().scriptRunning(player.getUUID())) return;
        computer.session().cancelScript(player.getUUID());
        AstraScriptEngine.cancel(computer, player.getUUID());
        computer.session().appendSystemLine("^C");
        computer.setChanged();
        sendStateToViewers(serverLevel, computer);
        sendScriptScreen(player, false);
    }

    public void updateScriptInput(ServerPlayer player, List<Integer> keys) {
        if (player.containerMenu != this || !stillValid(player)
                || !(level.getBlockEntity(pos) instanceof AstraComputerBlockEntity computer)) return;
        computer.session().updateScriptInput(player.getUUID(), new HashSet<>(keys), level.getGameTime());
    }

    public boolean setScriptScreen(ServerPlayer player, BlockPos computerPosition, int computerId, boolean hidden) {
        if (player.containerMenu != this || !stillValid(player) || !pos.equals(computerPosition)
                || !(level.getBlockEntity(pos) instanceof AstraComputerBlockEntity computer)
                || computer.computerId() != computerId || !computer.session().scriptRunning(player.getUUID())) {
            return false;
        }
        if (computer.session().setScriptScreenHidden(player.getUUID(), hidden)) {
            sendScriptScreen(player, hidden);
        }
        return true;
    }

    private void sendScriptScreen(ServerPlayer player, boolean hidden) {
        PacketDistributor.sendToPlayer(player, new AstraComputerScriptScreenPayload(containerId, hidden));
    }

    public void synchronizeState(ServerPlayer player) {
        if (player.containerMenu != this || !stillValid(player) || !(level instanceof ServerLevel serverLevel)) return;
        if (!(level.getBlockEntity(pos) instanceof AstraComputerBlockEntity computer)) return;
        computer.boot(serverLevel);
        sendState(player, computer);
    }

    public void handleApplicationInput(ServerPlayer player, ResourceLocation requestedApplication,
                                       String action, CompoundTag input, long inputSequence) {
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
                result.snapshot(), player.getUUID(), inputSequence);
    }

    private void sendApplicationToViewers(ServerLevel serverLevel, ResourceLocation applicationId,
                                          CompoundTag state, boolean close, boolean snapshot) {
        sendApplicationToViewers(serverLevel, applicationId, state, close, snapshot, null, -1L);
    }

    private void sendApplicationToViewers(ServerLevel serverLevel, ResourceLocation applicationId,
                                          CompoundTag state, boolean close, boolean snapshot,
                                          UUID sourcePlayer, long inputSequence) {
        for (ServerPlayer viewer : serverLevel.players()) {
            if (viewer.containerMenu instanceof AstraComputerMenu menu
                    && menu.level == level && menu.pos.equals(pos) && menu.stillValid(viewer)) {
                menu.sendApplication(viewer, applicationId, state, close, snapshot, sourcePlayer, inputSequence);
            }
        }
    }

    private void sendApplication(ServerPlayer player, ResourceLocation id, CompoundTag state,
                                 boolean close, boolean snapshot) {
        sendApplication(player, id, state, close, snapshot, null, -1L);
    }

    private void sendApplication(ServerPlayer player, ResourceLocation id, CompoundTag state,
                                 boolean close, boolean snapshot, UUID sourcePlayer, long inputSequence) {
        PacketDistributor.sendToPlayer(player,
                new AstraComputerApplicationPayload(containerId, id, state, close, snapshot,
                        sourcePlayer, inputSequence));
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
                containerId, snapshot.workingDirectory(), computer.session().scriptRunning(player.getUUID()),
                snapshot.terminalLines(), snapshot.commandHistory()));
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
