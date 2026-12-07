package com.encdata.astronautics.space;

import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import net.minecraft.server.level.ServerLevel;

import java.util.Set;
import java.util.UUID;

final class DimensionTransferTracking {
    private DimensionTransferTracking() {}

    static void resetNow(ServerLevel destination, Set<UUID> playerIds) {
        ServerSubLevelContainer container = SubLevelContainer.getContainer(destination);
        if (container == null) return;
        for (ServerSubLevel subLevel : container.getAllSubLevels()) {
            subLevel.getTrackingPlayers().removeAll(playerIds);
        }
        container.trackingSystem().tick(container);
    }
}
