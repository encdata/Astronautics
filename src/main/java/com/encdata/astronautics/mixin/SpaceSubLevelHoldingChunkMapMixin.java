package com.encdata.astronautics.mixin;

import com.encdata.astronautics.space.AsteroidFields;
import com.encdata.astronautics.space.AsteroidManager;
import com.encdata.astronautics.space.OrbitingShips;
import com.encdata.astronautics.space.SpaceConstants;
import com.encdata.astronautics.space.SpaceProjection;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import dev.ryanhcode.sable.api.sublevel.ServerSubLevelContainer;
import dev.ryanhcode.sable.api.sublevel.SubLevelContainer;
import dev.ryanhcode.sable.sublevel.ServerSubLevel;
import dev.ryanhcode.sable.sublevel.SubLevel;
import dev.ryanhcode.sable.sublevel.storage.holding.GlobalSavedSubLevelPointer;
import dev.ryanhcode.sable.sublevel.storage.holding.SubLevelHoldingChunkMap;
import dev.ryanhcode.sable.sublevel.storage.serialization.SubLevelData;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.List;

@Mixin(value = SubLevelHoldingChunkMap.class, remap = false)
public abstract class SpaceSubLevelHoldingChunkMapMixin {
    @Shadow @Final private ServerLevel level;

    @Inject(method = "updateChunkStatus", at = @At("HEAD"), cancellable = true)
    private void astronautics$keepNearbySpaceShipLoaded(ChunkPos chunkPos, boolean loaded, CallbackInfo callback) {
        if (loaded || !SpaceConstants.SPACE_LEVEL.equals(this.level.dimension())) {
            return;
        }

        SubLevelContainer container = SubLevelContainer.getContainer(this.level);
        if (container == null) {
            return;
        }

        double minX = chunkPos.getMinBlockX();
        double minZ = chunkPos.getMinBlockZ();
        double maxX = minX + 16.0;
        double maxZ = minZ + 16.0;

        for (SubLevel subLevel : container.getAllSubLevels()) {
            if (AsteroidFields.isRock(subLevel)) continue;
            if (!subLevel.boundingBox().intersects(minX, -Double.MAX_VALUE, minZ,
                    maxX, Double.MAX_VALUE, maxZ)) {
                continue;
            }

            for (ServerPlayer player : this.level.players()) {
                if (subLevel instanceof ServerSubLevel ship
                        && SpaceProjection.isWithinRange(player, ship, SpaceConstants.SHIP_TRACKING_RANGE)) {
                    callback.cancel();
                    return;
                }
            }
        }
    }

    @Inject(method = "processUnload", at = @At("HEAD"))
    private void astronautics$releaseAsteroidsBeforeUnload(ChunkPos chunkPos, Collection<ServerSubLevel> forceLoaded,
                                                          CallbackInfo callback) {
        AsteroidManager.releaseInChunk(this.level, chunkPos);
    }

    @Inject(method = "moveToUnloaded", at = @At("HEAD"), cancellable = true)
    private void astronautics$releaseAsteroidInsteadOfHolding(ServerSubLevel subLevel, ChunkPos pos,
                                                             CallbackInfo callback) {
        if (AsteroidManager.releaseIfRock(subLevel)) {
            callback.cancel();
            return;
        }

        if (OrbitingShips.shouldKeepLoaded(subLevel)) {
            callback.cancel();
            return;
        }

        OrbitingShips.recordHoldingChunk(subLevel, pos);
    }

    @Inject(
            method = "moveAndSaveSubLevel(Ldev/ryanhcode/sable/sublevel/ServerSubLevel;Ldev/ryanhcode/sable/sublevel/storage/serialization/SubLevelData;Ldev/ryanhcode/sable/sublevel/storage/holding/GlobalSavedSubLevelPointer;Lnet/minecraft/world/level/ChunkPos;)Ldev/ryanhcode/sable/sublevel/storage/holding/GlobalSavedSubLevelPointer;",
            at = @At("RETURN"),
            remap = false
    )
    private void astronautics$recordHoldingPointer(ServerSubLevel subLevel, SubLevelData data,
                                                   GlobalSavedSubLevelPointer lastPointer, ChunkPos moveToChunk,
                                                   CallbackInfoReturnable<GlobalSavedSubLevelPointer> callback) {
        GlobalSavedSubLevelPointer pointer = callback.getReturnValue();
        if (pointer != null) {
            OrbitingShips.recordHoldingPointer(this.level, data.uuid(), pointer.chunkPos());
        }
    }

    @Inject(method = "saveAll", at = @At("HEAD"))
    private void astronautics$captureAsteroids(CallbackInfo callback) {
        AsteroidManager.beforeSave(this.level);
    }

    @WrapOperation(
            method = "saveAll",
            at = @At(value = "INVOKE",
                    target = "Ldev/ryanhcode/sable/api/sublevel/ServerSubLevelContainer;getAllSubLevels()Ljava/util/List;"))
    private List<ServerSubLevel> astronautics$skipAsteroidSaves(ServerSubLevelContainer container,
                                                                Operation<List<ServerSubLevel>> original) {
        List<ServerSubLevel> all = original.call(container);
        Collection<ServerSubLevel> filtered = AsteroidManager.withoutRocks(all);
        return filtered == all ? all : List.copyOf(filtered);
    }

    @WrapOperation(
            method = {"saveAll", "processUnload", "moveToUnloaded"},
            at = @At(value = "INVOKE",
                    target = "Ldev/ryanhcode/sable/api/SubLevelHelper;getLoadingDependencyChain(Ldev/ryanhcode/sable/sublevel/ServerSubLevel;)Ljava/util/Collection;"))
    private Collection<ServerSubLevel> astronautics$skipAsteroidChains(ServerSubLevel subLevel,
                                                                       Operation<Collection<ServerSubLevel>> original) {
        return AsteroidManager.withoutRocks(original.call(subLevel));
    }
}
