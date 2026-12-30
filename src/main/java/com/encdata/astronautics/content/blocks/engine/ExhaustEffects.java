package com.encdata.astronautics.content.blocks.engine;

import com.encdata.astronautics.network.ThrusterExhaustPayload;
import dev.ryanhcode.sable.Sable;
import dev.ryanhcode.sable.sublevel.SubLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

public final class ExhaustEffects {
    private static final double VIEW_DISTANCE = 150.0;

    private ExhaustEffects() {}

    public static void emit(ServerLevel level, BlockPos blockPos, Direction facing, double power,
                            double size, float startupProgress) {
        if (!(power > 0.0)) return;

        Vec3 exit = Vec3.atCenterOf(blockPos).add(facing.getStepX() * 0.58,
                facing.getStepY() * 0.58, facing.getStepZ() * 0.58);
        SubLevel ship = Sable.HELPER.getContaining(level, blockPos);
        Vec3 worldExit = ship == null ? exit : Sable.HELPER.projectOutOfSubLevel(level, exit);
        double range = (16.0 + 26.0 * power) * Math.sqrt(size);
        double viewerRangeSquared = (VIEW_DISTANCE + range) * (VIEW_DISTANCE + range);
        ThrusterExhaustPayload payload = new ThrusterExhaustPayload(blockPos, facing,
                (float) power, (float) size, startupProgress);

        for (ServerPlayer player : level.players()) {
            if (player.position().distanceToSqr(worldExit) <= viewerRangeSquared) {
                PacketDistributor.sendToPlayer(player, payload);
            }
        }
    }
}
